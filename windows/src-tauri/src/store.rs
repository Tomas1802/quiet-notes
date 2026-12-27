//! Keeps the notes in memory, in a local file, and in the connected Drive file.

use std::fs::{self, File};
use std::io::{self, Read, Write};
use std::path::{Path, PathBuf};
use std::sync::{Mutex, MutexGuard, PoisonError, TryLockError};
use std::time::{SystemTime, UNIX_EPOCH};

use serde::Serialize;

use crate::notes::{decode, encode, merge, Note, MAX_BYTES};

pub const FILE_NAME: &str = "notes.json.gz";

#[derive(Clone, Debug, PartialEq, Serialize)]
#[serde(tag = "state", rename_all = "lowercase")]
pub enum Drive {
    /// `found` is a notes file already sitting in this PC's Google Drive folder.
    Off { found: Option<PathBuf>, installed: bool },
    Saved { at: i64, path: PathBuf },
    Failed { why: String },
    /// An earlier sync is still waiting for Drive.
    Busy,
}

#[derive(Serialize)]
pub struct Snapshot {
    pub notes: Vec<Note>,
    pub drive: Drive,
}

pub struct Store {
    dir: PathBuf,
    notes: Mutex<Vec<Note>>,
    /// What the local file holds, to skip needless writes. Always locked before `notes`.
    saved: Mutex<Vec<Note>>,
    /// Held while using the Drive file, which can hang. Saving on this PC never waits for it.
    turn: Mutex<()>,
}

pub fn now() -> i64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_millis() as i64)
}

fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

impl Store {
    pub fn open(dir: PathBuf) -> io::Result<Self> {
        fs::create_dir_all(&dir)?;
        let file = dir.join(FILE_NAME);
        let notes = match fs::read(&file) {
            Ok(bytes) => match decode(&bytes) {
                Some(notes) => notes,
                None => {
                    fs::copy(&file, dir.join(format!("unreadable-{}.gz", now())))?;
                    Vec::new()
                }
            },
            Err(e) if e.kind() == io::ErrorKind::NotFound => Vec::new(),
            Err(e) => return Err(e),
        };
        Ok(Self { dir, saved: Mutex::new(notes.clone()), notes: Mutex::new(notes), turn: Mutex::new(()) })
    }

    pub fn put(&self, note: Note) {
        let mut notes = lock(&self.notes);
        *notes = merge(&[note], &notes, now());
    }

    pub fn sync(&self) -> Snapshot {
        let drive = self.save_local().and_then(|_| match self.turn.try_lock() {
            Err(TryLockError::WouldBlock) => Ok(Drive::Busy),
            _turn => self.exchange(),
        });
        Snapshot { notes: lock(&self.notes).clone(), drive: drive.unwrap_or_else(|why| Drive::Failed { why }) }
    }

    pub fn connect(&self, path: &Path) -> Result<(), String> {
        let _turn = lock(&self.turn);
        if !path.exists() {
            let bytes = encode(&lock(&self.notes)).map_err(|e| e.to_string())?;
            fs::write(path, bytes).map_err(|e| format!("Couldn't create the file there: {e}"))?;
        }
        fs::write(self.link(), path.to_string_lossy().as_bytes()).map_err(|e| e.to_string())
    }

    pub fn disconnect(&self) {
        let _turn = lock(&self.turn);
        let _ = fs::remove_file(self.link()); // already gone is fine
    }

    fn link(&self) -> PathBuf {
        self.dir.join("drive.txt")
    }

    /// Reads the Drive file, merges it with what's here, and writes back only if that changed something.
    fn exchange(&self) -> Result<Drive, String> {
        let Ok(path) = fs::read_to_string(self.link()).map(PathBuf::from) else {
            let folder = drive_folder();
            let found = folder.as_ref().map(|f| f.join(FILE_NAME)).filter(|f| f.exists());
            return Ok(Drive::Off { found, installed: folder.is_some() });
        };
        let unreachable = |e: io::Error| {
            eprintln!("Drive file {}: {e}", path.display());
            "Can't reach the Drive file. Check that Google Drive is running. Your notes are safe on this PC.".to_owned()
        };
        let mut bytes = Vec::new();
        File::open(&path).and_then(|f| f.take(MAX_BYTES).read_to_end(&mut bytes)).map_err(unreachable)?;
        let remote = decode(&bytes)
            .ok_or("That file isn't a notes backup, or it's damaged, so it was left untouched. Your notes are safe on this PC.")?;
        let merged = {
            let mut notes = lock(&self.notes);
            *notes = merge(&notes, &remote, now());
            notes.clone()
        };
        if merged != remote {
            // Written in place on purpose: replacing the file would give it a new identity in Drive and cut off the phone.
            fs::write(&path, encode(&merged).map_err(|e| e.to_string())?).map_err(unreachable)?;
        }
        self.save_local()?;
        Ok(Drive::Saved { at: now(), path })
    }

