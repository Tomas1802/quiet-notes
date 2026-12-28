// A diagram lives inside the note's text, as one line of Excalidraw JSON between ``` fences.
// So it syncs, merges and undoes like any other text.

const FENCE = /^```excalidraw\n(\[.*\])\n```$/gm
const fence = (source) => `\`\`\`excalidraw\n${source}\n\`\`\``

/** Every readable diagram in `text`, with where its block starts and ends. Damaged ones stay plain text. */
export const findDiagrams = (text) => [...text.matchAll(FENCE)]
  .map((m) => ({ from: m.index, to: m.index + m[0].length, source: m[1] }))
  .filter(({ source }) => unpack(source))

/** The note without its diagrams. */
export const withoutDiagrams = (text) => findDiagrams(text)
  .reduceRight((rest, { from, to }) => rest.slice(0, from) + rest.slice(to + 1), text)

/**
 * The change that turns the diagram `old` into `source`, or removes it if `source` is empty.
 * If `old` is no longer in the note, or never was, `source` is added at `caret`.
 */
export function diagramChange(text, old, caret, source) {
  const all = findDiagrams(text)
  // The number only tells identical twins apart: another device may have added or removed diagrams meanwhile.
  const found = all[old?.index]?.source === old?.source ? all[old?.index] : all.find((d) => d.source === old?.source)
  if (found) return source ? { from: found.from, to: found.to, insert: fence(source) } : { from: found.from, to: Math.min(found.to + 1, text.length), insert: '' }
  if (!source) return null
  const at = outsideDiagrams(text, caret)
  const before = at > 0 && text[at - 1] !== '\n' ? '\n' : ''
  const after = text[at] === '\n' ? '' : '\n'
  return { from: at, to: at, insert: before + fence(source) + after }
}

/** `at`, or the end of the diagram it falls into. */
export const outsideDiagrams = (text, at) => findDiagrams(text).find((d) => d.from < at && at < d.to)?.to ?? at

// ---- the compact form ----

// What an element has when the note doesn't say otherwise. Saved notes rely on these: never change them.
const DEFAULTS = {
  angle: 0, strokeColor: '#1e1e1e', backgroundColor: 'transparent', fillStyle: 'solid', strokeWidth: 2, strokeStyle: 'solid',
  roughness: 1, opacity: 100, groupIds: [], frameId: null, roundness: null, boundElements: null, link: null, locked: false,
  fontSize: 20, fontFamily: 5, textAlign: 'left', verticalAlign: 'top', containerId: null, lineHeight: 1.25, autoResize: true,
  startBinding: null, endBinding: null, startArrowhead: null, endArrowhead: null, elbowed: false,
}
/** Excalidraw's own bookkeeping, which it rebuilds by itself. */
const DROPPED = new Set(['version', 'versionNonce', 'updated', 'isDeleted', 'index', 'lastCommittedPoint'])
/** Pictures would swell the notes file, and web pages inside a diagram could run their own code. */
const LEFT_OUT = new Set(['image', 'iframe', 'embeddable'])
const IDS = new Set(['id', 'containerId', 'frameId', 'elementId'])

const tenths = (value) => (Array.isArray(value) ? value.map(tenths) : Math.round(value * 10) / 10)
const ROUNDED = new Set(['x', 'y', 'width', 'height', 'points'])

/** Elements as short JSON, or '' when there is nothing to keep. */
export function pack(elements) {
  const kept = elements.filter((e) => !e.isDeleted && !LEFT_OUT.has(e.type))
  if (!kept.length) return ''
  const names = new Map()
  const rename = (id) => names.get(id) ?? names.set(id, names.size.toString(36)).get(id)
  const isDefault = (key, value) => value == null || value.length === 0
    ? DEFAULTS[key] == null || DEFAULTS[key].length === 0
    : JSON.stringify(value) === JSON.stringify(DEFAULTS[key])
  const slim = kept.map((e) => Object.fromEntries(Object.entries(e)
    .filter(([key, value]) => !DROPPED.has(key) && !isDefault(key, value) && !(key === 'originalText' && value === e.text))
    .map(([key, value]) => [key, ROUNDED.has(key) ? tenths(value) : value])
    .sort(([a], [b]) => (a < b ? -1 : 1)))) // one fixed order, so the same drawing always gives the same text
  return JSON.stringify(slim, (key, value) => {
    if (IDS.has(key) && typeof value === 'string') return rename(value)
    if (typeof value === 'number') return Math.round(value * 1e4) / 1e4
    if (key === 'link' && value) return value.replace(/([?&]element=)([^&]+)/, (_, start, id) => start + rename(id)) // to another element
    return key === 'groupIds' ? value.map(rename) : value
  }).replace(/[\u2028\u2029]/g, (c) => `\\u${c.charCodeAt(0).toString(16)}`) // JSON allows these line breaks, a one-line block doesn't
}

/** Back to full elements, or null if this isn't a diagram. */
export function unpack(source) {
  try {
    const rows = JSON.parse(source).filter((e) => !LEFT_OUT.has(e?.type))
    if (!rows.length || rows.some((e) => !e?.type || !e.id)) return null
    return rows.map((e) => ({ ...DEFAULTS, ...e, ...(e.text !== undefined && { originalText: e.originalText ?? e.text }) }))
  } catch {
    return null
  }
}

// ---- pictures ----

/** Excalidraw is large, so it loads the first time a diagram is drawn or opened. */
export function loadCanvas() {
  window.EXCALIDRAW_ASSET_PATH = new URL('./excalidraw/', document.baseURI).href
  return import('./canvas.js')
}

// ponytail: pictures stay until the app closes, about 100 KB each. Drop the oldest if someone draws for days.
const pictures = new Map()

/** The picture of a diagram if it's drawn already. If not, '' for now and `ready(url)` later. */
export function picture(source, dark, ready) {
  const key = `${dark} ${source}`
  let entry = pictures.get(key)
  if (!entry) {
    entry = { url: '' }
    entry.done = loadCanvas().then((canvas) => canvas.draw(unpack(source), dark)).then((url) => { entry.url = url })
    pictures.set(key, entry)
  }
  if (!entry.url) entry.done.then(() => ready(entry.url), (error) => console.error('diagram not drawn', error))
  return entry.url
}
