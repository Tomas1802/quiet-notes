//! Lets a Claude Code session work on the notes. The app keeps a copy of them as plain files in a folder that the
//! session can reach, next to a skill that explains them. src/claude.js decides what goes in and out.

use std::collections::{BTreeMap, HashMap};
use std::env;
use std::fs::{self, File};
use std::io::{self, Read};
use std::path::{Path, PathBuf};
use std::time::UNIX_EPOCH;

use serde::Serialize;

use crate::store::now;

const FILES: &str = "notes-live";
const SKILL: &str = ".claude/skills/quiet-notes";
/// Written by the app for Claude. It is gone while the app is closed.
const STATUS: &str = "_app.md";
const MAX_FOLDERS: usize = 8;
const MAX_FILE_BYTES: u64 = 4 * 1024 * 1024;
/// How far into a session to look for its folder.
const MAX_SESSION_BYTES: u64 = 2 * 1024 * 1024;
/// A file this fresh may still be half written.
const SETTLE_MS: i64 = 120;

#[derive(Serialize)]
pub struct Scan {
    pub found: bool,
    pub folders: Vec<Folder>,
}

/// A folder where Claude Code was used, and when.
#[derive(Debug, PartialEq, Serialize)]
pub struct Folder {
    pub path: PathBuf,
    pub used: i64,
}

#[derive(Debug, Serialize)]
pub struct Changed {
    pub name: String,
    pub at: i64,
    /// None if it isn't readable text.
    pub text: Option<String>,
}

#[derive(Debug, Default, Serialize)]
pub struct Files {
    /// Every note file and when it last changed.
    pub files: BTreeMap<String, i64>,
    pub changed: Vec<Changed>,
}

fn modified(path: &Path) -> Option<i64> {
    let time = fs::metadata(path).ok()?.modified().ok()?;
    Some(time.duration_since(UNIX_EPOCH).ok()?.as_millis() as i64)
}

fn is_note_file(name: &str) -> bool {
    name.len() <= 160 && name.ends_with(".md") && !name.starts_with(['.', '_']) && !name.contains(['/', '\\', ':', '\0'])
}

/// Looks for the program itself, and for the folders it was used in lately.
pub fn scan() -> Scan {
    let home = env::var_os("USERPROFILE").map(PathBuf::from).unwrap_or_default();
    let config = env::var_os("CLAUDE_CONFIG_DIR").map_or_else(|| home.join(".claude"), PathBuf::from);
    let folders = recent_folders(&config.join("projects"), &env::temp_dir());
    let path = env::var_os("PATH").unwrap_or_default();
    let npm = env::var_os("APPDATA").map(|dir| PathBuf::from(dir).join("npm"));
    let installed = env::split_paths(&path)
        .chain([home.join(".local\\bin")])
        .chain(npm)
        .any(|dir| ["claude.exe", "claude.cmd"].iter().any(|name| dir.join(name).is_file()));
    Scan { found: installed || !folders.is_empty(), folders }
}

fn recent_folders(projects: &Path, skip: &Path) -> Vec<Folder> {
    let entries = |dir: &Path| fs::read_dir(dir).into_iter().flatten().flatten().map(|e| e.path());
    let mut sessions: Vec<(i64, PathBuf)> = entries(projects)
        .filter_map(|dir| {
            let sessions = entries(&dir).filter(|f| f.extension().is_some_and(|e| e == "jsonl"));
            sessions.filter_map(|f| Some((modified(&f)?, f))).max()
        })
        .collect();
    sessions.sort_by(|a, b| b.cmp(a));
    let mut folders: Vec<Folder> = Vec::new();
    for (used, session) in sessions {
        let Some(path) = session_folder(&session) else { continue };
        if path.is_dir() && !path.starts_with(skip) && !folders.iter().any(|f| f.path == path) {
            folders.push(Folder { path, used });
        }
        if folders.len() == MAX_FOLDERS {
            break;
        }
    }
    folders
}

// ponytail: how Claude Code writes its sessions isn't documented and may change. Then this list stays empty, and
// the person picks the folder by hand.
fn session_folder(session: &Path) -> Option<PathBuf> {
    let mut start = Vec::new();
    File::open(session).ok()?.take(MAX_SESSION_BYTES).read_to_end(&mut start).ok()?;
    let start = String::from_utf8_lossy(&start);
    let rest = &start[start.find("\"cwd\":\"")? + 6..];
    serde_json::Deserializer::from_str(rest).into_iter::<String>().next()?.ok().map(PathBuf::from)
}

