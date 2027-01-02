import Sortable from 'sortablejs'
import './style.css'
import { backend } from './backend.js'
import { bookOf, booksOf, LEFTOVER, named } from './books.js'
import { createBridge, mergeTexts, onlyTicked, versionOf } from './claude.js'
import { createClaudeView } from './claude-view.js'
import { findDiagrams, loadCanvas, picture, unpack } from './diagram.js'
import { createEditor } from './editor.js'
import { icon } from './icons.js'
import { colors, defaultFont, fontOrder, fonts, inks, lampOff, noteStyle, sceneOf, systemTheme, themes, views } from './look.js'
import { escape, firstLine, pageHtml, preview } from './markdown.js'
import { byOrder, newest, reorder } from './order.js'
import { createReader } from './reader.js'
import { askName, choicesHtml, coverStyle, shelfHtml, titleHtml } from './shelf.js'
import { startUpdater } from './updater.js'

const SAVE_DELAY_MS = 800
const CHECK_EVERY_MS = 5_000
const GLOW_MS = 5_000 // how long a card shows that Claude changed it
const SLOW_DRIVE_MS = 3_000
const HOLD_MS = 450
const HOLD_SLACK_PX = 8

const $ = (id) => document.getElementById(id)
const [shelf, board, next, page, panel, canvas, options, menu, driveBox] = ['shelf', 'board', 'next', 'page', 'panel', 'canvas', 'options', 'menu', 'drive'].map($)
const sections = [...board.querySelectorAll('section')] // the pinned notes, then the others
const systemDark = matchMedia('(prefers-color-scheme: dark)')

let notes = []
let drive = { state: 'off' }
let signing = {} // { waiting } while Google's page is open in the browser, { why } if that went wrong
let place = 'shelf' // or 'book', or 'archive'
let inside = null // name of the book that is open
let picking = false // the shelf asks which book a new note is for
let shelfAt = 0 // how far the shelf was scrolled when a book was opened
let open = null // id of the note on the page
let startedIn = '' // the book that the note on the page is for, until it exists
let reading = false // the open note is shown as pages
let held = null // id of the note whose options are open
let drawing = null // the open canvas: which note and diagram it shows, and how to play or close it
let followed = null // id of the note that opened by itself, to show Claude's work
let left = null // id of a followed note that the person closed
let inView = false // the window was on screen a moment ago; asking takes a while, and what someone types meanwhile must not be lost
let pressed = false // a card is held or dragged, so the board must stay as it is
let glowing = new Map() // until when each card shows that Claude changed it
let drawn = ''
let drawnShelf = ''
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

const books = () => booksOf(notes)

/** A note that doesn't exist yet starts out blank. */
function find(id) {
  const book = id === open ? startedIn : ''
  return notes.find((n) => n.id === id)
    ?? { id, modified: id, order: id, moved: 0, book, filed: book ? id : 0, text: '', font: defaultFont, color: 0, pinned: false, archived: false, justified: false, paged: false }
}

function edit(id, change) {
  const old = find(id)
  // Always later than the version it replaces, even if another device's clock runs ahead.
  const filed = change.book === undefined || change.book === old.book ? old.filed : Math.max(Date.now(), old.filed + 1)
  const note = { ...old, filed, ...change, modified: Math.max(Date.now(), old.modified + 1) }
  put(note)
  if (id === open) paintPage()
  if (id === held) { paintOptions(); render() }
  return versionOf(note)
}

