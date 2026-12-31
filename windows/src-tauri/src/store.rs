//! Keeps the notes in memory, in a local file, and in the file in Google Drive.

use std::fs::{self, File};
use std::io::{self, Write};
use std::path::{Path, PathBuf};
use std::sync::{Mutex, MutexGuard, PoisonError, TryLockError};
use std::time::{SystemTime, UNIX_EPOCH};

use serde::Serialize;

use crate::google::{Google, Servers};
use crate::notes::{decode, encode, merge, Note};

const FILE_NAME: &str = "notes.json.gz";

#[derive(Clone, Debug, PartialEq, Serialize)]
#[serde(tag = "state", rename_all = "lowercase")]
pub enum Drive {
    Off,
    Saved { at: i64, email: String },
    /// `lapsed` means that only signing in again helps.
    Failed { why: String, lapsed: bool },
    /// An earlier sync is still waiting for Drive.
    Busy,
}

#[derive(Serialize)]
pub struct Snapshot {
    pub notes: Vec<Note>,
    pub drive: Drive,
}

/// The Drive file as this app last read or wrote it.
struct Seen {
    id: String,
    md5: String,
    notes: Vec<Note>,
    /// What was sent last. If the answer got lost, the file may hold it after all.
    sent: Vec<Note>,
}

pub struct Store {
    dir: PathBuf,
    pub google: Google,
    notes: Mutex<Vec<Note>>,
    /// What the local file holds, to skip needless writes. Always locked before `notes`.
    saved: Mutex<Vec<Note>>,
    /// Held while using Drive, which can be slow. Saving on this PC never waits for it.
    turn: Mutex<Option<Seen>>,
}

pub fn now() -> i64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_millis() as i64)
}

pub fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

impl Store {
    pub fn open(dir: PathBuf, servers: Servers) -> io::Result<Self> {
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
        let google = Google::open(&dir, servers);
        Ok(Self { dir, google, saved: Mutex::new(notes.clone()), notes: Mutex::new(notes), turn: Mutex::default() })
    }

    /// `was` is the version that `note` was made from. Another device's change may have come in since.
    pub fn put(&self, note: Note, was: Option<Note>) {
        let mut notes = lock(&self.notes);
        *notes = merge(&[note], &notes, was.as_slice(), now());
    }

    pub fn sync(&self) -> Snapshot {
        let drive = self.save_local().and_then(|_| match self.turn.try_lock() {
            Ok(mut seen) => self.exchange(&mut seen),
            Err(TryLockError::Poisoned(seen)) => self.exchange(&mut seen.into_inner()),
            Err(TryLockError::WouldBlock) => Ok(Drive::Busy),
        });
        let drive = match drive {
            _ if self.google.email().is_none() => Drive::Off, // also when they signed out during a slow sync
            Ok(drive) => drive,
            Err(why) => Drive::Failed { why, lapsed: self.google.lapsed() },
        };
        Snapshot { notes: lock(&self.notes).clone(), drive }
    }

    /// One more sync after any that is still running, so closing the app right after typing loses nothing.
    pub fn finish(&self) {
        drop(lock(&self.turn));
        self.sync();
    }

    pub fn sign_in(&self, browse: impl FnOnce(&str)) -> Result<(), String> {
        self.google.sign_in(browse)?;
        *lock(&self.turn) = None; // it may be another account
        Ok(())
    }

    /// Reads the Drive file, merges it with what's here, and writes back only if that changed something.
    fn exchange(&self, seen: &mut Option<Seen>) -> Result<Drive, String> {
        let Some(email) = self.google.email() else { return Ok(Drive::Off) };
        let saved = Drive::Saved { at: now(), email };
        let found = self.google.find(seen.as_ref().map(|s| s.id.as_str())).map_err(|t| t.why())?;
        if let (Some(file), Some(seen)) = (&found, &*seen) {
            if (&file.id, &file.md5) == (&seen.id, &seen.md5) && *lock(&self.notes) == seen.notes {
                return Ok(saved);
            }
        }
        let mut file = match found {
            Some(file) => file,
            None => self.google.create().map_err(|t| t.why())?,
        };
        let remote = decode(&self.google.read(&file.id).map_err(|t| t.why())?)
            .ok_or("The notes file in your Google Drive is damaged, so it was left untouched. Your notes are safe on this PC.")?;
        let base = match &*seen {
            Some(seen) if seen.id == file.id => if remote == seen.sent { &seen.sent } else { &seen.notes }.clone(),
            _ => fs::read(self.common(&file.id)).ok().and_then(|bytes| decode(&bytes)).unwrap_or_default(),
        };
        let merged = {
            let mut notes = lock(&self.notes);
            *notes = merge(&notes, &remote, &base, now());
            notes.clone()
        };
        self.save_local()?;
        // ponytail: another device can write between the read and the upload, a second or so. Its next sync puts back what this
        // overwrote, except in a note that both changed: there the newest version wins. A file per device would solve that.
        if merged != remote {
            // What came in is in the notes here now, even if the upload fails. Next time it mustn't look new on both sides.
            self.agree(seen, Seen { id: file.id.clone(), md5: file.md5, notes: remote, sent: merged.clone() })?;
            let bytes = encode(&merged).map_err(|e| e.to_string())?;
            file = self.google.write(&file.id, bytes).map_err(|t| t.why())?;
        }
        self.agree(seen, Seen { id: file.id, md5: file.md5, notes: merged.clone(), sent: merged })?;
        Ok(saved)
    }

