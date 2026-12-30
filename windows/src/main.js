import './style.css'
import { backend } from './backend.js'
import { createBridge, mergeTexts } from './claude.js'
import { createClaudeView } from './claude-view.js'
import { findDiagrams, loadCanvas, picture, unpack } from './diagram.js'
import { createEditor } from './editor.js'
import { icon } from './icons.js'
import { colors, defaultFont, fontOrder, fonts, inks, noteStyle, themes, views } from './look.js'
import { escape, firstLine, pageHtml, preview } from './markdown.js'
import { createReader } from './reader.js'
import { startUpdater } from './updater.js'

const SAVE_DELAY_MS = 800
const CHECK_EVERY_MS = 5_000
const GLOW_MS = 5_000 // how long a card shows that Claude changed it
const SLOW_DRIVE_MS = 3_000
const HOLD_MS = 450
const HOLD_SLACK_PX = 8

const $ = (id) => document.getElementById(id)
const [board, next, page, panel, canvas, options, menu, driveBox] = ['board', 'next', 'page', 'panel', 'canvas', 'options', 'menu', 'drive'].map($)
const systemDark = matchMedia('(prefers-color-scheme: dark)')

let notes = []
let drive = { state: 'off' }
let signing = {} // { waiting } while Google's page is open in the browser, { why } if that went wrong
let place = 'notes'
let open = null // id of the note on the page
let reading = false // the open note is shown as pages
let held = null // id of the note whose options are open
let drawing = null // the open canvas: which note and diagram it shows, and how to play or close it
let followed = null // id of the note that opened by itself, to show Claude's work
let left = null // id of a followed note that the person closed
let glowing = new Map() // until when each card shows that Claude changed it
let drawn = ''
let drawnDrive = ''

const editor = createEditor($('editor'), { onChange: (text) => { followed = null; edit(open, { text }) }, onCaret: paintInk, openDiagram, dark: () => currentTheme().dark })
const reader = createReader($('reader'), {
  onPage(at, count) {
    $('count').textContent = `${at + 1} of ${count}`
    $('earlier').disabled = at === 0
    $('later').disabled = at === count - 1
  },
})

// ---- notes ----

/** A note that doesn't exist yet starts out blank. */
function find(id) {
  return notes.find((n) => n.id === id)
    ?? { id, modified: id, text: '', font: defaultFont, color: 0, pinned: false, archived: false, justified: false, paged: false }
}

function edit(id, change) {
  const old = find(id)
  // Always later than the version it replaces, even if another device's clock runs ahead.
  const note = { ...old, ...change, modified: Math.max(Date.now(), old.modified + 1) }
  notes = [...notes.filter((n) => n.id !== id), note]
  backend.put(note).catch(failed)
  syncSoon()
  if (id === open) paintPage()
  if (id === held) { paintOptions(); render() }
  return note.modified
}

let timer
function syncSoon() {
  clearTimeout(timer)
  timer = setTimeout(sync, SAVE_DELAY_MS)
}

function failed(error) {
  drive = { state: 'failed', why: String(error) }
  render()
}

let markLoaded
const loaded = new Promise((resolve) => { markLoaded = resolve })
async function sync(request = backend.sync()) {
  try {
    const latest = await request
    // Keep anything typed while the request was on its way.
    const mine = new Map(notes.map((n) => [n.id, n]))
    const incoming = latest.notes.map((n) => (mine.get(n.id)?.modified > n.modified ? mine.get(n.id) : n))
    const known = new Set(incoming.map((n) => n.id))
    notes = [...incoming, ...notes.filter((n) => !known.has(n.id))]
    markLoaded()
    if (latest.drive.state === 'busy') syncSoon()
    else drive = latest.drive
    if (open !== null) { editor.refresh(find(open).text); paintPage() }
    render()
  } catch (error) {
    failed(error)
  }
}

// ---- home ----

const date = new Intl.DateTimeFormat(undefined, { month: 'short', day: 'numeric' })

