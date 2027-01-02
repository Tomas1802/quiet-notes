// Keeps the notes and the files that Claude works on the same. The Rust side only reads and writes them (claude.rs).
import { findDiagrams } from './diagram.js'
import { colors, defaultFont, fonts } from './look.js'
import { toSketch } from './sketch.js'

const CHECK_EVERY_MS = 400
/** Someone who is typing pauses this long before Claude gets to see it. */
const PAUSE_MS = 1500
const FENCE = /^```excalidraw[ \t]*\n([\s\S]*?)\n```[ \t]*$/gm
const RESERVED = /^(con|prn|aux|nul|com\d|lpt\d)$/

const yes = (value) => (value === 'true' ? true : value === 'false' ? false : undefined)
const anyOf = (list) => (value) => {
  const at = list.findIndex((item) => item.name.toLowerCase() === value.toLowerCase())
  return at < 0 ? undefined : at
}
/** What the lines at the top of a file mean: how to write each one, and how to read it back. */
const LOOK = [
  ['book', 'book', String, (name) => name || undefined],
  ['color', 'color', (i) => (colors[i] ?? colors[0]).name, anyOf(colors)],
  ['font', 'font', (i) => (fonts[i] ?? fonts[0]).name, anyOf(fonts)],
  ['pinned', 'pinned', String, yes], ['archived', 'archived', String, yes],
  ['justified', 'justified', String, yes], ['pages', 'paged', String, yes],
]

/** Goes up with every change of a note. Its book can arrive from another device without the time of the last edit changing. */
export const versionOf = (note) => note.modified + (note.filed ?? 0)

const sketchText = (source) => `[\n${toSketch(JSON.parse(source)).map((row) => JSON.stringify(row)).join(',\n')}\n]`

/** A note as the file Claude sees. */
export function toFile(note) {
  const look = LOOK.map(([name, key, write]) => `${name}: ${write(note[key])}`)
  const text = findDiagrams(note.text).reduceRight((all, { from, to, source }) =>
    `${all.slice(0, from)}\`\`\`excalidraw\n${sketchText(source)}\n\`\`\`${all.slice(to)}`, note.text)
  return `---\n${[`id: ${note.id}`, ...look].join('\n')}\n---\n${text}`
}

/** What a file says: `{ id, look, text, problems }`. Diagrams in the text are still in their simple form. */
export function fromFile(content) {
  const all = content.replace(/^\uFEFF/, '').replace(/\r\n?/g, '\n')
  const head = all.match(/^---\n((?:[a-z]+:.*\n)*)---(?:\n|$)/)
  const lines = new Map((head?.[1] ?? '').split('\n').filter(Boolean).map((line) => [line.split(':', 1)[0], line.slice(line.indexOf(':') + 1).trim()]))
  const problems = []
  const look = Object.fromEntries(LOOK.flatMap(([name, key, , read]) => {
    if (!lines.has(name)) return []
    const value = read(lines.get(name))
    if (value === undefined) problems.push(`"${name}: ${lines.get(name)}" isn't possible`)
    return value === undefined ? [] : [[key, value]]
  }))
  return { id: Number(lines.get('id')) || null, look, text: head ? all.slice(head[0].length) : all, problems }
}

/**
 * Puts the diagrams of `text` back into the note's own form. `convert(rows, oldRows)` does one; those that look as in
 * `old`, or were done before (`known`), stay the same.
 */
export async function compact(text, old, convert, known = new Map()) {
  const before = findDiagrams(old).map(({ source }) => source)
  const untouched = new Map(before.map((source) => [sketchText(source), source]))
  let [result, end] = ['', 0]
  for (const [i, match] of [...text.matchAll(FENCE)].entries()) {
    let source = untouched.get(match[1]) ?? known.get(match[1])
    if (!source) {
      try {
        source = await convert(JSON.parse(match[1]), JSON.parse(before[i] ?? '[]'))
      } catch (error) {
        throw new Error(`diagram ${i + 1}: ${error.message}`)
      }
      if (!source) throw new Error(`diagram ${i + 1} is empty. To remove it, delete the whole block`)
      known.set(match[1], source)
    }
    result += `${text.slice(end, match.index)}\`\`\`excalidraw\n${source}\n\`\`\``
    end = match.index + match[0].length
  }
  return result + text.slice(end)
}