/// The connected folder, remembered in a file like the Drive one.
pub struct Claude {
    link: PathBuf,
}

impl Claude {
    pub fn open(app_data: &Path) -> Self {
        Self { link: app_data.join("claude.txt") }
    }

    pub fn folder(&self) -> Option<PathBuf> {
        fs::read_to_string(&self.link).ok().map(PathBuf::from)
    }

    fn file(&self, name: &str) -> Result<PathBuf, String> {
        if !is_note_file(name) && name != STATUS {
            return Err(format!("{name} isn't a note file"));
        }
        Ok(self.folder().ok_or("Not connected")?.join(FILES).join(name))
    }

    /// Prepares `folder` for a session. Both new folders hide themselves from git, so notes never end up in a commit.
    pub fn connect(&self, folder: &Path, skill: &str) -> Result<(), String> {
        if !folder.is_dir() {
            return Err("That folder doesn't exist anymore.".into());
        }
        let prepare = || -> io::Result<()> {
            let (files, guide) = (folder.join(FILES), folder.join(SKILL));
            if files.is_symlink() {
                return Err(io::Error::other(format!("{FILES} is a link to another folder")));
            }
            fs::create_dir_all(&files)?;
            fs::create_dir_all(&guide)?;
            fs::write(guide.join("SKILL.md"), skill)?;
            fs::write(guide.join(".gitignore"), "*\n")?;
            fs::write(files.join(".gitignore"), "*\n")?;
            fs::write(files.join(".ignore"), "!*\n")?; // Claude's search skips what git ignores, unless told otherwise
            fs::write(&self.link, folder.to_string_lossy().as_bytes())
        };
        prepare().map_err(|e| format!("Couldn't write to that folder: {e}"))
    }

    /// Lists the note files, with the text of those that changed since `seen`.
    pub fn read(&self, seen: &HashMap<String, i64>) -> Result<Files, String> {
        let folder = self.folder().ok_or("Not connected")?.join(FILES);
        let unreachable = |e: io::Error| format!("Can't reach {}: {e}", folder.display());
        let mut found = Files::default();
        for entry in fs::read_dir(&folder).map_err(unreachable)?.flatten() {
            let name = entry.file_name().to_string_lossy().into_owned();
            let path = entry.path();
            // A link could lead to any file on this PC.
            if !is_note_file(&name) || !entry.file_type().is_ok_and(|t| t.is_file()) {
                continue;
            }
            let Some(at) = modified(&path) else { continue };
            found.files.insert(name.clone(), at);
            if seen.get(&name) == Some(&at) || (0..SETTLE_MS).contains(&(now() - at)) {
                continue;
            }
            let mut bytes = Vec::new();
            let read = File::open(&path).and_then(|f| f.take(MAX_FILE_BYTES + 1).read_to_end(&mut bytes));
            if read.is_err() {
                continue; // being written right now; the next look gets it
            }
            let text = if bytes.len() as u64 > MAX_FILE_BYTES { None } else { String::from_utf8(bytes).ok() };
            found.changed.push(Changed { name, at, text });
        }
        Ok(found)
    }

    /// Writes a file unless it changed after `expected`, so an edit by Claude is never lost. Returns its new time, or None.
    pub fn write(&self, name: &str, text: &str, expected: Option<i64>) -> Result<Option<i64>, String> {
        let path = self.file(name)?;
        if name != STATUS && modified(&path) != expected {
            return Ok(None);
        }
        let draft = path.with_extension("tmp");
        let _ = fs::remove_file(&draft); // a leftover, or a link that would lead elsewhere
        fs::write(&draft, text).and_then(|_| fs::rename(&draft, &path)).map_err(|e| format!("Couldn't write {name}: {e}"))?;
        Ok(modified(&path))
    }

    pub fn remove(&self, name: &str, expected: i64) -> Result<(), String> {
        let path = self.file(name)?;
        if modified(&path) == Some(expected) {
            fs::remove_file(&path).map_err(|e| format!("Couldn't remove {name}: {e}"))?;
        }
        Ok(())
    }

    /// The app is closing: Claude can tell by the missing status file.
    pub fn sleep(&self) {
        if let Ok(path) = self.file(STATUS) {
            let _ = fs::remove_file(path); // it may never have been written
        }
    }

