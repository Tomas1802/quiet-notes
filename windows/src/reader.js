// Reads a note page by page. CSS columns split it into pages; two copies lie on top of each other, and the
// upper one is folded over to show the one below.
const TURN_MS = 620
const FLICK = 0.12 // how much of the page a finger must drag for it to turn
const clamp = (value, low, high) => Math.min(Math.max(value, low), high)

/** `onPage(page, count)` hears every page change; pages start at 0. */
export function createReader(parent, { onPage }) {
  parent.innerHTML = '<div class="leaf" aria-hidden="true"><div class="flow"></div></div><div class="leaf"><div class="flow"></div></div><div class="fold"></div>'
  const [under, over] = parent.querySelectorAll('.flow')
  let [page, count, html] = [0, 1, null]
  let moving = null // the running animation
  let drag = null

  const show = (flow, index) => { flow.style.translate = `calc(${-index} * (100% + var(--gap)))` }
  const fold = (turned) => parent.style.setProperty('--turned', turned)
  const rest = () => { show(over, page); show(under, Math.min(page + 1, count - 1)); fold(0) }

  function measure() {
    if (!parent.offsetWidth) return
    const gap = parseFloat(getComputedStyle(over).columnGap)
    count = Math.max(1, Math.round((over.scrollWidth + gap) / (over.clientWidth + gap)))
    page = clamp(page, 0, count - 1)
    if (!moving && !drag) rest()
    onPage(page, count)
  }

  /** Folds the upper page from `from` to `to`; 0 lies flat and 1 is turned over. */
  async function run(from, to, next) {
    if (!matchMedia('(prefers-reduced-motion: reduce)').matches) {
      moving = parent.animate([{ '--turned': from }, { '--turned': to }], { duration: TURN_MS * Math.max(Math.abs(to - from), 0.3), easing: 'cubic-bezier(.35, .1, .25, 1)', fill: 'forwards' })
      await moving.finished.catch(() => {})
      moving.cancel()
      moving = null
    }
    page = next
    rest()
    onPage(page, count)
  }

  /** Puts the page that will turn on top. Turning back unfolds the one before. */
  function lift(side) {
    const top = side > 0 ? page : page - 1
    if (moving || top < 0 || top + 1 >= count) return false
    show(over, top)
    show(under, top + 1)
    fold(side > 0 ? 0 : 1)
    return true
  }
  function turn(side) {
    if (lift(side)) run(side > 0 ? 0 : 1, side > 0 ? 1 : 0, page + side)
  }

  parent.addEventListener('pointerdown', (e) => {
    if (e.button !== 0 || moving) return
    drag = { x: e.clientX, side: 0, turned: 0 }
    parent.setPointerCapture(e.pointerId)
  })
  parent.addEventListener('pointermove', (e) => {
    if (!drag) return
    const moved = (e.clientX - drag.x) / parent.offsetWidth
    if (!drag.side && Math.abs(moved) > 0.02) {
      const side = moved < 0 ? 1 : -1
      if (!lift(side)) { drag = null; return }
      drag.side = side
    }
    if (!drag.side) return
    drag.moved = Math.max(0, -moved * drag.side)
    drag.turned = clamp(drag.side > 0 ? drag.moved : 1 - drag.moved, 0, 1)
    fold(drag.turned)
  })
  function drop(e) {
    if (!drag) return
    const { side, moved, turned } = drag
    drag = null
    if (!side) {
      if (e.type === 'pointerup') turn(e.clientX - parent.getBoundingClientRect().left < parent.offsetWidth / 3 ? -1 : 1)
      return
    }
    const done = e.type === 'pointerup' && moved > FLICK
    run(turned, done === side > 0 ? 1 : 0, done ? page + side : page)
  }
  parent.addEventListener('pointerup', drop)
  parent.addEventListener('pointercancel', drop)
  parent.addEventListener('mousedown', (e) => e.preventDefault()) // dragging turns the page, it doesn't select text
  parent.parentElement.addEventListener('keydown', (e) => {
    const side = { ArrowRight: 1, PageDown: 1, ' ': 1, ArrowLeft: -1, PageUp: -1 }[e.key]
    if (!side || !parent.offsetWidth || (e.key === ' ' && e.target.closest('button'))) return
    e.preventDefault()
    turn(side)
  })
  new ResizeObserver(measure).observe(parent)
  document.fonts.addEventListener('loadingdone', measure)

  return {
    turn,
    /** Shows `text` as HTML. The same note keeps its page. */
    show(text, { restart = false } = {}) {
      if (restart) page = 0
      if (text !== html) {
        under.innerHTML = over.innerHTML = html = text
        for (const image of over.querySelectorAll('img')) image.onload = measure
      }
      measure()
    },
  }
}