function card(note) {
  const pin = note.pinned ? `<span class="pinned" role="img" aria-label="Pinned">${icon('pin_filled')}</span>` : ''
  const body = settings.view === 'lines'
    ? `<span class="text">${firstLine(note.text)}</span>${pin}<time>${date.format(note.modified)}</time>`
    : `<span class="text">${preview(note.text, settings.view === 'pages' ? 2000 : 600)}</span>${pin}`
  const [diagram] = settings.view === 'lines' ? [] : findDiagrams(note.text)
  const url = diagram && picture(diagram.source, currentTheme().dark, render)
  const image = url ? `<img src="${url}" alt="Diagram">` : ''
  const claude = glowing.get(note.id) > Date.now()
  const tilt = ((note.id % 5) - 2) * 0.6
  return `<button class="note${note.pinned ? ' wide' : ''}${claude ? ' glowing' : ''}" data-id="${note.id}" title="Hold or right-click for options" style="${noteStyle(note)};--tilt:${tilt}deg">${body}${image}</button>`
}

function render() {
  const archive = place === 'archive'
  const shown = notes
    .filter((n) => n.archived === archive && n.text.trim())
    .sort((a, b) => b.pinned - a.pinned || b.modified - a.modified)
  const empty = archive ? 'Nothing archived. Hold a note, or right-click it, and choose Archive to put it away here.'
    : 'Nothing written yet. The blank page below is yours.'
  const html = shown.map(card).join('') || `<p class="empty">${empty}</p>`
  if (html !== drawn || board.className !== settings.view) {
    const focused = board.contains(document.activeElement) && document.activeElement.dataset.id
    board.className = settings.view
    board.innerHTML = drawn = html
    if (focused) cardOf(focused)?.focus()
    pack()
    for (const image of board.querySelectorAll('img')) image.onload = pack
  }
  next.hidden = archive
  next.style = noteStyle({ font: defaultFont, color: 0 })
  for (const tab of document.querySelectorAll('[data-place]')) tab.setAttribute('aria-pressed', tab.dataset.place === place)
  renderDrive()
}

const cardOf = (id) => board.querySelector(`[data-id="${id}"]`)

/** Lays the board out like bricks: every card spans as many 1px rows as it is tall. */
function pack() {
  if (settings.view !== 'board') return
  const cards = [...board.querySelectorAll('.note')]
  const heights = cards.map((c) => c.offsetHeight)
  cards.forEach((c, i) => { c.style.gridRowEnd = `span ${heights[i] + 12}` })
}
new ResizeObserver(pack).observe(board)
document.fonts.addEventListener('loadingdone', pack)

// ---- the open note ----

/** Morphs one sheet of paper into another; `to` runs after the change. */
async function morph(from, change, to) {
  if (!document.startViewTransition || matchMedia('(prefers-reduced-motion: reduce)').matches) return change()
  let target
  from.style.viewTransitionName = 'sheet'
  const transition = document.startViewTransition(() => {
    from.style.viewTransitionName = ''
    change()
    target = to()
    if (target) target.style.viewTransitionName = 'sheet'
  })
  await transition.finished
  if (target) target.style.viewTransitionName = ''
}

async function openNote(id, from, { toWrite = false } = {}) {
  if (open !== null) return
  open = id
  await morph(from, () => {
    panel.hidden = true
    page.showModal()
    editor.open(find(id).text)
    readAsPages(!toWrite && find(id).paged && find(id).text.trim() !== '', { restart: true })
    if (!find(id).text) editor.focus()
  }, () => page)
}

async function closeNote() {
  const id = open
  if (id === null) return
  left = id === followed ? id : null
  followed = null
  await morph(page, () => { open = null; page.close(); render() }, () => cardOf(id) ?? (next.hidden ? null : next))
  sync()
}

const newNote = () => openNote(Date.now(), next)

function button(el, name, label, pressed) {
  el.innerHTML = icon(name)
  el.title = label
  el.setAttribute('aria-label', label)
  if (pressed !== undefined) el.setAttribute('aria-pressed', pressed)
}

