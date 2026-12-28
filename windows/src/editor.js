import { defaultKeymap, history, historyKeymap } from '@codemirror/commands'
import { insertNewlineContinueMarkupCommand, markdown, markdownKeymap, markdownLanguage } from '@codemirror/lang-markdown'
import { HighlightStyle, syntaxHighlighting, syntaxTree } from '@codemirror/language'
import { EditorState, StateEffect, StateField, Transaction } from '@codemirror/state'
import { Decoration, EditorView, keymap, placeholder, ViewPlugin, WidgetType } from '@codemirror/view'
import { tags } from '@lezer/highlight'
import { difference } from './claude.js'
import { diagramChange, findDiagrams, picture } from './diagram.js'
import { copied, findInks, inkAt, inkChange, pieces } from './ink.js'

const HINT = '# Title\n**bold**, *italic*\n- list\n- [ ] to do'
const VISIT_MS = 3500
const LIST = /^([ \t]*)([-*+])(?: \[([ xX])\])? /

const LINE_MARK = /^(?:#{1,3} +|> ?)(?=\S)/
const INLINE_MARKS = new Set(['EmphasisMark', 'StrikethroughMark', 'CodeMark'])

function inside(state, at, ...names) {
  for (let node = syntaxTree(state).resolveInner(at, 1); node; node = node.parent) if (names.includes(node.name)) return true
  return false
}
const inCodeBlock = (state, at) => inside(state, at, 'FencedCode')

/** Colored words, shifted by `offset`. In code, braces are ordinary characters. */
const inksIn = (state, text = state.doc.toString(), offset = 0) => findInks(text)
  .map((ink) => ({ name: ink.name, from: ink.from + offset, start: ink.start + offset, end: ink.end + offset, to: ink.to + offset }))
  .filter((ink) => !inside(state, ink.from, 'FencedCode', 'InlineCode'))

/** Where the visible text of a heading or quote starts. In a code block, # and > are ordinary characters. */
function textStart(state, line) {
  const mark = line.text.match(LINE_MARK)
  return mark && !inCodeBlock(state, line.from) ? line.from + mark[0].length : line.from
}

class Mark extends WidgetType {
  constructor(checked) { super(); this.checked = checked } // undefined for a plain bullet
  eq(other) { return other.checked === this.checked }
  toDOM() {
    const el = document.createElement('span')
    if (this.checked === undefined) {
      el.className = 'bullet'
      el.textContent = '•'
    } else {
      el.className = this.checked ? 'box on' : 'box'
      el.setAttribute('role', 'checkbox')
      el.setAttribute('aria-checked', this.checked)
    }
    return el
  }
  ignoreEvent() { return false }
}

const hide = Decoration.replace({})

/** Heading, quote and color markers are always hidden; the ones around a word show only while the caret touches it. */
function marks(view) {
  const found = []
  const fixed = []
  const caret = view.hasFocus && view.state.selection.main
  for (const { from, to } of view.visibleRanges) {
    for (let at = from; at <= to;) {
      const line = view.state.doc.lineAt(at)
      const [prefix, indent, , check] = line.text.match(LIST) ?? []
      if (prefix) {
        const start = line.from + indent.length
        const end = line.from + prefix.length - 1
        const checked = check === undefined ? undefined : check !== ' '
        found.push(Decoration.replace({ widget: new Mark(checked) }).range(start, end))
        if (checked && end + 1 < line.to) found.push(Decoration.mark({ class: 'done' }).range(end + 1, line.to))
      }
      const start = textStart(view.state, line)
      if (start > line.from) fixed.push(hide.range(line.from, start))
      for (const ink of inksIn(view.state, line.text, line.from)) {
        fixed.push(hide.range(ink.from, ink.start), hide.range(ink.end, ink.to))
        found.push(Decoration.mark({ class: `ink ${ink.name}` }).range(ink.start, ink.end))
      }
      at = line.to + 1
    }
    syntaxTree(view.state).iterate({
      from,
      to,
      enter({ name, from: start, to: end, node: { parent } }) {
        if (!INLINE_MARKS.has(name) || parent.name === 'FencedCode') return
        if (!caret || caret.to < parent.from || caret.from > parent.to) found.push(hide.range(start, end))
      },
    })
  }
  return { decorations: Decoration.set([...found, ...fixed], true), fixed: Decoration.set(fixed, true) }
}

const live = ViewPlugin.fromClass(class {
  constructor(view) { Object.assign(this, marks(view)) }
  update(update) {
    const parsed = syntaxTree(update.startState) !== syntaxTree(update.state)
    if (parsed || update.docChanged || update.viewportChanged || update.selectionSet || update.focusChanged) {
      Object.assign(this, marks(update.view))
    }
  }
}, {
  provide: (plugin) => EditorView.atomicRanges.of((view) => view.plugin(plugin)?.fixed ?? Decoration.none),
  decorations: (plugin) => plugin.decorations,
  eventHandlers: {
    mousedown(event, view) {
      if (!event.target.classList.contains('box')) return false
      const at = view.posAtDOM(event.target) + 3
      const now = view.state.sliceDoc(at, at + 1)
      view.dispatch({ changes: { from: at, to: at + 1, insert: now === ' ' ? 'x' : ' ' } })
      event.preventDefault()
      return true
    },
  },
})

// ---- colored words ----

/** Mends colors that an edit cut through: what's left of the words keeps its color, piece by piece. */
const keepInks = EditorState.transactionFilter.of((tr) => {
  if (!tr.docChanged) return tr
  const { changes, newDoc } = tr
  const kept = (from, to) => changes.mapPos(to, -1) - changes.mapPos(from, 1) === to - from
  const mends = inksIn(tr.startState).flatMap(({ name, from, start, end, to }) => {
    const [opened, closed] = [kept(from, start), kept(end, to)]
    if (!opened && !closed) return []
    const at = changes.mapPos(start, opened ? -1 : 1)
    const words = newDoc.sliceString(at, Math.max(at, changes.mapPos(end, closed ? 1 : -1)))
    return pieces(words).flatMap(([a, b], i, all) => {
      const [first, last] = [at + a, at + b]
      const [open, close] = [i === 0 && opened, i === all.length - 1 && closed]
      if (first === last) return [open && { from: first - (start - from), to: first }, close && { from: last, to: last + 1 }]
      return [!open && { from: first, insert: `{${name}:` }, !close && { from: last, insert: '}' }]
    }).filter(Boolean)
  })
  return mends.length ? [tr, { changes: mends, sequential: true }] : tr
})

/** Typing at the edge of a colored word: letters join the word, anything else stays outside. */
const joinInks = EditorView.inputHandler.of((view, from, to, text) => {
  const ink = from === to && inksIn(view.state).find((i) => [i.from, i.start, i.end, i.to].includes(from))
  if (!ink) return false
  const joins = /^[\p{L}\p{N}\p{M}'’]/u.test(text)
  const at = from <= ink.start ? (joins ? ink.start : ink.from) : (joins ? ink.end : ink.to)
  if (at === from) return false
  view.dispatch({ changes: { from: at, insert: text }, selection: { anchor: at + text.length }, userEvent: 'input.type', scrollIntoView: true })
  return true
})

/** Before a key moves or deletes toward `side`, steps the caret over a hidden color marker, so no key press seems lost. */
const stepOverInk = (side) => ({ state, dispatch }, extend) => {
  const { main } = state.selection
  if (!main.empty && !extend) return false
  for (const ink of inksIn(state)) {
    for (const [near, far] of side < 0 ? [[ink.start, ink.from], [ink.to, ink.end]] : [[ink.from, ink.start], [ink.end, ink.to]]) {
      if (main.head !== near) continue
      dispatch(state.update({ selection: { anchor: extend ? main.anchor : far, head: far } }))
      return false
    }
  }
  return false
}
const inkKeys = [['ArrowLeft', -1], ['ArrowRight', 1], ['Backspace', -1], ['Delete', 1]].flatMap(([key, side]) => {
  const step = stepOverInk(side)
  const shift = key.startsWith('Arrow') ? (view) => step(view, true) : undefined
  return [{ key, run: step, shift }, { key: `Mod-${key}`, run: step, shift }]
})

// ---- diagrams ----

class Diagram extends WidgetType {
  constructor(source, look) { super(); Object.assign(this, { source, look }) }
  eq(other) { return other.source === this.source }
  toDOM(view) {
    const el = document.createElement('button')
    const image = document.createElement('img')
    el.className = 'diagram'
    el.title = 'Edit the diagram'
    image.alt = 'Diagram'
    const show = (url) => { image.src = url }
    image.onload = () => view.requestMeasure()
    const url = picture(this.source, this.look.dark(), show)
    if (url) show(url)
    el.append(image)
    el.onclick = () => this.look.openDiagram(view.posAtDOM(el))
    return el
  }
}

/** Shows each diagram's block as its picture. */
const diagramBlocks = (look) => {
  const build = (state) => Decoration.set(findDiagrams(state.doc.toString())
    .map(({ from, to, source }) => Decoration.replace({ widget: new Diagram(source, look), block: true }).range(from, to)))
  return StateField.define({
    create: build,
    update: (blocks, tr) => (tr.docChanged ? build(tr.state) : blocks),
    provide: (field) => [
      EditorView.decorations.from(field),
      EditorView.atomicRanges.of((view) => view.state.field(field)),
    ],
  })
}

/** Typing right beside a diagram starts a line of its own instead of breaking the block. */
const guardDiagrams = EditorState.transactionFilter.of((tr) => {
  if (!tr.docChanged) return tr
  const breaks = findDiagrams(tr.startState.doc.toString()).flatMap(({ from, to }) => {
    const [start, end] = [tr.changes.mapPos(from, 1), tr.changes.mapPos(to, -1)]
    if (end - start !== to - from) return [] // edited or deleted on purpose
    return [start > 0 && tr.newDoc.sliceString(start - 1, start) !== '\n' && start,
      end < tr.newDoc.length && tr.newDoc.sliceString(end, end + 1) !== '\n' && end].filter((at) => at !== false)
  })
  return breaks.length ? [tr, { changes: breaks.map((from) => ({ from, insert: '\n' })), sequential: true }] : tr
})

/** Keeps the caret out of a hidden heading or quote marker, where typing would break the heading. */
const skipHidden = EditorState.transactionFilter.of((tr) => {
  const { main } = tr.newSelection
  if (!main.empty || !(tr.selection || tr.docChanged)) return tr
  const line = tr.newDoc.lineAt(main.head)
  if (!LINE_MARK.test(line.text)) return tr // reading tr.state is costly, so only when it matters
  const start = textStart(tr.state, line)
  return main.head < start ? [tr, { selection: { anchor: start }, sequential: true }] : tr
})

/** Runs `change` only when the caret sits right before a heading's or quote's visible text. */
const beforeText = (change) => ({ state, dispatch }) => {
  const { main } = state.selection
  const line = state.doc.lineAt(main.head)
  if (!main.empty || main.head === line.from || main.head !== textStart(state, line)) return false
  const spec = change(line)
  if (spec) dispatch(state.update({ ...spec, scrollIntoView: true }))
  return Boolean(spec)
}
const stepOut = beforeText((line) => line.from > 0 && { selection: { anchor: line.from - 1 } })
/** Backspace below a diagram selects it, and a second one deletes it. */
function selectDiagram({ state, dispatch }) {
  const { main } = state.selection
  const above = main.empty && findDiagrams(state.doc.toString()).find(({ to }) => to === main.head || to + 1 === main.head)
  if (above) dispatch(state.update({ selection: { anchor: above.from, head: above.to } }))
  return Boolean(above)
}
const lineAbove = beforeText((line) => ({ changes: { from: line.from, insert: '\n' }, userEvent: 'input' }))

/** Enter on an empty quote line ends the quote, as it does for lists. */
function endQuote({ state, dispatch }) {
  const { main } = state.selection
  const line = state.doc.lineAt(main.head)
  if (!main.empty || !/^> ?$/.test(line.text)) return false
  dispatch(state.update({ changes: { from: line.from, to: line.to }, userEvent: 'delete' }))
  return true
}

// ---- what Claude writes ----

class Visitor extends WidgetType {
  eq() { return true }
  toDOM() {
    const el = document.createElement('span')
    el.className = 'visitor'
    el.setAttribute('aria-hidden', 'true')
    return el
  }
}
const visit = StateEffect.define()
/** Marks the words that Claude just changed, for a moment. */
const visits = StateField.define({
  create: () => Decoration.none,
  update(marks, tr) {
    const now = tr.effects.find((e) => e.is(visit))
    if (!now) return marks.map(tr.changes)
    if (!now.value) return Decoration.none
    const { from, to } = now.value
    const caret = Decoration.widget({ widget: new Visitor(), side: 1 }).range(to)
    return Decoration.set(from < to ? [Decoration.mark({ class: 'visited' }).range(from, to), caret] : [caret])
  },
  provide: (field) => EditorView.decorations.from(field),
})

const dim = 'color-mix(in srgb, currentColor 40%, transparent)'
const highlight = HighlightStyle.define([
  { tag: tags.heading1, fontWeight: '700', fontSize: '1.5em' },
  { tag: tags.heading2, fontWeight: '700', fontSize: '1.25em' },
  { tag: tags.heading3, fontWeight: '700' },
  { tag: tags.strong, fontWeight: '700' },
  { tag: tags.emphasis, fontStyle: 'italic' },
  { tag: tags.strikethrough, textDecoration: 'line-through' },
  { tag: tags.monospace, fontFamily: 'F5', fontSize: '.92em' },
  { tag: tags.quote, fontStyle: 'italic', color: 'color-mix(in srgb, currentColor 75%, transparent)' },
  { tag: tags.processingInstruction, color: dim },
])

/** The editor only knows \n; a note pasted with Windows line ends must not look different forever. */
const unixLines = (text) => text.replace(/\r\n?/g, '\n')

/**
 * A Markdown editor that styles as you type. `onChange` hears only the person's own edits,
 * `onCaret` when the caret moves, `openDiagram` which diagram was clicked, and `dark` tells how to draw them.
 */
export function createEditor(parent, { onChange, onCaret, openDiagram, dark }) {
  let loading = false
  let visitTimer
  const hint = document.createElement('span')
  hint.className = 'hint'
  hint.textContent = HINT
  const extensions = [
    history(),
    keymap.of([
      ...inkKeys,
      { key: 'ArrowLeft', run: stepOut },
      { key: 'Mod-ArrowLeft', run: stepOut },
      { key: 'Backspace', run: selectDiagram },
      { key: 'Enter', run: lineAbove },
      { key: 'Enter', run: endQuote },
      { key: 'Enter', run: insertNewlineContinueMarkupCommand({ nonTightLists: false }) },
      ...markdownKeymap, ...defaultKeymap, ...historyKeymap,
    ]),
    markdown({ base: markdownLanguage, addKeymap: false }), // it would outrank the keys above
    syntaxHighlighting(highlight),
    live,
    diagramBlocks({ dark, openDiagram: (at) => openDiagram(diagramAt(at)) }),
    visits,
    guardDiagrams,
    keepInks,
    joinInks,
    skipHidden,
    EditorView.clipboardOutputFilter.of((text, { doc, selection: { main } }) => (main.empty ? text : copied(doc.toString(), main.from, main.to))),
    placeholder(hint),
    EditorView.lineWrapping,
    EditorView.contentAttributes.of({ spellcheck: 'true', autocapitalize: 'sentences', 'aria-label': 'Note text' }),
    EditorView.updateListener.of((update) => {
      if (update.docChanged && !loading) onChange(update.state.doc.toString())
      if (update.selectionSet) onCaret()
    }),
  ]
  const view = new EditorView({ parent })
  const diagramAt = (at) => {
    const all = findDiagrams(view.state.doc.toString())
    const index = all.findIndex((d) => d.from <= at && at <= d.to)
    return index < 0 ? null : { index, source: all[index].source }
  }
  return {
    focus: () => view.focus(),
    /** The color of the words at the caret. */
    ink: () => inkAt(view.state.doc.toString(), view.state.selection.main.head),
    /** Colors the selected words, or the one at the caret. */
    setInk(ink) {
      const { from, to } = view.state.selection.main
      const change = inkChange(view.state.doc.toString(), from, to, ink)
      if (!change) return
      const { anchor, head, ...changes } = change
      view.dispatch({ changes, selection: from === to ? { anchor: head } : { anchor, head }, userEvent: 'input' })
      view.focus()
    },
    /** Turns the diagram `old` into `source` (see diagramChange) and returns what to pass as `old` the next time. */
    setDiagram(old, source) {
      const changes = diagramChange(view.state.doc.toString(), old, view.state.selection.main.head, source)
      if (!changes) return old
      // Below a new diagram, where the person goes on writing or adds the next one.
      const selection = changes.from === changes.to ? { anchor: changes.from + changes.insert.trimEnd().length + 1 } : undefined
      view.dispatch({ changes, selection })
      return source ? diagramAt(changes.from + 1) : null
    },
    /** A different note: fresh undo history. */
    open(note) {
      clearTimeout(visitTimer)
      const text = unixLines(note)
      view.setState(EditorState.create({ doc: text, extensions, selection: { anchor: text.length } }))
      view.scrollDOM.scrollTop = 0
    },
    /** A newer version of the same note arrived. `undoable` lets Ctrl+Z take it back, `byClaude` also shows what changed. */
    refresh(note, { byClaude = false, undoable = byClaude } = {}) {
      const [old, text] = [view.state.doc.toString(), unixLines(note)]
      if (text === old) return
      const changes = difference(old, text)
      const visited = { from: changes.from, to: changes.from + changes.insert.length }
      loading = true
      view.dispatch({
        changes,
        filter: false, // it's right as it is
        annotations: Transaction.addToHistory.of(undoable),
        effects: byClaude ? [visit.of(visited), EditorView.scrollIntoView(visited.to, { y: 'nearest', yMargin: 60 })] : [],
      })
      loading = false
      if (!byClaude) return
      clearTimeout(visitTimer)
      visitTimer = setTimeout(() => view.dispatch({ effects: visit.of(null) }), VISIT_MS)
    },
  }
}
