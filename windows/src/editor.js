import { defaultKeymap, history, historyKeymap } from '@codemirror/commands'
import { insertNewlineContinueMarkupCommand, markdown, markdownKeymap, markdownLanguage } from '@codemirror/lang-markdown'
import { HighlightStyle, syntaxHighlighting, syntaxTree } from '@codemirror/language'
import { EditorState, StateField, Transaction } from '@codemirror/state'
import { Decoration, EditorView, keymap, placeholder, ViewPlugin, WidgetType } from '@codemirror/view'
import { tags } from '@lezer/highlight'
import { diagramChange, findDiagrams, outsideDiagrams, picture } from './diagram.js'

const HINT = '# Title\n**bold**, *italic*\n- list\n- [ ] to do'
const LIST = /^([ \t]*)([-*+])(?: \[([ xX])\])? /

const LINE_MARK = /^(?:#{1,3} +|> ?)(?=\S)/
const INLINE_MARKS = new Set(['EmphasisMark', 'StrikethroughMark', 'CodeMark'])

function inCodeBlock(state, at) {
  for (let node = syntaxTree(state).resolveInner(at, 1); node; node = node.parent) if (node.name === 'FencedCode') return true
  return false
}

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

/** Heading and quote markers are always hidden; the ones around a word show only while the caret touches it. */
function marks(view) {
  const found = []
  const lineMarks = []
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
      if (start > line.from) lineMarks.push(hide.range(line.from, start))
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
  return { decorations: Decoration.set([...found, ...lineMarks], true), lineMarks: Decoration.set(lineMarks, true) }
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
  provide: (plugin) => EditorView.atomicRanges.of((view) => view.plugin(plugin)?.lineMarks ?? Decoration.none),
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
 * `openDiagram` which diagram was clicked, and `dark` tells how to draw them.
 */
export function createEditor(parent, { onChange, openDiagram, dark }) {
  let loading = false
  const hint = document.createElement('span')
  hint.className = 'hint'
  hint.textContent = HINT
  const extensions = [
    history(),
    keymap.of([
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
    guardDiagrams,
    skipHidden,
    placeholder(hint),
    EditorView.lineWrapping,
    EditorView.contentAttributes.of({ spellcheck: 'true', autocapitalize: 'sentences', 'aria-label': 'Note text' }),
    EditorView.updateListener.of((update) => {
      if (update.docChanged && !loading) onChange(update.state.doc.toString())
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
      const text = unixLines(note)
      view.setState(EditorState.create({ doc: text, extensions, selection: { anchor: text.length } }))
      view.scrollDOM.scrollTop = 0
    },
    /** A newer version of the same note arrived from another device. */
    refresh(note) {
      const text = unixLines(note)
      if (text === view.state.doc.toString()) return
      const anchor = outsideDiagrams(text, Math.min(view.state.selection.main.head, text.length))
      loading = true
      view.dispatch({ changes: { from: 0, to: view.state.doc.length, insert: text }, selection: { anchor }, annotations: Transaction.addToHistory.of(false) })
      loading = false
    },
  }
}
