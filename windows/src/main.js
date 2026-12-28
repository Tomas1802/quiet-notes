import './style.css'
import { backend } from './backend.js'
import { findDiagrams, loadCanvas, picture, unpack } from './diagram.js'
import { createEditor } from './editor.js'
import { icon } from './icons.js'
import { colors, defaultFont, fontOrder, fonts, noteStyle, themes, views } from './look.js'
import { escape, firstLine, preview } from './markdown.js'
import { startUpdater } from './updater.js'

const SAVE_DELAY_MS = 800
const CHECK_EVERY_MS = 5_000

const $ = (id) => document.getElementById(id)
const [board, next, page, panel, canvas, menu, driveBox] = ['board', 'next', 'page', 'panel', 'canvas', 'menu', 'drive'].map($)
const systemDark = matchMedia('(prefers-color-scheme: dark)')

let notes = []
let drive = { state: 'off', installed: true }
let place = 'notes'
let open = null // id of the note on the page
let drawn = ''
let drawnDrive = ''

const editor = createEditor($('editor'), { onChange: (text) => edit(open, { text }), openDiagram, dark: () => currentTheme().dark })

// ---- notes ----

/** A note that doesn't exist yet starts out blank. */
function find(id) {
  return notes.find((n) => n.id === id)
    ?? { id, modified: id, text: '', font: defaultFont, color: 0, pinned: false, archived: false }
}

