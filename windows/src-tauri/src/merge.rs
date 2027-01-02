//! One note out of two versions of it. Must match Merge.kt in the Android app; both are tested with shared/merges.json.

use crate::notes::Note;

/// Two texts with more lines than this between them (times each other) aren't compared: the newest wins.
const MAX_CELLS: usize = 1_000_000;

/// `base` is the last version both sides had. If both changed since, each keeps what it changed, and the newest wins only
/// where they changed the same thing. Without a `base`, or if one side didn't change, the newest version wins. A note's
/// place goes by its own time, and so does its book, which an app without books leaves out. On a tie the content decides,
/// so that both devices end up with the same note.
pub fn join(mine: &Note, other: &Note, base: Option<&Note>) -> Note {
    let look = |n: &Note| (n.font, n.color, n.pinned, n.archived, n.justified, n.paged);
    let age = mine.modified.cmp(&other.modified);
    let age = age.then_with(|| mine.text.encode_utf16().cmp(other.text.encode_utf16())).then_with(|| look(mine).cmp(&look(other)));
    let (new, old) = if age.is_ge() { (mine, other) } else { (other, mine) };
    let place = if (mine.moved, mine.order) >= (other.moved, other.order) { mine } else { other };
    let shelf = (mine.filed.cmp(&other.filed)).then_with(|| mine.book.encode_utf16().cmp(other.book.encode_utf16()));
    let shelf = if shelf.is_ge() { mine } else { other };
    let joined = match base {
        Some(base) if old.modified > base.modified => join_changes(base, new, old),
        _ => new.clone(),
    };
    Note { order: place.order, moved: place.moved, book: shelf.book.clone(), filed: shelf.filed, ..joined }
}

fn join_changes(base: &Note, new: &Note, old: &Note) -> Note {
    let joined = Note {
        text: join_texts(&base.text, &new.text, &old.text),
        font: pick(base.font, new.font, old.font),
        color: pick(base.color, new.color, old.color),
        pinned: pick(base.pinned, new.pinned, old.pinned),
        archived: pick(base.archived, new.archived, old.archived),
        justified: pick(base.justified, new.justified, old.justified),
        paged: pick(base.paged, new.paged, old.paged),
        ..new.clone()
    };
    // Something both sides still have to hear about must count as newer than either.
    if joined == *new { joined } else { Note { modified: new.modified + 1, ..joined } }
}

fn pick<T: PartialEq>(base: T, new: T, old: T) -> T {
    if new == base { old } else { new }
}

pub fn join_texts(base: &str, new: &str, old: &str) -> String {
    let blank = |text: &str| text.trim().is_empty();
    if blank(new) || blank(old) || old == base || old == new {
        return new.into(); // a deleted note only stays deleted if that was the last thing to happen
    }
    if new == base {
        return old.into();
    }
    join_lines(base, new, old).filter(|text| !blank(text)).unwrap_or_else(|| new.into())
}

fn join_lines(base: &str, new: &str, old: &str) -> Option<String> {
    let (base, new, old) = (units(base), units(new), units(old));
    let (in_new, in_old) = (align(&base, &new)?, align(&base, &old)?);
    let mut joined: Vec<&str> = Vec::new();
    let (mut from_new, mut from_old) = (0, 0);
    for at in 0..=base.len() {
        let (added_new, added_old) = (added(&in_new, at, from_new, new.len()), added(&in_old, at, from_old, old.len()));
        joined.extend(join_added(&new[added_new.clone()], &old[added_old.clone()])?);
        (from_new, from_old) = (added_new.end, added_old.end);
        let Some(&was) = base.get(at) else { break };
        if let Some(line) = in_new[at] {
            from_new = line + 1;
            match in_old[at] {
                Some(other) if new[line] == was => joined.push(old[other]),
                None if new[line] == was => {} // removed by the other side
                _ => joined.push(new[line]),
            }
        }
        if let Some(line) = in_old[at] {
            from_old = line + 1;
        }
    }
    Some(joined.join("\n"))
}