/** The one stretch that differs between two texts. */
export function difference(a, b) {
  const shortest = Math.min(a.length, b.length)
  let start = 0
  while (start < shortest && a[start] === b[start]) start++
  let tail = 0
  while (tail < shortest - start && a[a.length - 1 - tail] === b[b.length - 1 - tail]) tail++
  return { from: start, to: a.length - tail, insert: b.slice(start, b.length - tail) }
}

/** Both changes to `base`, or null if they touch the same place. */
export function mergeTexts(base, theirs, mine) {
  if (base === mine || theirs === mine) return theirs
  if (base === theirs) return mine
  const [a, b] = [difference(base, theirs), difference(base, mine)]
  if (a.to >= b.from && b.to >= a.from) return null
  const at = a.from > b.from ? b.insert.length - (b.to - b.from) : 0
  const merged = mine.slice(0, a.from + at) + a.insert + mine.slice(a.to + at)
  const diagrams = (text) => findDiagrams(text).length
  return diagrams(merged) === diagrams(theirs) + diagrams(mine) - diagrams(base) ? merged : null // none got damaged
}

const unticked = (text) => text.replace(/^([ \t]*[-*+] \[)[xX](?=\] )/gm, '$1 ')
/** Whether nothing but checkboxes differs. */
export const onlyTicked = (before, after) => before !== after && unticked(before) === unticked(after)

/** A readable file name for a new note, different from those `taken`. */
export function fileName(text, taken) {
  const title = text.replace(FENCE, '').split('\n').find((line) => line.trim()) ?? ''
  const words = title.replace(/\{[a-z]+:([^{}]+)\}/g, '$1').toLowerCase().match(/[\p{L}\p{N}]+/gu) ?? []
  const short = words.join('-').slice(0, 40).replace(/-+$/, '') || 'note'
  const base = RESERVED.test(short) ? `note-${short}` : short
  const used = new Set([...taken].map((name) => name.toLowerCase()))
  for (let i = 1; ; i++) {
    const name = `${base}${i > 1 ? `-${i}` : ''}.md`
    if (!used.has(name)) return name
  }
}

/**
 * The running connection. `api` reaches the files, `notes()` lists the notes, `books()` the names of their books, and
 * `refresh()` brings in changes from other devices. `busy(id)` tells if the person is in the middle of something there, and `apply(id, change)` makes Claude's
 * change and returns the note's new version. `opened()` finds the id of the note on screen. `memory` keeps what it knows
 * between starts of the app.
 */
