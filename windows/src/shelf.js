// The shelf: every book of notes, and what stands next to them. Which books there are is in books.js.
import './shelf.css'
import { cool, isLong, lettersOf, marks, NAME_LENGTH, shelve, thickness, warm } from './books.js'
import { art, icon } from './icons.js'
import { defaultFont } from './look.js'
import { escape } from './markdown.js'

const WIDEST = 780
/** What the lamp or the cat needs at the end of the first shelf. */
const CORNERS = { lamp: 118, moon: 162, plain: 0 }
const NEW_WIDTH = 48
/** How wide a letter is, compared to its height. Shantell Sans is a wide one. */
const letterWidth = ({ font }) => (font === defaultFont ? 0.66 : 0.57)
const LEAST_SHELVES = 2

const counted = (count) => (count === 1 ? '1 note' : `${count} notes`)
const markSvg = (name) => `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="${marks[name]}"/></svg>`

/** The colors of a book in this scene, as CSS. */
export function coverStyle({ cover }, scene) {
  const [color, ink] = { warm, cool }[scene.covers][cover]
  return `--cover:${color};--print:${ink}`
}


const spine = (book, scene) => `<button class="spine" data-book="${escape(book.name)}" aria-label="${escape(book.name)}, ${counted(book.count)}" title="${counted(book.count)}"
  style="${coverStyle(book, scene)};width:${thickness(book)}px;--tall:${(book.height / 290).toFixed(3)};--length:${(lettersOf(book.name) * letterWidth(scene)).toFixed(2)};--wrap:${isLong(book.name) ? 'wrap' : 'nowrap'}">${markSvg(book.mark)}<span>${escape(book.name)}</span></button>`

const figures = {
  plain: () => '',
  lamp: (lit) => `<button class="lamp" aria-pressed="${lit}" aria-label="Lamp" title="${lit ? 'Turn the lamp off' : 'Turn the lamp on'}">${art(lit ? 'lamp_on' : 'lamp_off')}</button>`,
  moon: () => `<div class="cat" role="img" aria-label="A cat asleep on the shelf">${art('cat_body')}${art('cat')}</div>`,
}
const windowLight = `<svg class="moonlight" viewBox="0 0 390 844" aria-hidden="true"><g transform="translate(214 0) skewX(-17)">${
  [0, 116].flatMap((x) => [[0, 150], [162, 190], [364, 190]].map(([y, h]) => `<rect x="${x}" y="${y}" width="104" height="${h}"/>`)).join('')}</g></svg>`
const light = { plain: '', lamp: '<i class="glow"></i><i class="dusk"></i>', moon: windowLight }

/** The shelves as HTML, for a window of this width. */
export function shelfHtml(books, scene, { lit, width, gutter }) {
  const room = Math.min(WIDEST, width - 2 * gutter)
  const all = [...books.map((book) => spine(book, scene)), `<button class="spine new" data-book="">${icon('plus')}<span>New book</span></button>`]
  const rows = shelve([...books.map(thickness), NEW_WIDTH], room, CORNERS[scene.kind]).map((row) => row.map((i) => all[i]).join(''))
  const shown = [...rows, ...Array(Math.max(0, LEAST_SHELVES - rows.length)).fill('')]
  return light[scene.kind] + shown.map((row, i) => `<div class="row">${row}${i ? '' : figures[scene.kind](lit)}</div>`).join('')
}

/** What is written above the shelf or the notes of a book. */
export function titleHtml(book, scene, { lit, picking, empty }) {
  if (book) return `<h1>${escape(book.name)}</h1><button id="rename" aria-label="Rename this book" title="Rename this book">${icon('pen')}</button><p>${counted(book.count)}</p>`
  if (picking) return '<h1>Which book is it for?</h1>'
  const hour = new Date().getHours()
  const dark = scene.kind === 'moon' || (scene.kind === 'lamp' && !lit) || hour < 5 || hour >= 22
  const greeting = dark ? 'Good night' : hour < 12 ? 'Good morning' : hour < 18 ? 'Good afternoon' : 'Good evening'
  return `<h1>${greeting}</h1>${empty ? '<p>Your first note starts your first book.</p>' : ''}`
}

/** The books to choose from in a note's options. */
export const choicesHtml = (books, scene) => `<div class="books" role="radiogroup" aria-label="Book">${books.map((book) =>
  `<button role="radio" data-book="${escape(book.name)}" style="${coverStyle(book, scene)}">${markSvg(book.mark)}${escape(book.name)}</button>`).join('')}<button data-book="">${icon('plus')}New book</button></div>`

/**
 * Asks for the name of a book. `look(name)` is the book that the name would give, `action(name)` what happens then, and
 * `done(name)` gets the answer. The dialog is the cover of that book.
 */
export function askName(dialog, { action, name = '', look, scene, done }) {
  dialog.innerHTML = `<form method="dialog"><span class="mark"></span><label>Name of the book<input maxlength="${NAME_LENGTH}" autocomplete="off" placeholder="Journal, recipes, work" required></label>
    <div><button type="button">Not now</button><button></button></div></form>`
  const [form, input, later] = ['form', 'input', '[type=button]'].map((part) => dialog.querySelector(part))
  const paint = () => {
    const book = look(input.value)
    input.setCustomValidity(book ? '' : 'Give the book a name.')
    dialog.style = coverStyle(book ?? { cover: 0 }, scene)
    form.querySelector('button:last-child').textContent = action(book?.name)
    dialog.querySelector('.mark').innerHTML = markSvg(book?.mark ?? 'feather')
  }
  input.value = name
  input.addEventListener('input', paint)
  later.addEventListener('click', () => dialog.close())
  form.addEventListener('submit', () => done(look(input.value).name))
  paint()
  dialog.showModal()
  input.select()
}
