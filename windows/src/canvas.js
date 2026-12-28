// The drawing canvas: Excalidraw, trimmed to what a note needs.
import { CaptureUpdateAction, convertToExcalidrawElements, Excalidraw, exportToBlob, exportToSvg, MainMenu, restoreElements } from '@excalidraw/excalidraw'
import '@excalidraw/excalidraw/index.css'
import './canvas.css'
import { createElement as h, Fragment } from 'react'
import { createRoot } from 'react-dom/client'
import { pack, unpack } from './diagram.js'
import { between, checkSketch, lanes, toSketch } from './sketch.js'

const SAVE_DELAY_MS = 150
const MAX_PNG_SIDE = 1600
const PLAY_MS = 2600 // the longest it takes to show a change by Claude
const PLAY_STEP_MS = 260
const CURSOR_STAYS_MS = 2500
const CURSOR = { background: '#ffd8a8', stroke: '#d9480f' }
const { ClearCanvas, Help } = MainMenu.DefaultItems

const restore = (elements) => restoreElements(elements, null, { repairBindings: true })

/** What to export: the diagram on a transparent background. */
const scene = (elements, dark) => ({
  elements: restore(elements),
  appState: { exportBackground: false, exportWithDarkMode: dark, viewBackgroundColor: 'transparent' },
  files: null,
  exportPadding: 6,
})

/** The address of an SVG picture of the diagram. */
export async function draw(elements, dark) {
  const svg = await exportToSvg(scene(elements, dark))
  return URL.createObjectURL(new Blob([new XMLSerializer().serializeToString(svg)], { type: 'image/svg+xml' }))
}

/** The diagram as a PNG in base64, for Android, which can't show an SVG. `scale` is pixels per unit; large diagrams get fewer. */
export async function drawPng(elements, dark, scale) {
  const blob = await exportToBlob({
    ...scene(elements, dark),
    mimeType: 'image/png',
    getDimensions(width, height) {
      const fit = Math.min(scale, MAX_PNG_SIDE / Math.max(width, height))
      return { width: width * fit, height: height * fit, scale: fit }
    },
  })
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(reader.result.split(',')[1])
    reader.onerror = () => reject(reader.error)
    reader.readAsDataURL(blob)
  })
}

/** A fixed number for a name, so the same sketch always gives the same hand-drawn wobble. */
const seedOf = (name) => [...name].reduce((sum, c) => (Math.imul(sum, 31) + c.codePointAt(0)) >>> 1, 7)

/** Full elements for shapes and arrows with their words. */
function build(rows) {
  const drawn = (row) => ['freedraw', 'frame', 'magicframe'].includes(row.type)
  const elements = convertToExcalidrawElements(rows.filter((row) => !drawn(row)).map(({ start, end, label, ...row }) => ({
    roundness: { rectangle: { type: 3 }, diamond: { type: 2 }, arrow: { type: 2 } }[row.type] ?? null,
    ...row,
    seed: row.seed ?? seedOf(row.id),
    ...(label && { label: typeof label === 'object' ? { ...label, text: String(label.text) } : { text: String(label) } }),
  })), { regenerateIds: false })
  return [...elements.map((e) => (e.containerId ? { ...e, seed: seedOf(e.containerId) } : e)), ...rows.filter(drawn)]
}

/**
 * The packed diagram for Claude's simple `sketch` (see sketch.js). Shapes that are still as in `old` keep every detail.
 * Throws what is wrong with it.
 */
export async function fromSketch(sketch, old = []) {
  const rows = checkSketch(sketch)
  const before = new Map(checkSketch(toSketch(old)).map((row) => [row.id, JSON.stringify(row)]))
  const same = new Set(rows.filter((row) => before.get(row.id) === JSON.stringify(row)).map((row) => row.id))
  for (const { id, start, end } of rows) if ([start, end].some((to) => to !== undefined && !same.has(to))) same.delete(id)
  const byId = new Map(rows.map((row) => [row.id, row]))
  const lane = lanes(rows)
  const changed = rows.filter((row) => !same.has(row.id)).map((row) => {
    const automatic = row.start && row.end && !row.points
    const was = old.find((e) => e.id === row.id)
    return { ...(was && { seed: was.seed, roundness: was.roundness ?? null }), ...row, ...(automatic && between(byId.get(row.start), byId.get(row.end), lane.get(row.id))) }
  })
  const words = changed.filter((row) => row.text || row.label)
  if (words.length) await exportToBlob(scene(build(words.map(({ start, end, ...row }) => row)), false)) // loads the letters, so they measure right
  const built = Map.groupBy(build(changed), (e) => e.containerId ?? e.id)
  const kept = Map.groupBy(unpack(JSON.stringify(old)) ?? [], (e) => (same.has(e.containerId) ? e.containerId : e.id))
  const elements = rows.flatMap(({ id }) => (same.has(id) ? kept : built).get(id) ?? [])
    .map((e) => (e.containerId ? { ...e, id: `${e.containerId}/label` } : e)) // Claude doesn't see these ids, so it may use the same
  const bind = (to, now) => (to === undefined ? null : now?.elementId === to ? now : { elementId: to, focus: 0, gap: 6 })
  const linked = elements.map((e) => {
    const row = byId.get(e.id)
    return e.type === 'arrow' && row ? { ...e, startBinding: bind(row.start, e.startBinding), endBinding: bind(row.end, e.endBinding) } : e
  })
  return pack(linked.map((e) => ({ ...e, boundElements: linked.flatMap((other) => {
    if (other.containerId === e.id) return [{ type: 'text', id: other.id }]
    return [other.startBinding, other.endBinding].some((to) => to?.elementId === e.id) ? [{ id: other.id, type: 'arrow' }] : []
  }) })))
}