export function createBridge({ api, notes, books = () => [], refresh, busy, apply, opened, convert, memory }) {
  let table = memory.load() ?? {} // by file name: the note's id, when the file last changed, and which version it holds
  const held = new Map() // by file name: the note's text and look as the file has them
  const problems = new Map()
  const drawn = new Map() // diagrams already converted, by what Claude wrote
  let status = null
  let timer
  let running = 0

  const find = (id) => notes().find((n) => n.id === id)
  const put = (name, entry) => { table = { ...table, [name]: entry }; memory.save(table) }
  const drop = (name) => { table = Object.fromEntries(Object.entries(table).filter(([n]) => n !== name)); memory.save(table); held.delete(name); problems.delete(name) }
  const nameOf = (id) => Object.keys(table).find((name) => table[name].id === id)

  /** Takes in a file that Claude changed. */
  async function take({ name, at, text: content }) {
    const entry = table[name]
    if (content === null) {
      problems.set(name, 'not readable as text, or too large')
      return put(name, { ...entry, at })
    }
    const file = fromFile(content)
    const id = entry?.id ?? (file.id && !nameOf(file.id) && !find(file.id)?.archived ? file.id : undefined)
    const note = find(id)
    const refuse = (why, version = 0) => { problems.set(name, why); put(name, { id: note?.id, at, version }) }
    if (note && !note.text.trim()) { // deleted meanwhile
      await api.remove(name, at)
      return drop(name)
    }
    if (!file.text.trim()) return refuse('is empty, so it was ignored. Only the person can delete a note')
    if (note && !held.has(name) && versionOf(note) !== entry?.version) {
      // Without knowing what the file was based on, its text could undo someone's work.
      if (content !== toFile(note)) return refuse('the note changed too while the app was closed, so your change was not used. Read the file again')
      held.set(name, note)
      return put(name, { id, at, version: versionOf(note) })
    }
    let theirs
    try {
      const own = note?.text ?? ''
      theirs = await compact(own.endsWith('\n') ? file.text : file.text.replace(/\n+$/, ''), held.get(name)?.text ?? own, convert, drawn)
    } catch (error) {
      return refuse(error.message, entry?.version)
    }
    if (busy(id)) return // the next round tries again
    const now = find(id) // the person may have typed while a diagram was converted
    const base = held.get(name) ?? now
    const text = now ? mergeTexts(base.text, theirs, now.text) : theirs
    if (text === null) return refuse('the person was changing the same place, so your last change was not used. Read the file again')
    // A line at the top that Claude left as it was doesn't undo what the person chose since.
    const look = Object.fromEntries(Object.entries(file.look).filter(([key, value]) => value !== base?.[key] && value !== now?.[key]))
    const target = now?.id ?? freshId()
    const changes = !now || text !== now.text || Object.keys(look).length > 0
    const version = changes ? await apply(target, { ...(!now && { font: defaultFont }), text, ...look }) : versionOf(now)
    const result = { ...now, ...look }
    const same = text === theirs && Object.entries(file.look).every(([key, value]) => result[key] === value)
    put(name, { id: target, at, version: same ? version : 0 }) // a merge has to be written back
    held.set(name, { ...file.look, text: theirs })
    if (file.problems.length) problems.set(name, file.problems.join('; '))
    else problems.delete(name)
  }

  function freshId() {
    let id = Date.now()
    while (find(id)) id++
    return id
  }

  /** Writes the notes that changed in the app, and removes the files of those that are gone. */
  async function give(files) {
    const shared = notes().filter((n) => !n.archived && n.text.trim())
    for (const note of shared) {
      const name = nameOf(note.id) ?? fileName(note.text, [...Object.keys(table), ...Object.keys(files)])
      if (table[name]?.version === versionOf(note) && name in files) continue
      const age = Date.now() - note.modified
      if (age >= 0 && age < PAUSE_MS && table[name]?.version !== 0) continue
      const at = await api.write(name, toFile(note), name in files ? table[name]?.at ?? null : null)
      if (at === null) continue // Claude was faster; the next round reads it
      if (table[name]?.version !== 0) problems.delete(name) // the person changed what it was about
      put(name, { id: note.id, at, version: versionOf(note) })
      held.set(name, note)
    }
    const ids = new Set(shared.map((n) => n.id))
    for (const [name, { id, at }] of Object.entries(table)) {
      if (id === undefined ? name in files : ids.has(id)) continue
      if (name in files) await api.remove(name, at)
      drop(name)
    }
  }

  async function report() {
    const shown = nameOf(await opened())
    const list = [...problems].map(([name, why]) => `- ${name}: ${why}`)
    const part = (lines) => (lines.length ? `\n${lines.join('\n')}` : ' none')
    const text = `The Notes app is running.\nNote on screen: ${shown ?? 'none'}\nBooks:${part(books().map((book) => `- ${book}`))}\nProblems:${part(list)}\n`
    if (text === status) return
    await api.write('_app.md', text, null)
    status = text
  }

  async function round() {
    const { files, changed } = await api.read(Object.fromEntries(Object.entries(table).map(([name, { at }]) => [name, at])))
    if (changed.length) await refresh()
    for (const file of changed) await take(file)
    await give(files)
    await report()
  }

  async function loop(run, onError) {
    try {
      await round()
      onError(null)
    } catch (error) {
      onError(error)
    }
    if (run === running) timer = setTimeout(loop, CHECK_EVERY_MS, run, onError)
  }

  return {
    round,
    start(onError) { clearTimeout(timer); loop(++running, onError) },
    stop() { running++; clearTimeout(timer) },
    names: () => Object.keys(table).filter((name) => table[name].id !== undefined),
    forget() { table = {}; memory.save(table); held.clear(); problems.clear(); status = null },
  }
}