    pub fn save_local(&self) -> Result<(), String> {
        let mut saved = lock(&self.saved);
        let notes = lock(&self.notes).clone();
        if *saved == notes {
            return Ok(());
        }
        let (file, draft) = (self.dir.join(FILE_NAME), self.dir.join("notes.tmp"));
        encode(&notes)
            .and_then(|bytes| {
                let mut out = File::create(&draft)?;
                out.write_all(&bytes)?;
                out.sync_all() // so a power cut can't leave an empty file behind the rename
            })
            .and_then(|_| fs::rename(&draft, &file))
            .map_err(|e| format!("Couldn't save on this PC, so your last change isn't kept yet: {e}"))?;
        *saved = notes;
        Ok(())
    }
}

/// Google Drive for desktop shows up as a drive letter, or as a folder in the user's home when it mirrors files.
pub fn drive_folder() -> Option<PathBuf> {
    let letters = ('D'..='Z').map(|letter| PathBuf::from(format!("{letter}:\\")));
    let home = std::env::var_os("USERPROFILE").map(PathBuf::from);
    // ponytail: English and Spanish names; the file picker covers any other language.
    letters.chain(home).flat_map(|root| ["My Drive", "Mi unidad"].map(|name| root.join(name))).find(|p| p.is_dir())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::notes::tests::note;

    fn folder(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("quiet-notes-{}-{name}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn texts(notes: &[Note]) -> Vec<&str> {
        notes.iter().map(|n| n.text.as_str()).collect()
    }

    #[test]
    fn two_devices_share_one_file() {
        let dir = folder("share");
        let file = dir.join("drive.json.gz");
        let (pc, phone) = (Store::open(dir.join("pc")).unwrap(), Store::open(dir.join("phone")).unwrap());
        let t = now();
        pc.put(note(t, t, "from pc"));
        pc.connect(&file).unwrap();
        phone.put(note(t + 1, t + 1, "from phone"));
        phone.connect(&file).unwrap();
        assert_eq!(texts(&phone.sync().notes), ["from pc", "from phone"]);
        phone.put(note(t, t + 50, "edited on phone"));
        phone.sync();
        assert_eq!(texts(&pc.sync().notes), ["edited on phone", "from phone"]);
        drop(pc);
        assert_eq!(texts(&Store::open(dir.join("pc")).unwrap().sync().notes), ["edited on phone", "from phone"]);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn a_wrong_file_is_never_overwritten() {
        let dir = folder("wrong");
        let file = dir.join("holiday.jpg");
        fs::write(&file, b"not notes").unwrap();
        let store = Store::open(dir.join("pc")).unwrap();
        store.put(note(now(), now(), "mine"));
        store.connect(&file).unwrap();
        let after = store.sync();
        assert!(matches!(after.drive, Drive::Failed { .. }));
        assert_eq!(texts(&after.notes), ["mine"]);
        assert_eq!(fs::read(&file).unwrap(), b"not notes");
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn a_hanging_drive_never_blocks_saving() {
        let dir = folder("hang");
        let store = Store::open(dir.join("pc")).unwrap();
        store.connect(&dir.join("drive.json.gz")).unwrap();
        let _stuck = lock(&store.turn);
        store.put(note(now(), now(), "typed meanwhile"));
        assert_eq!(store.sync().drive, Drive::Busy);
        assert_eq!(texts(&Store::open(dir.join("pc")).unwrap().sync().notes), ["typed meanwhile"]);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn a_missing_drive_keeps_notes_local() {
        let dir = folder("missing");
        let file = dir.join("drive.json.gz");
        let store = Store::open(dir.join("pc")).unwrap();
        store.connect(&file).unwrap();
        fs::remove_file(&file).unwrap();
        store.put(note(now(), now(), "offline"));
        assert!(matches!(store.sync().drive, Drive::Failed { .. }));
        assert!(!file.exists());
        assert_eq!(texts(&Store::open(dir.join("pc")).unwrap().sync().notes), ["offline"]);
        fs::remove_dir_all(dir).unwrap();
    }
}