/** How an element looks, without what changes whenever a diagram is packed again. */
const looks = ({ type, x, y, width, height, points, text, strokeColor, backgroundColor, strokeStyle, strokeWidth, fillStyle, opacity, angle, fontSize }) =>
  JSON.stringify([type, x, y, width, height, points, text, strokeColor, backgroundColor, strokeStyle, strokeWidth, fillStyle, opacity, angle, fontSize])

/**
 * Shows the canvas in `container`. `onSave` gets the packed diagram after every change, `onDone` is for when the person
 * leaves. An empty canvas is only saved then, so clearing it to start over keeps the diagram's place in the note.
 * Returns `done`, which is what "Done" does, `play`, which shows a change by Claude, and `busy`, which saves what was
 * drawn unless the person is in the middle of a stroke or a word. Without `desktop`, exporting (a phone's web view can't
 * save files) and the list of keys are left out.
 */
export function openCanvas(container, elements, { dark, desktop = true, onSave, onDone }) {
  const initial = restore(elements)
  let latest = initial
  let saved = pack(initial)
  let timer
  let api
  let playing = 0
  let closed = false
  let begin
  const begun = new Promise((resolve) => { begin = resolve })
  function save(leaving) {
    clearTimeout(timer)
    if (playing) return // half a change isn't worth saving, and the note has all of it already
    const source = pack(latest)
    if (source === saved || (!source && !leaving)) return
    saved = source
    onSave(source)
  }
  /** Exports on white: on the canvas's own see-through background, dark lines would get lost. */
  const exportImage = () => api.updateScene({ appState: { viewBackgroundColor: '#ffffff', openDialog: { name: 'imageExport' } } })
  const root = createRoot(container)
  function done() {
    save(true)
    closed = true
    root.unmount()
    onDone()
  }
  function busy() {
    if (playing || !api) return true
    const { cursorButton, newElement, multiElement, editingTextElement } = api.getAppState()
    if (cursorButton === 'down' || newElement || multiElement || editingTextElement) return true
    latest = api.getSceneElements()
    save(false)
    return false
  }
  /** Brings the canvas to `source`: what's new appears shape by shape, under Claude's cursor. */
  async function play(source) {
    await begun
    playing++
    const sheet = container.querySelector('.excalidraw')
    sheet.inert = true // for a moment, so nothing drawn now gets lost
    const next = restore(unpack(source) ?? [])
    const shown = new Set(api.getSceneElements().map(looks))
    const fresh = next.filter((e) => !shown.has(looks(e)))
    const waiting = new Set(fresh.map((e) => e.id))
    const steps = fresh.filter((e) => !waiting.has(e.containerId)) // words come with their shape
    const still = matchMedia('(prefers-reduced-motion: reduce)').matches
    if (next.length) api.scrollToContent(next, { fitToContent: true, animate: !still })
    for (const step of still ? [] : steps) {
      if (closed) break
      for (const e of [step, ...next.filter((e) => e.containerId === step.id)]) waiting.delete(e.id)
      const [x, y] = [step.x + (step.points?.at(-1)[0] ?? step.width), step.y + (step.points?.at(-1)[1] ?? step.height)]
      api.updateScene({
        elements: next.filter((e) => !waiting.has(e.id)),
        collaborators: new Map([['claude', { username: 'Claude', pointer: { x, y, tool: 'pointer' }, color: CURSOR }]]),
        captureUpdate: CaptureUpdateAction.EVENTUALLY,
      })
      await new Promise((resolve) => { setTimeout(resolve, Math.min(PLAY_STEP_MS, PLAY_MS / steps.length)) })
    }
    playing--
    if (closed) return
    sheet.inert = false
    latest = next
    saved = pack(next)
    api.updateScene({ elements: next, captureUpdate: CaptureUpdateAction.IMMEDIATELY })
    setTimeout(() => { if (!closed && !playing) api.updateScene({ collaborators: new Map() }) }, CURSOR_STAYS_MS)
  }
  const drawing = h(Excalidraw, {
    initialData: { elements: initial, appState: { viewBackgroundColor: 'transparent' } },
    excalidrawAPI(ready) {
      api = ready
      begin()
      if (initial.length) requestAnimationFrame(() => api.scrollToContent(initial, { fitToContent: true, animate: false }))
    },
    theme: dark ? 'dark' : 'light',
    onChange(changed, { openDialog, viewBackgroundColor }) {
      if (!openDialog && viewBackgroundColor !== 'transparent') api.updateScene({ appState: { viewBackgroundColor: 'transparent' } })
      latest = changed
      clearTimeout(timer)
      timer = setTimeout(save, SAVE_DELAY_MS, false)
    },
    UIOptions: {
      canvasActions: { loadScene: false, saveToActiveFile: false, export: false, toggleTheme: false, changeViewBackgroundColor: false },
      tools: { image: false },
    },
    aiEnabled: false,
    validateEmbeddable: false,
    autoFocus: true,
    handleKeyboardGlobally: true,
  }, h(MainMenu, null, desktop && h(MainMenu.Item, { onSelect: exportImage }, 'Export image'), h(ClearCanvas), desktop && h(Help)))
  root.render(h(Fragment, null, drawing, h('button', { className: 'finish', onClick: done }, 'Done')))
  return { done, play, busy }
}
