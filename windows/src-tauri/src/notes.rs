//! The file format and merge rules. They must match Note.kt in the Android app.

use std::collections::BTreeMap;
use std::io::{self, Read, Write};

use flate2::{read::GzDecoder, write::GzEncoder, Compression};
use serde::{Deserialize, Serialize};
use serde_json::Value;

/// `id` is the creation time. A note with blank text counts as deleted.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Note {
    pub id: i64,
    pub modified: i64,
    pub text: String,
    pub font: i64,
    pub color: i64,
    pub pinned: bool,
    pub archived: bool,
    pub justified: bool,
    /// Read page by page instead of scrolling.
    pub paged: bool,
}

impl Note {
    fn flags(&self) -> i64 {
        self.pinned as i64 + 2 * self.archived as i64 + 4 * self.justified as i64 + 8 * self.paged as i64
    }
}

const KEEP_DELETED_MS: i64 = 90 * 24 * 60 * 60 * 1000;
/// Far above any real set of notes; stops a wrongly picked file from exhausting memory.
pub const MAX_BYTES: u64 = 32 * 1024 * 1024;

/// The newest version of each note wins; on a tie `local` does.
pub fn merge(local: &[Note], remote: &[Note], now: i64) -> Vec<Note> {
    let mut newest: BTreeMap<i64, &Note> = BTreeMap::new();
    for note in remote.iter().chain(local) {
        let kept = newest.entry(note.id).or_insert(note);
        if note.modified >= kept.modified {
            *kept = note;
        }
    }
    newest
        .into_values()
        .filter(|n| !n.text.trim().is_empty() || n.modified > now - KEEP_DELETED_MS)
        .cloned()
        .collect()
}

/// One gzipped JSON row per note: [id, modified - id, flags, font, color, text].
pub fn encode(notes: &[Note]) -> io::Result<Vec<u8>> {
    let rows: Vec<_> = notes
        .iter()
        .map(|n| (n.id, n.modified.saturating_sub(n.id), n.flags(), n.font, n.color, &n.text))
        .collect();
    let mut gzip = GzEncoder::new(Vec::new(), Compression::best());
    gzip.write_all(&serde_json::to_vec(&rows)?)?;
    gzip.finish()
}

/// None means the bytes aren't a notes backup. Leftovers after the gzip data are ignored.
pub fn decode(bytes: &[u8]) -> Option<Vec<Note>> {
    if bytes.is_empty() {
        return Some(Vec::new());
    }
    let mut json = Vec::new();
    GzDecoder::new(bytes).take(MAX_BYTES + 1).read_to_end(&mut json).ok()?;
    if json.len() as u64 > MAX_BYTES {
        return None;
    }
    let rows: Vec<Vec<Value>> = serde_json::from_slice(&json).ok()?;
    rows.iter()
        .map(|row| {
            let number = |i: usize| row.get(i)?.as_i64();
            let (id, flags) = (number(0)?, number(2)?);
            Some(Note {
                id,
                modified: id.saturating_add(number(1)?),
                text: row.get(5)?.as_str()?.to_owned(),
                font: number(3)?,
                color: number(4)?,
                pinned: flags & 1 != 0,
                archived: flags & 2 != 0,
                justified: flags & 4 != 0,
                paged: flags & 8 != 0,
            })
        })
        .collect()
}

#[cfg(test)]
pub mod tests {
    use super::*;

    const NOW: i64 = 1_800_000_000_000;

    pub fn note(id: i64, modified: i64, text: &str) -> Note {
        Note { id, modified, text: text.into(), font: 0, color: 0, pinned: false, archived: false, justified: false, paged: false }
    }

    /// The same notes as in SharedFormatTest.kt.
    fn shared() -> Vec<Note> {
        vec![
            Note { font: 3, color: 5, pinned: true, ..note(NOW, NOW + 5, "# Title\n\"quoted\" / ñ 漢字 🌱\n- [x] done") },
            Note { archived: true, ..note(NOW + 1, NOW + 9, "b") },
            note(NOW + 2, NOW + 2, ""),
            Note { justified: true, paged: true, ..note(NOW + 3, NOW + 4, "{red:one} two") },
        ]
    }

    #[test]
    fn reads_what_both_apps_write() {
        let mine = "../../shared/from-windows.json.gz";
        if !std::path::Path::new(mine).exists() {
            std::fs::write(mine, encode(&shared()).unwrap()).unwrap();
        }
        for file in [mine, "../../shared/from-android.json.gz"] {
            assert_eq!(decode(&std::fs::read(file).unwrap()), Some(shared()), "{file}");
        }
    }

    #[test]
    fn keeps_every_flag() {
        for i in 0..16 {
            let flag = |bit: i32| i & bit != 0;
            let flagged = Note { pinned: flag(1), archived: flag(2), justified: flag(4), paged: flag(8), ..note(NOW, NOW, "a") };
            assert_eq!(decode(&encode(&[flagged.clone()]).unwrap()), Some(vec![flagged]));
        }
    }

    #[test]
    fn refuses_foreign_or_damaged_files() {
        assert_eq!(decode(b""), Some(vec![]));
        assert_eq!(decode(b"just some text"), None);
        let bytes = encode(&shared()).unwrap();
        assert_eq!(decode(&bytes[..bytes.len() / 2]), None);
        assert_eq!(decode(&[bytes, vec![7; 40]].concat()), Some(shared()));
        let mut gzip = GzEncoder::new(Vec::new(), Compression::best());
        gzip.write_all("[".repeat(200_000).as_bytes()).unwrap();
        assert_eq!(decode(&gzip.finish().unwrap()), None);
    }

    #[test]
    fn merge_keeps_the_newest_version() {
        let local = [note(NOW, NOW + 10, "local"), note(NOW + 1, NOW + 10, "old"), note(NOW + 3, NOW + 3, "tie local")];
        let remote = [note(NOW + 2, NOW + 2, "only remote"), note(NOW + 1, NOW + 20, "new"), note(NOW, NOW + 5, "stale"), note(NOW + 3, NOW + 3, "tie remote")];
        let texts: Vec<_> = merge(&local, &remote, NOW).into_iter().map(|n| n.text).collect();
        assert_eq!(texts, ["local", "new", "only remote", "tie local"]);
    }

    #[test]
    fn emptied_notes_stay_emptied_then_expire() {
        let emptied = [note(NOW, NOW + 10, "")];
        assert_eq!(merge(&[note(NOW, NOW, "text")], &emptied, NOW), emptied);
        assert_eq!(merge(&emptied, &[], NOW + 91 * 24 * 60 * 60 * 1000), []);
    }
}