function edit(id, change) {
  const old = find(id)
  // Always later than the version it replaces, even if another device's clock runs ahead.
  const note = { ...old, ...change, modified: Math.max(Date.now(), old.modified + 1) }
  notes = [...notes.filter((n) => n.id !== id), note]
  backend.put(note).catch(failed)
  syncSoon()
  if (id === open) paintPage()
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

async function sync(request = backend.sync()) {
  try {
    const latest = await request
    // Keep anything typed while the request was on its way.
    const mine = new Map(notes.map((n) => [n.id, n]))
    const incoming = latest.notes.map((n) => (mine.get(n.id)?.modified > n.modified ? mine.get(n.id) : n))
    const known = new Set(incoming.map((n) => n.id))
    notes = [...incoming, ...notes.filter((n) => !known.has(n.id))]
    if (latest.drive.state === 'busy') syncSoon()
    else drive = latest.drive
    if (open !== null) editor.refresh(find(open).text)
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
  const drawing = diagram && picture(diagram.source, currentTheme().dark, render)
  const image = drawing ? `<img src="${drawing}" alt="Diagram">` : ''
  const tilt = ((note.id % 5) - 2) * 0.6
  return `<button class="note${note.pinned ? ' wide' : ''}" data-id="${note.id}" style="${noteStyle(note)};--tilt:${tilt}deg">${body}${image}</button>`
}

function render() {
  const archive = place === 'archive'
  const shown = notes
    .filter((n) => n.archived === archive && n.text.trim())
    .sort((a, b) => b.pinned - a.pinned || b.modified - a.modified)
  const empty = archive ? 'Nothing archived. Open a note and click the drawer to put it away here.'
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

async function openNote(id, from) {
  if (open !== null) return
  open = id
  await morph(from, () => {
    panel.hidden = true
    page.showModal()
    editor.open(find(id).text)
    paintPage()
    if (!find(id).text) editor.focus()
  }, () => page)
}

async function closeNote() {
  const id = open
  if (id === null) return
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
  button($('pin'), note.pinned ? 'pin_filled' : 'pin', note.pinned ? 'Unpin' : 'Pin')
  $('pin').hidden = note.archived
  button($('archive'), note.archived ? 'notes' : 'drawer', note.archived ? 'Move back to notes' : 'Archive')
  for (const choice of panel.querySelectorAll('[data-value]')) {
    choice.setAttribute('aria-checked', Number(choice.dataset.value) === (note[panel.dataset.kind] ?? 0))
  }
}

function togglePanel(kind) {
  const show = panel.hidden || panel.dataset.kind !== kind
  panel.hidden = !show
  if (!show) return
  panel.dataset.kind = kind
  panel.setAttribute('role', 'radiogroup')
  panel.setAttribute('aria-label', kind === 'font' ? 'Font' : 'Background color')
  panel.innerHTML = kind === 'font'
    ? fontOrder.map((i) => `<button role="radio" data-value="${i}" style="${noteStyle({ font: i })}">${fonts[i].name}</button>`).join('')
    : colors.map((c, i) => `<button role="radio" class="swatch" data-value="${i}" aria-label="${c.name}" title="${c.name}" style="${noteStyle({ color: i })}"></button>`).join('')
  paintPage()
  panel.querySelector('[aria-checked=true]')?.scrollIntoView({ block: 'nearest', inline: 'center' })
}

// ---- diagrams ----

/** Opens a diagram of the note, `{ index, source }`, on a full-window canvas. Null starts a new one at the caret. */
async function openDiagram(diagram) {
  const id = open
  const { openCanvas } = await loadCanvas()
  if (open !== id) return // closed while Excalidraw was loading
  canvas.style = noteStyle(find(open))
  let current = diagram
  await morph(page, () => {
    if (!page.open) return // a double click got here first
    page.close() // a dialog would cover the canvas's own menus
    canvas.hidden = false
    const back = () => {
      canvas.hidden = true
      page.showModal()
      editor.focus()
    }
    try {
      openCanvas(canvas, diagram ? unpack(diagram.source) : [], {
        dark: currentTheme().dark,
        onSave: (source) => { current = editor.setDiagram(current, source) },
        onDone: back,
      })
    } catch (error) {
      console.error('damaged diagram', error)
      back()
    }
  }, () => canvas)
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
    off: ['cloud', 'Connect Google Drive'], saved: ['cloud_done', 'Saved to Drive'], failed: ['cloud_off', 'Not saved to Drive'],
  }[drive.state]
  button($('cloud'), name, label)
  $('cloud').classList.toggle('failed', drive.state === 'failed')

  const text = {
    off: drive.found ? 'Your notes file is already in this PC\'s Google Drive.'
      : drive.installed ? 'Keep your notes in one small file in Google Drive, shared with your phone.'
        : 'Google Drive for desktop isn\'t running on this PC. Install it from google.com/drive/download and sign in with the same account as your phone, then come back here.',
    saved: `Every change saves by itself. Last checked at ${new Date(drive.at).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}.`,
    failed: drive.why,
  }[drive.state]
  const path = drive.path ?? drive.found
  const actions = drive.state === 'saved' ? [['disconnect', 'Disconnect']] : [
    ...(drive.found ? [['found', 'Use this file']] : []),
    ['open', 'Use my phone\'s file'],
    ['create', 'Create a new file'],
    ...(drive.state === 'failed' ? [['disconnect', 'Disconnect']] : []),
  ].filter(([how]) => !(drive.found && how === 'open'))
  const html = `<h2>Google Drive</h2><p>${escape(text)}</p>${path ? `<p class="path">${escape(path)}</p>` : ''}
    ${actions.map(([how, name], i) => `<button data-drive="${how}" class="${i === 0 && drive.state !== 'saved' ? 'main' : ''}">${escape(name)}</button>`).join('')}`
  if (html !== drawnDrive) driveBox.innerHTML = drawnDrive = html
}

// ---- wiring ----

for (const el of document.querySelectorAll('[data-icon]')) el.innerHTML = icon(el.dataset.icon)

document.querySelector('nav').addEventListener('click', (e) => {
  place = e.target.closest('[data-place]')?.dataset.place ?? place
  render()
})
board.addEventListener('click', (e) => {
  const note = e.target.closest('.note')
  if (note) openNote(Number(note.dataset.id), note)
})
next.addEventListener('click', newNote)
$('back').addEventListener('click', closeNote)
$('pin').addEventListener('click', () => edit(open, { pinned: !find(open).pinned }))
$('archive').addEventListener('click', () => {
  edit(open, { archived: !find(open).archived, pinned: false })
  closeNote()
})
$('fonts').addEventListener('click', () => togglePanel('font'))
$('colors').addEventListener('click', () => togglePanel('color'))
$('draw').addEventListener('click', () => openDiagram(null))
panel.addEventListener('click', (e) => {
  const value = e.target.closest('[data-value]')?.dataset.value
  if (value !== undefined) edit(open, { [panel.dataset.kind]: Number(value) })
})
page.addEventListener('cancel', (e) => { e.preventDefault(); closeNote() }) // Esc
page.addEventListener('mousedown', (e) => { if (e.target === page && outside(e)) closeNote() })
function outside({ clientX: x, clientY: y }) {
  const box = page.getBoundingClientRect()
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
  if (how) sync(how === 'disconnect' ? backend.disconnect() : backend.connect(how))
})
addEventListener('keydown', (e) => {
  if (e.ctrlKey && e.key.toLowerCase() === 'n') { e.preventDefault(); newNote() }
})
addEventListener('storage', () => { applyLook(); render() }) // the two halves of the design preview share one look
systemDark.addEventListener('change', () => { applyLook(); render() })
addEventListener('focus', () => sync())
setInterval(() => { if (document.visibilityState === 'visible') sync() }, CHECK_EVERY_MS)

applyLook()
sync()
startUpdater($('update'))