function paintPage() {
  const note = find(open)
  page.style = noteStyle(note)
  page.classList.toggle('justified', note.justified)
  if (reading) paintReader()
}

const paintReader = (how) => reader.show(pageHtml(find(open).text, (source) => {
  const url = picture(source, currentTheme().dark, () => reading && paintReader())
  return url ? `<img src="${url}" alt="Diagram">` : ''
}), how)

/** Shows the open note as pages, or as text to write in. */
function readAsPages(on, how) {
  reading = on
  panel.hidden = true
  for (const el of page.querySelectorAll('[data-when]')) el.hidden = (el.dataset.when === 'reading') !== on
  $('mode').hidden = !find(open).paged
  button($('mode'), on ? 'pen' : 'book', on ? 'Write' : 'Read by pages')
  paintPage()
  if (on) { paintReader(how); $('reader').focus() } else editor.focus()
}

function paintInk() {
  const ink = editor.ink()
  $('ink').className = ink ? `ink ${ink}` : ''
  for (const choice of panel.querySelectorAll('[data-ink]')) choice.setAttribute('aria-checked', choice.dataset.ink === (ink ?? ''))
}

// ---- a note's options ----

const switches = [
  ['pinned', 'pin', 'Pin'], ['archived', 'drawer', 'Archive'], ['justified', 'justify', 'Justify'], ['paged', 'book', 'Pages'],
]

function openOptions(id) {
  if (options.open) return
  held = id
  const radio = (kind, i, look, name, label = '') =>
    `<button role="radio" data-kind="${kind}" data-value="${i}" style="${noteStyle(look)}" ${label && `aria-label="${label}" title="${label}"`}>${name}</button>`
  options.innerHTML = `<h2>${firstLine(find(id).text)}</h2>
    <div class="switches">${switches.map(([key, name, label]) => `<button data-switch="${key}">${icon(name)}${label}</button>`).join('')}</div>
    <div class="colors" role="radiogroup" aria-label="Background color">${colors.map((c, i) => radio('color', i, { color: i }, '', c.name)).join('')}</div>
    <div class="fonts" role="radiogroup" aria-label="Font">${fontOrder.map((i) => radio('font', i, { font: i }, fonts[i].name)).join('')}</div>
    <button class="danger" data-delete="ask">${icon('delete')}Delete</button>
    <div class="confirm" hidden><p>Delete this note on all your devices? This can't be undone.</p>
      <button data-delete="no">Keep it</button><button class="danger" data-delete="yes">Delete note</button></div>`
  paintOptions()
  options.showModal()
}

function paintOptions() {
  const note = find(held)
  options.style = noteStyle(note)
  for (const el of options.querySelectorAll('[data-switch]')) el.setAttribute('aria-pressed', note[el.dataset.switch])
  for (const el of options.querySelectorAll('[data-kind]')) el.setAttribute('aria-checked', Number(el.dataset.value) === note[el.dataset.kind])
}

/** Swaps the options for the question, or back. */
function askToDelete(ask) {
  for (const el of options.children) el.hidden = el.matches('h2') ? false : el.matches('.confirm') !== ask
  options.querySelector(`[data-delete=${ask ? 'no' : 'ask'}]`).focus()
}

options.addEventListener('click', (e) => {
  const { switch: key, kind, value, delete: answer } = e.target.closest('button')?.dataset ?? {}
  if (kind) edit(held, { [kind]: Number(value) })
  if (key) edit(held, { [key]: !find(held)[key], ...(key === 'archived' && { pinned: false }) })
  if (answer === 'ask' || answer === 'no') askToDelete(answer === 'ask')
  if (answer === 'yes') edit(held, { text: '' })
  if (key === 'archived' || answer === 'yes') options.close() // it left the board
})
options.addEventListener('close', () => { held = null })
options.addEventListener('mousedown', (e) => { if (e.target === options && outside(options, e)) options.close() })