/// What both sides added at the same place. A line that both added comes once, ticked if it is on either side.
fn join_added<'a>(new: &[&'a str], old: &[&'a str]) -> Option<Vec<&'a str>> {
    let (plain_new, plain_old): (Vec<_>, Vec<_>) = (new.iter().map(|l| unticked(l)).collect(), old.iter().map(|l| unticked(l)).collect());
    let places = align(&refs(&plain_new), &refs(&plain_old))?;
    let both = places.iter().enumerate().filter_map(|(i, place)| place.map(|j| (i, j))).filter(|&(i, j)| plain_new[i] == plain_old[j]);
    let mut joined = Vec::new();
    let (mut from_new, mut from_old) = (0, 0);
    for (i, j) in both.chain([(new.len(), old.len())]) {
        joined.extend(&old[from_old..j]);
        joined.extend(&new[from_new..i]);
        if i < new.len() {
            joined.push(if old[j] == plain_old[j] { new[i] } else { old[j] });
        }
        (from_new, from_old) = (i + 1, j + 1);
    }
    Some(joined)
}

/// The lines of one side that stand before line `at` of the base and weren't in it. They follow the last line that was.
fn added(places: &[Option<usize>], at: usize, from: usize, len: usize) -> std::ops::Range<usize> {
    if at > 0 && places[at - 1].is_none() {
        return from..from;
    }
    from..places[at..].iter().flatten().next().copied().unwrap_or(len)
}

/// The lines of a text. A block between ``` lines, such as a diagram, counts as one, so it never gets torn apart.
fn units(text: &str) -> Vec<&str> {
    let mut units = Vec::new();
    let (mut start, mut at, mut in_block) = (0, 0, false);
    for line in text.split('\n') {
        let end = at + line.len();
        if line.starts_with("```") {
            in_block = !in_block;
        }
        if !in_block {
            units.push(&text[start..end]);
            start = end + 1;
        }
        at = end + 1;
    }
    if in_block {
        units.push(&text[start..]);
    }
    units
}

/// Where each line of `base` is in `side`, maybe changed a little, or None if it's gone.
fn align(base: &[&str], side: &[&str]) -> Option<Vec<Option<usize>>> {
    let head = base.iter().zip(side).take_while(|(a, b)| a == b).count();
    let tail = base[head..].iter().rev().zip(side[head..].iter().rev()).take_while(|(a, b)| a == b).count();
    let (rows, columns) = (base.len() - head - tail, side.len() - head - tail);
    if rows * columns > MAX_CELLS {
        return None;
    }
    let words = |lines: &[&str]| -> Vec<Vec<u16>> { lines.iter().map(|line| words(line).encode_utf16().collect()).collect() };
    let (a, b) = (words(&base[head..head + rows]), words(&side[head..head + columns]));
    // A heading counts for more, so that the lines below it stay below it.
    let likeness = |i: usize, j: usize| match () {
        _ if base[head + i] == side[head + j] && base[head + i].starts_with('#') => 9,
        _ if base[head + i] == side[head + j] => 3,
        _ if alike(&a[i], &b[j]) => 1,
        _ => 0,
    };
    // The best total likeness of everything from line i of the base and line j of the side on.
    let mut best = vec![vec![0u32; columns + 1]; rows + 1];
    for i in (0..rows).rev() {
        for j in (0..columns).rev() {
            let paired = match likeness(i, j) {
                0 => 0,
                points => points + best[i + 1][j + 1],
            };
            best[i][j] = paired.max(best[i + 1][j]).max(best[i][j + 1]);
        }
    }
    let mut places: Vec<Option<usize>> = (0..head).map(Some).collect();
    let mut j = 0;
    for i in 0..rows {
        while j < columns && best[i][j] == best[i][j + 1] && best[i][j] > 0 {
            j += 1;
        }
        let points = if j < columns { likeness(i, j) } else { 0 };
        if points > 0 && best[i][j] == points + best[i + 1][j + 1] {
            places.push(Some(head + j));
            j += 1;
        } else {
            places.push(None);
        }
    }
    places.extend((side.len() - tail..side.len()).map(Some));
    Some(places)
}

/// A line without its list marker and checkbox.
fn words(line: &str) -> &str {
    let line = line.trim_start_matches([' ', '\t']);
    let Some(item) = ["- ", "* ", "+ "].iter().find_map(|mark| line.strip_prefix(mark)) else { return line };
    ["[ ] ", "[x] ", "[X] "].iter().find_map(|b| item.strip_prefix(b)).unwrap_or(item)
}

fn refs(lines: &[String]) -> Vec<&str> {
    lines.iter().map(String::as_str).collect()
}

fn unticked(line: &str) -> String {
    let words = words(line);
    line[..line.len() - words.len()].replace(['x', 'X'], " ") + words
}

/// Whether one may be an edit of the other: it goes on where the other stops, or half of the longer one is the same.
fn alike(a: &[u16], b: &[u16]) -> bool {
    let (short, long) = (a.len().min(b.len()), a.len().max(b.len()));
    let start = a.iter().zip(b).take_while(|(x, y)| x == y).count();
    let end = a.iter().rev().zip(b.iter().rev()).take(short - start).take_while(|(x, y)| x == y).count();
    short > 0 && (start == short || (start + end) * 2 >= long)
}

#[cfg(test)]
mod tests {
    use serde_json::Value;

    use super::*;
    use crate::notes::tests::note;

    #[test]
    fn joins_the_same_way_as_the_android_app() {
        let cases: Vec<Value> = serde_json::from_slice(&std::fs::read("../../shared/merges.json").unwrap()).unwrap();
        assert!(cases.len() > 20);
        for case in cases {
            let text = |name: &str| case[name].as_str().unwrap();
            assert_eq!(join_texts(text("base"), text("new"), text("old")), text("joined"), "{}", text("name"));
        }
    }

    #[test]
    fn both_sides_reach_the_same_note() {
        let base = note(1, 10, "- [ ] a\n- [ ] b");
        let phone = Note { color: 4, ..note(1, 20, "- [x] a\n- [ ] b") };
        let pc = Note { pinned: true, color: 5, order: 9, moved: 25, ..note(1, 30, "- [ ] a\n- [x] b") };
        let both = Note { pinned: true, color: 5, order: 9, moved: 25, ..note(1, 31, "- [x] a\n- [x] b") };
        assert_eq!(join(&phone, &pc, Some(&base)), both);
        assert_eq!(join(&pc, &phone, Some(&base)), both);
        assert_eq!(join(&phone, &both, Some(&phone)), both); // and then only one side has something new
        assert_eq!(join(&pc, &both, Some(&pc)), both);
        assert_eq!(join(&phone, &pc, None), pc);
        for tie in [note(1, 30, "- [ ] a\n- [x] c"), Note { color: 9, ..pc.clone() }, Note { order: 7, ..pc.clone() }] {
            for base in [None, Some(&base), Some(&pc)] {
                assert_eq!(join(&tie, &pc, base), join(&pc, &tie, base));
            }
        }
    }

    #[test]
    fn a_book_stays_when_another_device_does_not_know_about_it() {
        let base = note(1, 10, "a");
        let filed = Note { book: "Work".into(), filed: 20, ..note(1, 20, "a") };
        let typed = note(1, 30, "a b"); // by an older version of the app
        let both = Note { book: "Work".into(), filed: 20, ..typed.clone() };
        for base in [None, Some(&base), Some(&filed)] {
            assert_eq!(join(&filed, &typed, base), both);
            assert_eq!(join(&typed, &filed, base), both);
        }
        let later = Note { book: "Ideas".into(), filed: 25, ..note(1, 25, "a") };
        assert_eq!(join(&both, &later, None).book, "Ideas");
        let tie = Note { book: "Zoo".into(), ..filed.clone() };
        assert_eq!(join(&filed, &tie, None), join(&tie, &filed, None));
    }

    #[test]
    fn a_change_of_look_does_not_undo_a_tick() {
        let base = note(1, 10, "- [ ] a");
        let (ticked, pinned) = (note(1, 20, "- [x] a"), Note { pinned: true, ..note(1, 30, "- [ ] a") });
        assert_eq!(join(&ticked, &pinned, Some(&base)), Note { pinned: true, ..note(1, 31, "- [x] a") });
    }

    #[test]
    fn very_long_texts_fall_back_to_the_newest() {
        let long = |mark: &str| (0..1500).map(|i| format!("{mark}{i}")).collect::<Vec<_>>().join("\n");
        assert_eq!(join_texts(&long("a"), &long("b"), &long("c")), long("b"));
    }
}