function put(note) {
  const was = notes.find((n) => n.id === note.id)
  notes = [...notes.filter((n) => n.id !== note.id), note]
  backend.put(note, was).catch(failed)
  syncSoon()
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
    const incoming = latest.notes.map((n) => newest(mine.get(n.id), n))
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

function card(note) {
  const pin = note.pinned ? `<span class="pinned" role="img" aria-label="Pinned">${icon('pin_filled')}</span>` : ''
  const [diagram] = findDiagrams(note.text)
  const url = diagram && picture(diagram.source, currentTheme().dark, render)
  const image = url ? `<img src="${url}" alt="Diagram">` : ''
  const claude = glowing.get(note.id) > Date.now()
  return `<button class="note${claude ? ' glowing' : ''}" data-id="${note.id}" title="Drag to move. Hold or right-click for options." style="${noteStyle(note)}"><span class="text">${preview(note.text.replace(/\n\s*\n/g, '\n'))}</span>${pin}${image}</button>`
}

function render() {
  const all = books()
  const book = all.find((b) => b.name === inside)
  if (place === 'book' && !book) place = 'shelf' // its last note left
  const scene = sceneOf(currentTheme())
  document.body.dataset.place = place
  shelf.hidden = place !== 'shelf'
  board.hidden = place === 'shelf'
  next.hidden = place === 'archive'
  $('spine').hidden = place !== 'book'
  document.body.style = place === 'book' ? coverStyle(book, scene) : ''
  if (place === 'shelf') drawShelf(all, scene)
  else if (!pressed) drawBoard(place === 'archive')
  redraw($('title'), place === 'archive' ? '' : titleHtml(place === 'book' ? book : null, scene, { lit: settings.lit, picking, empty: !all.length }))
  redraw(next, picking ? '<span>Pick a book and start writing.<u>Not now</u></span>' : '<span class="caret"></span><span>Write here</span>')
  next.classList.toggle('asking', picking)
  next.style = noteStyle({ font: defaultFont, color: 0 })
  for (const tab of document.querySelectorAll('[data-go]')) tab.setAttribute('aria-pressed', tab.dataset.go === place)
  renderDrive()
}

/** Changes `el` only if needed, so that what is in use there stays. */
function redraw(el, html) {
  if (el.drawn !== html) el.innerHTML = html
  el.drawn = html
}

function drawShelf(all, scene) {
  const gutter = parseFloat(getComputedStyle(document.documentElement).getPropertyValue('--gutter'))
  const html = shelfHtml(all, scene, { lit: settings.lit, width: shelf.clientWidth, gutter })
  shelf.className = `${picking ? 'picking' : ''} ${settings.lit ? '' : 'dark'}`
  if (html === drawnShelf) return
  const focused = shelf.contains(document.activeElement) && document.activeElement
  shelf.innerHTML = drawnShelf = html
  if (focused) (focused.matches('.lamp') ? shelf.querySelector('.lamp') : spineOf(focused.dataset.book))?.focus()
}
new ResizeObserver(() => { if (place === 'shelf') render() }).observe(shelf)

const spineOf = (name) => shelf.querySelector(`[data-book="${CSS.escape(name)}"]`)

function drawBoard(archive) {
  const shown = notes.filter((n) => n.archived === archive && n.text.trim() && (archive || bookOf(n) === inside)).sort(byOrder)
  const parts = [shown.filter((n) => n.pinned), shown.filter((n) => !n.pinned)]
  const html = parts.map((part) => part.map(card).join(''))
  const state = [archive, settings.view, ...html].join('<hr>')
  if (state === drawn) return
  const focused = board.contains(document.activeElement) && document.activeElement.dataset.id
  board.className = settings.view
  sections.forEach((section, i) => { section.innerHTML = html[i] })
  drawn = state
  board.querySelectorAll('h2').forEach((title, i) => { title.hidden = !parts[0].length || !parts[i].length })
  const empty = board.querySelector('.empty')
  empty.hidden = shown.length > 0
  empty.textContent = 'Nothing archived. Hold a note, or right-click it, and choose Archive to put it away here.'
  if (focused) cardOf(focused)?.focus()
  pack()
  for (const image of board.querySelectorAll('img')) image.onload = pack
}

const cardOf = (id) => board.querySelector(`[data-id="${id}"]`)

/** Lays the grid out like bricks: every card spans as many 1px rows as it is tall. */
function pack() {
  if (settings.view !== 'grid') return
  const cards = [...board.querySelectorAll('.note')]
  const heights = cards.map((c) => c.offsetHeight)
  cards.forEach((c, i) => { c.style.gridRowEnd = `span ${heights[i] + 12}` })
}
new ResizeObserver(pack).observe(board)
document.fonts.addEventListener('loadingdone', pack)

/** Keeps the note at `at` there. `cards` are its section's cards as they are shown now. */
function keepOrder(cards, at) {
  for (const [id, order] of reorder(cards.map((c) => find(Number(c.dataset.id))), at)) {
    put({ ...find(id), order, moved: Math.max(Date.now(), find(id).moved + 1) })
  }
  render()
}

for (const section of sections) {
  Sortable.create(section, {
    animation: 180,
    forceFallback: true, // the web view keeps the browser's own dragging for files
    fallbackTolerance: HOLD_SLACK_PX,
    delay: 250, // a finger that moves at once is scrolling
    delayOnTouchOnly: true,
    ghostClass: 'gap',
    fallbackClass: 'lifted',
    scrollSensitivity: 90,
    scrollSpeed: 14,
    onStart: letGo,
    onEnd: ({ item, oldIndex, newIndex }) => {
      if (newIndex !== oldIndex) keepOrder([...section.children], [...section.children].indexOf(item))
    },
  })
}
board.addEventListener('keydown', (e) => { // Alt and an arrow move the card in focus
  const step = { ArrowLeft: -1, ArrowUp: -1, ArrowRight: 1, ArrowDown: 1 }[e.key]
  const note = e.target.closest('.note')
  if (!e.altKey || !step || !note) return
  e.preventDefault()
  const cards = [...note.parentElement.children]
  const at = cards.indexOf(note)
  if (cards[at + step]) keepOrder(cards.toSpliced(at, 1).toSpliced(at + step, 0, note), at + step)
})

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

async function openNote(id, from, { toWrite = false, book = '' } = {}) {
  if (open !== null) return
  open = id
  startedIn = book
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
  const book = bookOf(find(id))
  await morph(page, () => { open = null; page.close(); render() }, () => (place === 'shelf' ? spineOf(book) : cardOf(id)) ?? (next.hidden ? null : next))
  sync()
}

// ---- books ----

async function openBook(name) {
  shelfAt = scrollY
  await morph(spineOf(name), () => { place = 'book'; inside = name; render(); scrollTo(0, 0); $('spine').focus() }, () => $('spine'))
}

async function closeBook() {
  await morph($('spine'), () => { place = 'shelf'; render(); scrollTo(0, shelfAt); spineOf(inside)?.focus() }, () => spineOf(inside))
}

async function startNote(book, from) {
  picking = false
  await openNote(Date.now(), from, { book })
  render()
}

/** Every note starts in a book: the open one, or one that the person picks. */
function newNote() {
  if (open !== null || $('naming').open || options.open) return
  if (place === 'book') return startNote(inside, next)
  place = 'shelf'
  if (!books().length) return nameBook('Start writing', (name) => startNote(name, next))
  picking = !picking
  render()
  if (picking) shelf.querySelector('.spine').focus()
}

/** The book that a name gives, as it would stand on the shelf among these `others`. */
function bookNamed(name, others) {
  const exact = named(name, others)
  const note = { ...find(Date.now()), text: 'new', book: exact, filed: Date.now() }
  return exact && booksOf([...others, note]).find((b) => b.name === exact)
}
const nameBook = (action, done, from) => askName($('naming'), {
  action: (name) => (from && notes.some((n) => n.text.trim() && bookOf(n) === name && name !== from) ? 'Join the books' : action),
  done, name: from, scene: sceneOf(currentTheme()),
  look: (name) => bookNamed(name, notes.filter((n) => bookOf(n) !== from)), // it may only change its capitals
})

function renameBook(from, to) {
  // One step later than before, and not now, so that the book keeps its place on the shelf.
  if (to !== from) for (const note of notes.filter((n) => bookOf(n) === from && n.text.trim())) edit(note.id, { book: to, filed: note.filed + 1 })
  inside = to
  render()
}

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
  const [all, own] = [books(), bookOf(find(id))] // its own book may only have archived notes
  const radio = (kind, i, look, name, label = '') =>
    `<button role="radio" data-kind="${kind}" data-value="${i}" style="${noteStyle(look)}" ${label && `aria-label="${label}" title="${label}"`}>${name}</button>`
  options.innerHTML = `<h2>${firstLine(find(id).text)}</h2>
    <div class="switches">${switches.map(([key, name, label]) => `<button data-switch="${key}">${icon(name)}${label}</button>`).join('')}</div>
    ${choicesHtml(all.some((b) => b.name === own) ? all : [...all, bookNamed(own, notes)], sceneOf(currentTheme()))}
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
  for (const el of options.querySelectorAll('[role=radio][data-book]')) el.setAttribute('aria-checked', el.dataset.book === bookOf(note))
  for (const el of options.querySelectorAll('[data-kind]')) el.setAttribute('aria-checked', Number(el.dataset.value) === note[el.dataset.kind])
}

/** Swaps the options for the question, or back. */
function askToDelete(ask) {
  for (const el of options.children) el.hidden = el.matches('h2') ? false : el.matches('.confirm') !== ask
  options.querySelector(`[data-delete=${ask ? 'no' : 'ask'}]`).focus()
}

options.addEventListener('click', (e) => {
  const { switch: key, kind, value, delete: answer, book } = e.target.closest('button')?.dataset ?? {}
  const move = (name) => {
    edit(held, { book: name })
    options.close()
    if (place === 'shelf') shelf.querySelector('.spine').focus() // the book lost its last note
  }
  if (kind) edit(held, { [kind]: Number(value) })
  if (key) edit(held, { [key]: !find(held)[key], ...(key === 'archived' && { pinned: false }) })
  if (book) move(book)
  if (book === '') nameBook('Move it there', move)
  if (answer === 'ask' || answer === 'no') askToDelete(answer === 'ask')
  if (answer === 'yes') edit(held, { text: '' })
  if (key === 'archived' || answer === 'yes') options.close() // it left the board
})
options.addEventListener('close', () => { held = null })
options.addEventListener('mousedown', (e) => { if (e.target === options && outside(options, e)) options.close() })

let holding // waits while a note is pressed
let press = null
function letGo() {
  clearTimeout(holding)
  board.querySelector('.held')?.classList.remove('held')
}
board.addEventListener('pointerdown', (e) => {
  const note = e.target.closest('.note')
  press = { x: e.clientX, y: e.clientY, long: false, moved: false }
  if (!note || e.button !== 0) return
  pressed = true
  letGo()
  holding = setTimeout(() => { press.long = true; note.classList.add('held') }, HOLD_MS)
})
board.addEventListener('pointermove', (e) => {
  if (!press || Math.hypot(e.clientX - press.x, e.clientY - press.y) <= HOLD_SLACK_PX) return
  press.moved = true
  letGo()
})
board.addEventListener('pointerup', (e) => { // only now, because a held note can still be dragged
  const note = e.target.closest('.held')
  if (note) openOptions(Number(note.dataset.id))
})
for (const end of ['pointerup', 'pointercancel']) {
  document.addEventListener(end, () => {
    pressed = false
    setTimeout(render) // after the click, which needs the card it began on
  })
}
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
  notes: () => notes.map((n) => (n.book ? n : { ...n, book: LEFTOVER })),
  books: () => books().map((b) => b.name),
  refresh: () => Promise.race([sync(), new Promise((resolve) => { setTimeout(resolve, SLOW_DRIVE_MS) })]),
  busy: (id) => drawing !== null && drawing.id === id && drawing.busy(),
  apply: applyClaude,
  async opened() {
    inView = await backend.inView()
    return inView ? open : null
  },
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
async function applyClaude(id, asked) {
  const before = find(id)
  const isNew = !notes.some((n) => n.id === id)
  const book = asked.book ?? (isNew ? LEFTOVER : undefined)
  const change = book === undefined ? asked : { ...asked, book: named(book, notes) }
  const free = (open === null || open === followed) && !options.open && id !== left && inView
  const follow = claude.follows() && free && !change.archived && change.text !== before.text && !onlyTicked(before.text, change.text)
  if (follow && open !== id) {
    drawing?.done()
    if (open !== null) await closeNote()
    await openNote(id, (place === 'shelf' ? spineOf(change.book ?? bookOf(before)) : cardOf(id)) ?? next, { toWrite: true })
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
  get lit() { return localStorage.lamp !== 'off' },
  get view() { return views.some((v) => v.id === localStorage.view) ? localStorage.view : 'grid' },
}

function currentTheme() {
  const theme = settings.theme ?? systemTheme(systemDark.matches)
  return theme.name === lampOff.name && !settings.lit ? lampOff : theme
}

function applyLook() {
  const chosen = settings.theme
  const theme = currentTheme()
  const root = document.documentElement.style
  for (const part of ['desk', 'paper', 'ink', 'soft', 'accent']) root.setProperty(`--${part}`, theme[part])
  colors.forEach((c, i) => root.setProperty(`--c${i}`, (theme.dark ? c.dark : c.light) ?? theme.paper))
  for (const ink of inks) root.setProperty(`--${ink.name}`, theme.dark ? ink.dark : ink.light)
  root.colorScheme = theme.dark ? 'dark' : 'light'
  const scene = sceneOf(theme)
  const wall = { wall: scene.wall, 'wall-ink': scene.ink, 'wall-soft': scene.soft, board: scene.board, edge: scene.edge, under: scene.under }
  for (const [part, color] of Object.entries(wall)) root.setProperty(`--${part}`, color)
  const sheet = scene.page ?? [theme.paper, theme.soft, theme.accent]
  for (const [i, part] of ['sheet', 'sheet-ink', 'sheet-caret'].entries()) root.setProperty(`--${part}`, sheet[i])
  root.setProperty('--wall-scheme', theme.dark || theme.scene ? 'dark' : 'light') // both walls of their own are dark
  root.setProperty('--book-font', `F${scene.font}`)
  Promise.resolve(backend.dark(chosen ? theme.dark || Boolean(theme.scene) : null)).catch(console.error)

  menu.querySelector('.views').innerHTML = views.map((v) =>
    `<button role="radio" data-view="${v.id}" aria-checked="${v.id === settings.view}">${icon(v.icon)}${v.name}</button>`).join('')
  const swatch = (name, shades) => `<button role="radio" data-theme="${name}" aria-checked="${name === (chosen?.name ?? '')}">
    <span class="desks">${shades.map((t) => `<span style="background:${sceneOf(t).wall}"><span style="background:${t.paper};color:${t.ink}"><i style="background:${t.accent}"></i></span></span>`).join('')}</span>${name || 'Windows'}</button>`
  menu.querySelector('.themes').innerHTML =
    swatch('', [systemTheme(false), systemTheme(true)]) + themes.map((t) => swatch(t.name, [t])).join('')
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

// ---- starting with Windows ----

const startup = $('startup')
const startupNote = $('startupNote').textContent

async function setStartup(on) {
  const problem = await backend.startup.set(on).then(() => null, String)
  $('startupNote').textContent = problem ?? startupNote
  $('startupNote').classList.toggle('problem', problem !== null)
  await paintStartup()
}
const paintStartup = async () => startup.setAttribute('aria-checked', await backend.startup.get())

// ---- wiring ----

for (const el of document.querySelectorAll('[data-icon]')) el.innerHTML = icon(el.dataset.icon)

document.querySelector('nav').addEventListener('click', (e) => {
  const { go } = e.target.closest('[data-go]')?.dataset ?? {}
  if (!go) return
  if (go === 'shelf' && place === 'book') return closeBook()
  place = go
  picking = false
  render()
})
shelf.addEventListener('click', (e) => {
  const target = e.target.closest('button')
  const { book } = target?.dataset ?? {}
  if (target?.matches('.lamp')) {
    localStorage.lamp = settings.lit ? 'off' : 'on'
    applyLook()
    render()
  } else if (book === '') nameBook('Start writing', (name) => startNote(name, next))
  else if (book) picking ? startNote(book, target) : openBook(book)
})
$('spine').addEventListener('click', closeBook)
$('title').addEventListener('click', (e) => { if (e.target.closest('#rename')) nameBook('Rename', (name) => renameBook(inside, name), inside) })
board.addEventListener('click', (e) => {
  const note = e.target.closest('.note')
  // Letting go after a long press or a drag is no click.
  if (note && !(e.detail && (press?.long || press?.moved))) openNote(Number(note.dataset.id), note)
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
menu.addEventListener('beforetoggle', (e) => { if (e.newState === 'open') paintStartup() }) // Task Manager can change it too
startup.addEventListener('click', () => setStartup(startup.getAttribute('aria-checked') !== 'true'))
driveBox.addEventListener('click', (e) => {
  const how = e.target.closest('[data-drive]')?.dataset.drive
  if (how === 'in') signIn()
  if (how === 'out') signOut()
})
addEventListener('keydown', (e) => {
  if (e.ctrlKey && e.key.toLowerCase() === 'n') { e.preventDefault(); newNote() }
  if (e.key !== 'Escape' || document.querySelector('dialog[open], :popover-open') || drawing) return
  if (picking) { picking = false; render() } else if (place === 'book') closeBook()
})
addEventListener('storage', () => { applyLook(); render() }) // the two halves of the design preview share one look
systemDark.addEventListener('change', () => { applyLook(); render() })
addEventListener('focus', () => sync())
setInterval(sync, CHECK_EVERY_MS) // also while the window is closed, if the app keeps running

applyLook()
sync()
startUpdater($('update'))