let holding // waits while a note is pressed
let press = null
const letGo = () => clearTimeout(holding)
board.addEventListener('pointerdown', (e) => {
  const note = e.target.closest('.note')
  press = { x: e.clientX, y: e.clientY, long: false }
  if (!note || e.button !== 0) return
  letGo()
  holding = setTimeout(() => { press.long = true; openOptions(Number(note.dataset.id)) }, HOLD_MS)
})
board.addEventListener('pointermove', (e) => {
  if (press && Math.hypot(e.clientX - press.x, e.clientY - press.y) > HOLD_SLACK_PX) letGo()
})
for (const end of ['pointerup', 'pointercancel', 'pointerleave']) board.addEventListener(end, letGo)
board.addEventListener('contextmenu', (e) => { // right-click, the menu key, or Shift+F10
  const note = e.target.closest('.note')
  if (!note) return
  e.preventDefault()
  letGo()
  openOptions(Number(note.dataset.id))
})

// ---- diagrams ----

/**
 * Opens a diagram of the note, `{ index, source }`, on a full-window canvas. Null starts a new one at the caret.
 * `shown` is how it looks at first, when that's an older version.
 */
async function openDiagram(diagram, shown = diagram?.source) {
  const id = open
  const { openCanvas } = await loadCanvas()
  if (open !== id) return // closed while Excalidraw was loading
  canvas.style = noteStyle(find(open))
  await morph(page, () => {
    if (!page.open) return // a double click got here first
    page.close() // a dialog would cover the canvas's own menus
    canvas.hidden = false
    drawing = { id, current: diagram }
    const back = () => {
      drawing = null
      canvas.hidden = true
      page.showModal()
      editor.focus()
    }
    try {
      Object.assign(drawing, openCanvas(canvas, shown ? unpack(shown) : [], {
        dark: currentTheme().dark,
        onSave: (source) => { followed = null; drawing.current = editor.setDiagram(drawing.current, source) },
        onDone: back,
      }))
    } catch (error) {
      console.error('damaged diagram', error)
      back()
    }
  }, () => canvas)
}

// ---- Claude ----

const bridge = createBridge({
  api: backend.claude,
  notes: () => notes,
  refresh: () => Promise.race([sync(), new Promise((resolve) => { setTimeout(resolve, SLOW_DRIVE_MS) })]),
  busy: (id) => drawing !== null && drawing.id === id && drawing.busy(),
  apply: applyClaude,
  opened: () => open,
  convert: async (rows, old) => (await loadCanvas()).fromSketch(rows, old),
  memory: { load: () => JSON.parse(localStorage.claudeFiles ?? 'null'), save: (table) => { localStorage.claudeFiles = JSON.stringify(table) } },
})
const claude = createClaudeView({
  box: $('claudePanel'),
  button: $('claude'),
  api: backend.claude,
  bridge,
  loaded,
  /** Takes back only what Claude changed, and keeps what the person did since. */
  restore({ id, before, change }) {
    const now = find(id)
    const text = mergeTexts(change.text, before.text, now.text)
    if (text === null) return false
    const look = Object.keys(change).filter((key) => key !== 'text' && now[key] === change[key]).map((key) => [key, before[key]])
    edit(id, { ...Object.fromEntries(look), text })
    if (id === open) editor.refresh(text, { undoable: true })
    render()
    return true
  },
})

/** The first diagram of `now` that wasn't in `was`, and what stood in its place. */
function newDiagram(was, now) {
  const before = findDiagrams(was).map(({ source }) => source)
  const all = findDiagrams(now)
  const index = all.findIndex(({ source }) => !before.includes(source))
  return index < 0 ? null : { index, source: all[index].source, before: all.length === before.length ? before[index] : undefined }
}

