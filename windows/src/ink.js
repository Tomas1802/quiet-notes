// Colored words live in the note's text as {red:some words}, so they sync, merge and undo like the rest of it.
import { inks } from './look.js'

const INK = new RegExp(`\\{(${inks.map((i) => i.name).join('|')}):([^{}\\n]+)\\}`, 'g')
/** What comes before a line's words: a heading, quote or list marker. */
export const LINE_START = /^(?:#{1,3} +|> ?|[ \t]*(?:[-*+] (?:\[[ xX]\] )?|\d+[.)] ))/
const INLINE_CODE = /`[^`\n]+`/g
/** What a color can't span: the end of a line, other colored words, and braces. */
const INK_END = new RegExp(`\\n|${INK.source}|[{}]`, 'g')
const WORD = /[\p{L}\p{N}\p{M}'’-]/u

/** Colored stretches of `text`: the braces span `from`..`to`, the words `start`..`end`. */
export const findInks = (text) => [...text.matchAll(INK)].map((m) => ({
  name: m[1], from: m.index, start: m.index + m[1].length + 2, end: m.index + m[0].length - 1, to: m.index + m[0].length,
}))

/** HTML for already escaped text. */
export const inkHtml = (html) => html.replace(INK, '<span class="ink $1">$2</span>')

/** The visible characters of a line, each with its color. */
function read(line) {
  const runs = findInks(line)
  return [...Array(line.length).keys()].flatMap((at) => {
    const run = runs.find((r) => r.from <= at && at < r.to)
    return run && (at < run.start || at >= run.end) ? [] : [{ at, char: line[at], ink: run?.name }]
  })
}

/** The line's text again, and where each visible character ended up. */
function write(chars) {
  let text = ''
  const places = chars.map(({ char, ink }, i) => {
    if (ink && ink !== chars[i - 1]?.ink) text += `{${ink}:`
    const place = text.length
    text += char
    if (ink && ink !== chars[i + 1]?.ink) text += '}'
    return place
  })
  return { text, places }
}

/** Which characters of a line to color: the selected ones without the spaces around them, or the word at the caret. */
function chosen(line, chars, from, to) {
  const lineStart = line.match(LINE_START)?.[0].length ?? 0
  let code = []
  const usable = (i) => chars[i] && chars[i].at >= lineStart && !'{}'.includes(chars[i].char) && !code.some(([a, b]) => a <= chars[i].at && chars[i].at < b)
  let [first, last] = [chars.findIndex((c) => c.at >= from), chars.findLastIndex((c) => c.at < to)]
  if (from === to) {
    const inWord = (i) => usable(i) && WORD.test(chars[i].char)
    first = first < 0 ? chars.length : first
    last = first - 1
    while (inWord(first - 1)) first--
    while (inWord(last + 1)) last++
  }
  const picked = new Set()
  if (first < 0) return picked
  // A color can go around inline code, but not inside it.
  code = [...line.matchAll(INLINE_CODE)].map((m) => [m.index, m.index + m[0].length])
    .filter(([a, b]) => !(chars[first]?.at <= a && chars[last]?.at >= b - 1))
  while (first <= last && (!usable(first) || !chars[first].char.trim())) first++
  while (last >= first && (!usable(last) || !chars[last].char.trim())) last--
  for (let i = first; i <= last; i++) if (usable(i)) picked.add(i)
  return picked
}

/**
 * Gives the words selected by `from`..`to` the color `ink`, or none if it's undefined. With just a caret, the word it's on.
 * Returns the change and the new selection, or null if there is nothing to color there.
 */
export function inkChange(text, from, to, ink) {
  let at = 0
  let code = false
  let change = null
  for (const line of text.split('\n')) {
    const [start, end] = [at, at + line.length]
    at = end + 1
    const fence = line.startsWith('```')
    if (fence) code = !code
    const touched = start <= to && end >= from
    const chars = touched && !fence && !code ? read(line) : []
    const picked = chosen(line, chars, Math.max(from - start, 0), Math.min(to, end) - start)
    if (!picked.size && !change) continue
    if (!touched) break
    const { text: written, places } = write(chars.map((c, i) => (picked.has(i) ? { ...c, ink } : c)))
    const result = chars.length ? written : line
    change ??= { from: start, to: start, insert: '' }
    const base = change.from + change.insert.length + (change.insert ? 1 : 0)
    change = { ...change, to: end, insert: change.insert + (change.insert ? '\n' : '') + result }
    if (!picked.size) continue
    const indexes = [...picked]
    change.anchor ??= base + places[indexes[0]]
    change.head = base + places[indexes.at(-1)] + 1
  }
  return change
}

/** The pieces of `words` that can hold a color, as [from, to]. */
export function pieces(words) {
  const ends = [...words.matchAll(INK_END)]
  return [...ends, null].map((next, i) => {
    const from = i ? ends[i - 1].index + ends[i - 1][0].length : 0
    const to = next?.index ?? words.length
    const mark = ends[i - 1]?.[0] === '\n' ? words.slice(from, to).match(LINE_START)?.[0].length ?? 0 : 0
    return [from + mark, to]
  })
}

/** The text from `from` to `to`, to copy. Of a color that reaches beyond them, only the words. */
export function copied(text, from, to) {
  const markers = findInks(text).filter((r) => r.from < from || r.to > to).flatMap((r) => [[r.from, r.start], [r.end, r.to]])
  const parts = [...markers, [to, to]].map(([start], i) => text.slice(Math.max(from, markers[i - 1]?.[1] ?? 0), Math.min(start, to)))
  return parts.join('')
}

/** The color at `at`, if any. */
export const inkAt = (text, at) => findInks(text).find((r) => r.from <= at && at <= r.to)?.name
