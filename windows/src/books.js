// Which books there are, how each one looks, and on which shelf it stands. Must match Books.kt in the Android app; both are
// tested with shared/shelves.json. A book is only the name its notes carry, so there is no list of books to keep in step.
import look from '../../app/src/main/assets/books.json' with { type: 'json' }

/** Where notes from before there were books are. */
export const LEFTOVER = 'Notes'
export const NAME_LENGTH = 24
export const { marks, warm, cool } = look

export const bookOf = (note) => note.book || LEFTOVER

const before = (a, b) => (a < b ? -1 : a > b ? 1 : 0)
const plain = (name) => name.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()
/** The same number as String.hashCode in Kotlin. */
const hash = (name) => [...Array(name.length).keys()].reduce((h, i) => (Math.imul(h, 31) + name.charCodeAt(i)) | 0, 0) >>> 0

/** What a name is about decides its mark and its favorite cover. */
function kindOf(name) {
  const words = plain(name).split(/[^\p{L}]+/u)
  const fits = (start) => words.some((word) => (start.length < 4 ? word === start : word.startsWith(start)))
  return look.kinds.find((kind) => kind.words.some(fits))
    ?? { mark: look.others[hash(name) % look.others.length], cover: hash(name) % warm.length }
}

/** The books on the shelf, oldest first: `{ name, count, cover, mark, height }`. No two look alike while there are covers left. */
export function booksOf(notes) {
  const found = new Map()
  for (const note of notes) {
    if (!note.text.trim() && !note.filed) continue
    const name = bookOf(note)
    const { count, since } = found.get(name) ?? { count: 0, since: Infinity }
    found.set(name, { count: count + (note.text.trim() && !note.archived ? 1 : 0), since: Math.min(since, note.filed) })
  }
  const shown = [...found].filter(([, { count }]) => count > 0).sort(([a, x], [b, y]) => x.since - y.since || before(a, b))
  return shown.reduce((books, [name, { count }]) => {
    const kind = kindOf(name)
    const taken = new Set(books.slice(-(books.length % warm.length || warm.length)).map((b) => b.cover))
    let { cover } = kind
    for (let tries = 0; taken.has(cover) && tries < warm.length; tries++) cover = (cover + 1) % warm.length
    return [...books, { name, count, cover, mark: kind.mark, height: 190 + 6 * (hash(name) % 7) }]
  }, [])
}

/** The book that `name` means: one there is, whatever the capitals, or a new one. Null for no name at all. */
export function named(name, notes) {
  const clean = name.replace(/\s+/g, ' ').trim().slice(0, NAME_LENGTH).replace(/[\uD800-\uDBFF]$/, '').trim() // never half an emoji
  const there = [...booksOf(notes).map((b) => b.name), ...notes.filter((n) => n.text.trim()).map(bookOf)] // some have only archived notes
  return there.find((book) => plain(book) === plain(clean)) ?? (clean || null)
}

/** Whether a name takes two lines on its spine. */
export const isLong = (name) => name.length > 11

/** How many letters the longest line of a name has there. */
export function lettersOf(name) {
  if (!isLong(name)) return name.length
  const splits = [...name.matchAll(/ /g)].map(({ index }) => Math.max(index, name.length - index - 1))
  return Math.min(Math.ceil(name.length / 2) + 1, ...splits)
}

/** Books get thicker with every note. */
export const thickness = ({ name, count }) => Math.min(84, Math.max(isLong(name) ? 58 : 46, 42 + 2 * count))

/** Spreads books of these widths over shelves of `width`. The first shelf keeps `corner` free, for the lamp or the cat. */
export function shelve(widths, width, corner, gap = 4) {
  const shelves = [[]]
  let room = width - corner
  for (const [i, w] of widths.entries()) {
    if (w > room && (shelves.length === 1 || shelves.at(-1).length)) {
      shelves.push([])
      room = width
    }
    shelves.at(-1).push(i)
    room -= w + gap
  }
  return shelves
}