/** Makes a change by Claude, shows it happening, and returns the note's new version. The person's own open note never goes away for it. */
async function applyClaude(id, change) {
  const before = find(id)
  const isNew = !notes.some((n) => n.id === id)
  const free = (open === null || open === followed) && !options.open && id !== left && document.visibilityState === 'visible'
  const follow = claude.follows() && free && !change.archived && change.text !== before.text
  if (follow && open !== id) {
    drawing?.done()
    if (open !== null) await closeNote()
    await openNote(id, cardOf(id) ?? next, { toWrite: true })
    followed = id
    left = null
  }
  glowing = new Map([...glowing, [id, Date.now() + GLOW_MS]])
  setTimeout(render, GLOW_MS + 50)
  const version = edit(id, change)
  const drawn = newDiagram(before.text, change.text)
  const what = isNew ? 'Wrote' : change.archived ? 'Archived' : drawn ? 'Drew in' : 'Changed'
  claude.did({ id, what, text: change.text, before, change })
  render()
  if (open !== id) return version
  editor.refresh(change.text, { byClaude: true })
  if (reading) paintReader()
  const shown = drawing?.current?.source
  if (drawn && shown && drawn.before === shown) {
    drawing.current = { index: drawn.index, source: drawn.source }
    await drawing.play(drawn.source)
    return version
  }
  // A canvas that the person opened only closes if its diagram is gone.
  if (drawing && (followed === id || (shown && !findDiagrams(change.text).some((d) => d.source === shown)))) drawing.done()
  if (drawn && !drawing && followed === id) {
    await openDiagram(drawn, drawn.before)
    await drawing?.play(drawn.source)
  }
  return version
}

// ---- look ----

const settings = {
  get theme() { return themes.find((t) => t.name === localStorage.theme) },
  get view() { return views.some((v) => v.id === localStorage.view) ? localStorage.view : 'board' },
}

const currentTheme = () => settings.theme ?? themes.find((t) => t.dark === systemDark.matches)

function applyLook() {
  const chosen = settings.theme
  const theme = currentTheme()
  const root = document.documentElement.style
  for (const part of ['desk', 'paper', 'ink', 'soft', 'accent']) root.setProperty(`--${part}`, theme[part])
  colors.forEach((c, i) => root.setProperty(`--c${i}`, (theme.dark ? c.dark : c.light) ?? theme.paper))
  for (const ink of inks) root.setProperty(`--${ink.name}`, theme.dark ? ink.dark : ink.light)
  root.colorScheme = theme.dark ? 'dark' : 'light'
  Promise.resolve(backend.dark(chosen ? theme.dark : null)).catch(console.error)

  menu.querySelector('.views').innerHTML = views.map((v) =>
    `<button role="radio" data-view="${v.id}" aria-checked="${v.id === settings.view}">${icon(v.icon)}${v.name}</button>`).join('')
  const swatch = (name, shades) => `<button role="radio" data-theme="${name}" aria-checked="${name === (chosen?.name ?? '')}">
    <span class="desks">${shades.map((t) => `<span style="background:${t.desk}"><span style="background:${t.paper};color:${t.ink}"><i style="background:${t.accent}"></i></span></span>`).join('')}</span>${name || 'Windows'}</button>`
  menu.querySelector('.themes').innerHTML =
    swatch('', [themes.find((t) => !t.dark), themes.find((t) => t.dark)]) + themes.map((t) => swatch(t.name, [t])).join('')
}

// ---- Google Drive ----

function renderDrive() {
  const [name, label] = {
    off: ['cloud', 'Sign in with Google'], saved: ['cloud_done', 'Saved to Drive'], failed: ['cloud_off', 'Not saved to Drive'],
  }[drive.state]
  button($('cloud'), name, label)
  $('cloud').classList.toggle('failed', drive.state === 'failed')

  const text = signing.waiting ? 'Finish signing in in your browser. This page changes by itself when you\'re done.' : signing.why || {
    off: 'Sign in with the same Google account here and on your phone, and both show the same notes. They live in one small file in your Google Drive. Notes can\'t see anything else there.',
    saved: `Signed in as ${drive.email}. Every change saves by itself. Last checked at ${new Date(drive.at).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}.`,
    failed: drive.why,
  }[drive.state]
  const actions = [
    ...(drive.state === 'off' || drive.lapsed ? [['in', signing.waiting ? 'Open the browser again' : 'Sign in with Google']] : []),
    ...(drive.state === 'off' ? [] : [['out', 'Sign out']]),
  ]
  const html = `<h2>Google Drive</h2><p>${escape(text)}</p>
    ${actions.map(([how, name]) => `<button data-drive="${how}" class="${how === 'in' && !signing.waiting ? 'main' : ''}">${name}</button>`).join('')}`
  if (html !== drawnDrive) driveBox.innerHTML = drawnDrive = html
}