    /// Takes away what `connect` and the app put there: `names` and nothing else of the person's.
    pub fn disconnect(&self, names: &[String]) {
        let Some(folder) = self.folder() else { return };
        let (files, guide) = (folder.join(FILES), folder.join(SKILL));
        let notes = names.iter().filter(|n| is_note_file(n)).map(String::as_str);
        // Whatever is gone already, or isn't empty, simply stays as it is.
        for name in notes.chain([STATUS, ".gitignore", ".ignore"]) {
            let _ = fs::remove_file(files.join(name));
        }
        for name in ["SKILL.md", ".gitignore"] {
            let _ = fs::remove_file(guide.join(name));
        }
        for dir in [files, guide.clone(), folder.join(".claude/skills"), folder.join(".claude")] {
            let _ = fs::remove_dir(dir);
        }
        let _ = fs::remove_file(&self.link);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn folder(name: &str) -> PathBuf {
        let dir = env::temp_dir().join(format!("quiet-notes-claude-{}-{name}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn settle() {
        std::thread::sleep(std::time::Duration::from_millis(SETTLE_MS as u64 + 30));
    }

    #[test]
    fn passes_files_both_ways_and_cleans_up() {
        let dir = folder("both");
        let project = dir.join("project");
        fs::create_dir_all(project.join(".claude")).unwrap();
        fs::write(project.join(".claude/settings.json"), "{}").unwrap();
        let claude = Claude::open(&dir);
        claude.connect(&project, "the skill").unwrap();
        assert_eq!(fs::read_to_string(project.join(SKILL).join("SKILL.md")).unwrap(), "the skill");

        let at = claude.write("trip.md", "from the app", None).unwrap().unwrap();
        settle();
        let seen = HashMap::from([("trip.md".to_owned(), at)]);
        assert!(claude.read(&seen).unwrap().changed.is_empty());

        fs::write(project.join(FILES).join("trip.md"), "from Claude").unwrap();
        assert_eq!(claude.write("trip.md", "too late", Some(at)).unwrap(), None);
        settle();
        let changed = claude.read(&seen).unwrap().changed;
        assert_eq!((changed.len(), changed[0].text.as_deref()), (1, Some("from Claude")));

        fs::write(project.join(FILES).join("mine.txt"), "not the app's").unwrap();
        claude.write(STATUS, "running", None).unwrap();
        claude.write(STATUS, "still running", None).unwrap();
        claude.disconnect(&["trip.md".into(), "../../secret.md".into()]);
        assert_eq!(claude.folder(), None);
        assert_eq!(fs::read_dir(project.join(FILES)).unwrap().count(), 1);
        assert!(!project.join(".claude/skills").exists() && project.join(".claude/settings.json").exists());
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn stays_inside_its_folder() {
        let dir = folder("inside");
        let claude = Claude::open(&dir);
        claude.connect(&dir, "").unwrap();
        for name in ["../out.md", "..\\out.md", "C:out.md", "a/b.md", ".hidden.md", "_app2.md", "run.exe"] {
            assert!(claude.write(name, "x", None).is_err(), "{name}");
            assert!(claude.remove(name, 0).is_err(), "{name}");
        }
        fs::write(dir.join(FILES).join("bad.md"), [0xff, 0xfe, 0x00]).unwrap();
        settle();
        assert_eq!(claude.read(&HashMap::new()).unwrap().changed[0].text, None);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn finds_the_folders_of_recent_sessions() {
        let dir = folder("scan");
        let (projects, work) = (dir.join("projects"), dir.join("my \"work\"".replace('"', "'")));
        fs::create_dir_all(&work).unwrap();
        for (name, cwd) in [("a", work.clone()), ("b", dir.join("deleted")), ("c", work.clone())] {
            fs::create_dir_all(projects.join(name)).unwrap();
            let line = format!("{{\"type\":\"mode\"}}\n{{\"cwd\":{},\"x\":1}}\n", serde_json::to_string(&cwd).unwrap());
            fs::write(projects.join(name).join("1.jsonl"), line).unwrap();
        }
        fs::write(projects.join("a").join("odd.jsonl"), "{\"cwd\":\"unfinished").unwrap();
        let found: Vec<_> = recent_folders(&projects, Path::new("Z:\\none")).into_iter().map(|f| f.path).collect();
        assert_eq!(found, [work]);
        assert!(recent_folders(&projects, &dir).is_empty());
        fs::remove_dir_all(dir).unwrap();
    }
}