    /// What this PC and the Drive file `id` had in common last. In a file, because what changed here while offline may have
    /// to wait for the next start of the app.
    fn common(&self, id: &str) -> PathBuf {
        self.dir.join(format!("shared-{id}.json.gz"))
    }

    fn agree(&self, seen: &mut Option<Seen>, now: Seen) -> Result<(), String> {
        if !matches!(seen, Some(seen) if (&seen.id, &seen.notes) == (&now.id, &now.notes)) {
            self.write(&self.common(&now.id), &now.notes)?;
        }
        *seen = Some(now);
        Ok(())
    }

    pub fn save_local(&self) -> Result<(), String> {
        let mut saved = lock(&self.saved);
        let notes = lock(&self.notes).clone();
        if *saved == notes {
            return Ok(());
        }
        self.write(&self.dir.join(FILE_NAME), &notes)?;
        *saved = notes;
        Ok(())
    }

    fn write(&self, file: &Path, notes: &[Note]) -> Result<(), String> {
        let draft = file.with_extension("tmp");
        encode(notes)
            .and_then(|bytes| {
                let mut out = File::create(&draft)?;
                out.write_all(&bytes)?;
                out.sync_all() // so a power cut can't leave an empty file behind the rename
            })
            .and_then(|_| fs::rename(&draft, file))
            .map_err(|e| format!("Couldn't save on this PC, so your last change isn't kept yet: {e}"))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::fake_drive::{FakeDrive, Uploads};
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

    fn device(dir: &Path, name: &str, drive: &FakeDrive) -> Store {
        let store = Store::open(dir.join(name), drive.servers()).unwrap();
        store.sign_in(|page| drive.agree(page)).unwrap();
        store
    }

    #[test]
    fn two_devices_share_one_file() {
        let (dir, drive) = (folder("share"), FakeDrive::start());
        let t = now();
        let (pc, phone) = (device(&dir, "pc", &drive), device(&dir, "phone", &drive));
        pc.put(note(t, t, "from pc"), None);
        pc.sync();
        phone.put(note(t + 1, t + 1, "from phone"), None);
        assert_eq!(texts(&phone.sync().notes), ["from pc", "from phone"]);
        phone.put(note(t, t + 50, "edited on phone"), None);
        phone.sync();
        assert_eq!(texts(&pc.sync().notes), ["edited on phone", "from phone"]);
        assert_eq!(drive.files().len(), 1);
        drop(pc);
        let again = Store::open(dir.join("pc"), drive.servers()).unwrap(); // still signed in after a restart
        assert!(matches!(again.sync().drive, Drive::Saved { email, .. } if email == "ana@example.com"));
        assert_eq!(texts(&again.sync().notes), ["edited on phone", "from phone"]);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn changes_on_two_devices_are_joined_even_after_a_restart() {
        let (dir, drive) = (folder("joined"), FakeDrive::start());
        let t = now();
        let (pc, phone) = (device(&dir, "pc", &drive), device(&dir, "phone", &drive));
        pc.put(note(t, t, "- [x] milk\n- [ ] eggs\n- [ ] tea"), None);
        pc.sync();
        phone.sync();
        phone.put(note(t, t + 10, "- [x] milk\n- [x] eggs\n- [ ] tea"), None); // offline, and then the app is closed
        phone.save_local().unwrap();
        drop(phone);
        pc.put(note(t, t + 20, "- [ ] eggs\n- [x] tea"), None);
        pc.sync();
        let phone = Store::open(dir.join("phone"), drive.servers()).unwrap();
        assert_eq!(texts(&phone.sync().notes), ["- [x] eggs\n- [x] tea"]);
        assert_eq!(texts(&pc.sync().notes), ["- [x] eggs\n- [x] tea"]);
        phone.put(note(t, t + 30, "- [ ] eggs\n- [x] tea"), None); // one side alone can undo anything
        phone.sync();
        assert_eq!(texts(&pc.sync().notes), ["- [ ] eggs\n- [x] tea"]);
        let before = drive.transfers();
        (phone.sync(), pc.sync());
        assert_eq!(drive.transfers(), before, "both agree, so nobody writes again");
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn what_came_in_is_not_new_again_after_a_failed_upload() {
        for restart in [false, true] {
            for (edited, wanted) in [("- [ ] milk\n- [ ] eggs\n- [x] tea", "- [ ] milk\n- [ ] eggs\n- [x] tea"), ("- [ ] milk\n- [ ] eggs", "- [ ] milk\n- [ ] eggs")] {
                let (dir, drive) = (folder("failed"), FakeDrive::start());
                let t = now();
                let (mut pc, phone) = (device(&dir, "pc", &drive), device(&dir, "phone", &drive));
                pc.put(note(t, t, "- [ ] milk"), None);
                pc.sync();
                phone.sync();
                phone.put(note(t, t + 10, "- [ ] milk\n- [ ] tea"), None);
                phone.sync();
                pc.put(note(t, t + 20, "- [ ] milk\n- [ ] eggs"), None);
                drive.set_uploads(Uploads::Fail);
                assert_eq!(texts(&pc.sync().notes), ["- [ ] milk\n- [ ] tea\n- [ ] eggs"]);
                if restart {
                    drop(pc);
                    pc = Store::open(dir.join("pc"), drive.servers()).unwrap();
                }
                pc.put(note(t, t + 30, edited), None);
                pc.sync();
                drive.set_uploads(Uploads::Work);
                assert_eq!(texts(&pc.sync().notes), [wanted]);
                assert_eq!(texts(&phone.sync().notes), [wanted]);
                fs::remove_dir_all(dir).unwrap();
            }
        }
    }

    #[test]
    fn unticking_counts_when_the_tick_arrived_without_an_answer() {
        let (dir, drive) = (folder("lost"), FakeDrive::start());
        let t = now();
        let pc = device(&dir, "pc", &drive);
        pc.put(note(t, t, "- [ ] milk"), None);
        pc.sync();
        drive.set_uploads(Uploads::LoseAnswers);
        pc.put(note(t, t + 10, "- [x] milk"), None);
        assert!(matches!(pc.sync().drive, Drive::Failed { .. }));
        drive.set_uploads(Uploads::Work);
        pc.put(note(t, t + 20, "- [ ] milk"), None);
        assert_eq!(texts(&pc.sync().notes), ["- [ ] milk"]);
        assert_eq!(texts(&decode(&drive.files()[0]).unwrap()), ["- [ ] milk"]);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn changes_with_the_same_time_settle() {
        let (dir, drive) = (folder("tie"), FakeDrive::start());
        let t = now();
        let (pc, phone) = (device(&dir, "pc", &drive), device(&dir, "phone", &drive));
        pc.put(note(t, t, "milk"), None);
        pc.sync();
        phone.sync();
        pc.put(note(t, t + 1, "milk and tea"), None);
        phone.put(note(t, t + 1, "milk and ham"), None);
        (pc.sync(), phone.sync(), pc.sync());
        let before = drive.transfers();
        assert_eq!(texts(&phone.sync().notes), ["milk and tea"]);
        assert_eq!(texts(&pc.sync().notes), ["milk and tea"]);
        assert!(drive.transfers() <= before + 1, "nobody writes again");
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn typing_while_a_change_comes_in_keeps_both() {
        let (dir, drive) = (folder("typing"), FakeDrive::start());
        let t = now();
        let pc = device(&dir, "pc", &drive);
        let shown = note(t, t, "- [ ] milk\n- [ ] eggs");
        pc.put(shown.clone(), None);
        pc.put(note(t, t + 5, "- [x] milk\n- [ ] eggs"), Some(shown.clone())); // the phone's, which the page hasn't heard of
        let typed = note(t, t + 9, "- [ ] milk\n- [ ] eggs and ham");
        pc.put(typed.clone(), Some(shown));
        pc.put(note(t, t + 11, "- [ ] milk\n- [ ] eggs and ham!"), Some(typed));
        assert_eq!(texts(&pc.sync().notes), ["- [x] milk\n- [ ] eggs and ham!"]);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn nothing_new_means_no_download_and_no_upload() {
        let (dir, drive) = (folder("idle"), FakeDrive::start());
        let pc = device(&dir, "pc", &drive);
        pc.put(note(now(), now(), "a"), None);
        pc.sync();
        let before = drive.transfers();
        pc.sync();
        pc.sync();
        assert_eq!(drive.transfers(), before);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn two_files_become_one() {
        let (dir, drive) = (folder("twins"), FakeDrive::start());
        let (pc, phone) = (device(&dir, "pc", &drive), device(&dir, "phone", &drive));
        let t = now();
        pc.put(note(t, t, "from pc"), None);
        phone.put(note(t + 1, t + 1, "from phone"), None);
        drive.hide_new_files(true); // as when both start at the same moment
        pc.sync();
        phone.sync();
        assert_eq!(drive.files().len(), 2);
        pc.sync();
        assert_eq!(drive.files().len(), 2, "keeps using the file it just made");
        drive.hide_new_files(false);
        phone.sync();
        assert_eq!(texts(&pc.sync().notes), ["from pc", "from phone"]);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn a_deleted_file_is_made_again() {
        let (dir, drive) = (folder("deleted"), FakeDrive::start());
        let pc = device(&dir, "pc", &drive);
        pc.put(note(now(), now(), "mine"), None);
        pc.sync();
        drive.delete_all();
        assert!(matches!(pc.sync().drive, Drive::Saved { .. }));
        assert_eq!(texts(&decode(&drive.files()[0]).unwrap()), ["mine"]);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn a_damaged_file_is_never_overwritten() {
        let (dir, drive) = (folder("damaged"), FakeDrive::start());
        drive.add(b"not notes");
        let pc = device(&dir, "pc", &drive);
        pc.put(note(now(), now(), "mine"), None);
        let after = pc.sync();
        assert!(matches!(after.drive, Drive::Failed { .. }));
        assert_eq!(texts(&after.notes), ["mine"]);
        assert_eq!(drive.files(), [b"not notes"]);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn a_slow_drive_never_blocks_saving() {
        let (dir, drive) = (folder("slow"), FakeDrive::start());
        let pc = device(&dir, "pc", &drive);
        let _stuck = lock(&pc.turn);
        pc.put(note(now(), now(), "typed meanwhile"), None);
        assert_eq!(pc.sync().drive, Drive::Busy);
        assert_eq!(texts(&Store::open(dir.join("pc"), drive.servers()).unwrap().sync().notes), ["typed meanwhile"]);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn closing_waits_for_a_sync_that_is_still_running() {
        let (dir, drive) = (folder("closing"), FakeDrive::start());
        let pc = device(&dir, "pc", &drive);
        std::thread::scope(|threads| {
            let turn = lock(&pc.turn);
            pc.put(note(now(), now(), "last words"), None);
            threads.spawn(|| pc.finish());
            std::thread::sleep(std::time::Duration::from_millis(100));
            assert!(drive.files().is_empty());
            drop(turn);
        });
        assert_eq!(texts(&decode(&drive.files()[0]).unwrap()), ["last words"]);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn being_offline_differs_from_being_signed_out() {
        let (dir, drive) = (folder("offline"), FakeDrive::start());
        let pc = device(&dir, "pc", &drive);
        pc.put(note(now(), now(), "mine"), None);
        drive.fail_with(503);
        assert!(matches!(pc.sync().drive, Drive::Failed { lapsed: false, .. }));
        drive.fail_with(401);
        assert!(matches!(pc.sync().drive, Drive::Failed { lapsed: false, .. }));
        drive.withdraw();
        assert!(matches!(pc.sync().drive, Drive::Failed { lapsed: true, .. }));
        let again = Store::open(dir.join("pc"), drive.servers()).unwrap(); // still says so after a restart
        assert!(matches!(again.sync().drive, Drive::Failed { lapsed: true, .. }));
        assert_eq!(texts(&again.sync().notes), ["mine"]);
        again.google.sign_out();
        assert_eq!(again.sync().drive, Drive::Off);
        assert!(!dir.join("pc/google.bin").exists());
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn the_sign_in_is_not_readable_on_disk() {
        let (dir, drive) = (folder("sealed"), FakeDrive::start());
        device(&dir, "pc", &drive);
        let sealed = fs::read(dir.join("pc/google.bin")).unwrap();
        for secret in ["refresh-1", "ana@"] {
            assert!(!sealed.windows(secret.len()).any(|w| w == secret.as_bytes()));
        }
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn saying_no_or_starting_over_leaves_you_signed_out() {
        let (dir, drive) = (folder("no"), FakeDrive::start());
        let pc = Store::open(dir.join("pc"), drive.servers()).unwrap();
        assert!(pc.sign_in(|page| drive.visit(page, "error=access_denied")).is_err());
        assert_eq!(pc.sync().drive, Drive::Off);
        pc.sign_in(|page| {
            drive.visit(&page.replace("state=", "state=forged"), "code=evil"); // someone else's answer is ignored
            pc.google.sign_out();
        })
        .unwrap();
        assert_eq!(pc.sync().drive, Drive::Off);
        fs::remove_dir_all(dir).unwrap();
    }
}