async function signIn() {
  const mine = signing = { waiting: true }
  renderDrive()
  let why
  await sync(backend.connect().catch((error) => { why = String(error); return backend.sync() }))
  if (signing !== mine) return // started over meanwhile
  signing = { why }
  renderDrive()
}

function signOut() {
  signing = {}
  sync(backend.disconnect())
}

// ---- wiring ----

for (const el of document.querySelectorAll('[data-icon]')) el.innerHTML = icon(el.dataset.icon)

document.querySelector('nav').addEventListener('click', (e) => {
  place = e.target.closest('[data-place]')?.dataset.place ?? place
  render()
})
board.addEventListener('click', (e) => {
  const note = e.target.closest('.note')
  if (note && !(e.detail && press?.long)) openNote(Number(note.dataset.id), note) // letting go after a long press is no click
})
next.addEventListener('click', newNote)
$('back').addEventListener('click', closeNote)
$('mode').addEventListener('click', () => readAsPages(!reading))
$('earlier').addEventListener('click', () => reader.turn(-1))
$('later').addEventListener('click', () => reader.turn(1))
$('draw').addEventListener('click', () => openDiagram(null))
$('ink').addEventListener('click', () => { panel.hidden = !panel.hidden; paintInk() })
panel.innerHTML = `<p>Select words, or click one, then pick a color.</p><div role="radiogroup" aria-label="Word color">${
  [{ name: '' }, ...inks].map(({ name }) => `<button role="radio" data-ink="${name}" class="ink ${name}" aria-label="${name || 'no color'}" title="${name || 'no color'}">A</button>`).join('')}</div>`
panel.addEventListener('click', (e) => {
  const ink = e.target.closest('[data-ink]')?.dataset.ink
  if (ink !== undefined) editor.setInk(ink || undefined)
})
// Picking a color must not take the selection away from the words.
for (const el of [panel, $('ink')]) el.addEventListener('mousedown', (e) => e.preventDefault())
page.addEventListener('cancel', (e) => { e.preventDefault(); closeNote() }) // Esc
page.addEventListener('mousedown', (e) => { if (e.target === page && outside(page, e)) closeNote() })
function outside(dialog, { clientX: x, clientY: y }) {
  const box = dialog.getBoundingClientRect()
  return x < box.left || x > box.right || y < box.top || y > box.bottom
}
menu.addEventListener('click', (e) => {
  const { view, theme } = e.target.closest('button')?.dataset ?? {}
  if (view !== undefined) localStorage.view = view
  if (theme !== undefined) localStorage.theme = theme
  if (view === undefined && theme === undefined) return
  applyLook()
  render()
  menu.querySelector(view === undefined ? `[data-theme="${theme}"]` : `[data-view="${view}"]`).focus() // applyLook redrew it
})
driveBox.addEventListener('click', (e) => {
  const how = e.target.closest('[data-drive]')?.dataset.drive
  if (how === 'in') signIn()
  if (how === 'out') signOut()
})
addEventListener('keydown', (e) => {
  if (e.ctrlKey && e.key.toLowerCase() === 'n') { e.preventDefault(); newNote() }
})
addEventListener('storage', () => { applyLook(); render() }) // the two halves of the design preview share one look
systemDark.addEventListener('change', () => { applyLook(); render() })
addEventListener('focus', () => sync())
setInterval(() => { if (document.visibilityState === 'visible' || claude.connected()) sync() }, CHECK_EVERY_MS)

applyLook()
sync()
startUpdater($('update'))
