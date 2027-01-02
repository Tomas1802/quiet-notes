const ROOM_MS = 60_000

/** Sorts notes the way they are shown. A note's order is its creation time until someone moves it. */
export const byOrder = (a, b) => b.order - a.order || b.id - a.id

/**
 * New [id, order] pairs once the note at `at` was moved there. `notes` are in the order they are shown.
 * The notes below only give way when there is no number left in between. Must match Note.kt in the Android app.
 */
export function reorder(notes, at, now = Date.now()) {
  const above = notes[at - 1]?.order
  const below = notes[at + 1]?.order
  let order
  if (above === undefined) order = Math.max(now, (below ?? 0) + 1)
  else if (below === undefined) order = above - ROOM_MS
  else order = Math.min(above - 1, Math.floor((above + below) / 2))
  const changes = [[notes[at].id, order]]
  for (const note of notes.slice(at + 1)) {
    if (note.order < order) break
    changes.push([note.id, --order])
  }
  return changes
}

/** Two versions of a note as one: the newest text and look, in the newest place and the newest book. On a tie `theirs` wins. */
export function newest(mine, theirs) {
  if (!mine) return theirs
  const { order, moved } = mine.moved > theirs.moved ? mine : theirs
  const { book, filed } = mine.filed > theirs.filed ? mine : theirs
  return { ...(mine.modified > theirs.modified ? mine : theirs), order, moved, book, filed }
}
