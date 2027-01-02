import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'
import { compact, createBridge, fileName, fromFile, mergeTexts, onlyTicked, toFile } from '../src/claude.js'
import { pack } from '../src/diagram.js'
import { between, checkSketch, lanes, toSketch } from '../src/sketch.js'

const sample = readFileSync(new URL('../src/sample-diagram.json', import.meta.url), 'utf8').trim()
const block = `\`\`\`excalidraw\n${sample}\n\`\`\``
const blank = { book: 'Notes', font: 13, color: 0, pinned: false, archived: false, justified: false, paged: false }
const never = () => assert.fail('nothing to convert')

test('a note survives the way to Claude and back', async () => {
  const note = { ...blank, id: 5, modified: 5, text: `# Plan\n${block}\nend {red:here}`, color: 3, font: 1, pinned: true, paged: true, book: 'Diseño: casa' }
  const file = toFile(note)
  assert.match(file, /^---\nid: 5\nbook: Diseño: casa\ncolor: Butter\nfont: Lora\npinned: true\narchived: false\njustified: false\npages: true\n---\n# Plan\n/)
  const { id, look, text, problems } = fromFile(file.replaceAll('\n', '\r\n'))
  assert.deepEqual([id, look, problems], [5, { book: 'Diseño: casa', color: 3, font: 1, pinned: true, archived: false, justified: false, paged: true }, []])
  assert.equal(await compact(text, note.text, never), note.text)
  assert.deepEqual(fromFile('---\ncolor: beige\n---\nhi').problems, ['"color: beige" isn\'t possible'])
  assert.deepEqual([fromFile('just text').text, fromFile('just text').look], ['just text', {}])
})

test('the simple form keeps words in their shape and arrows on their ends', () => {
  const rows = toSketch(JSON.parse(sample))
  assert.deepEqual(rows.map((r) => r.type), ['rectangle', 'rectangle', 'ellipse', 'rectangle', 'arrow', 'arrow', 'arrow'])
  assert.deepEqual(rows[4], { type: 'arrow', id: '1', label: rows[4].label, start: '2', end: '8', endArrowhead: 'arrow', ...(rows[4].roundness && { roundness: rows[4].roundness }) })
  assert.ok(rows.every((r) => !('seed' in r) && !('boundElements' in r)))
  assert.doesNotThrow(() => checkSketch(rows))
})

test('mistakes are named so Claude can fix them', () => {
  const box = { type: 'rectangle', id: 'a', x: 0, y: 0 }
  const wrong = (rows, message) => assert.throws(() => checkSketch(rows), { message })
  wrong([{ type: 'circle', id: 'c' }], 'shape 1 ("c"): unknown type "circle"')
  wrong([box, box], 'shape 2 ("a"): another shape has the same id')
  wrong([box, { type: 'arrow', id: 'x', start: 'a', end: 'b' }], 'arrow "x": there is no shape with the id "b"')
  wrong([{ type: 'ellipse' }], 'shape 1: needs numbers for x and y')
  wrong([box, { type: 'arrow', x: 0, y: 0, start: 'a' }], 'shape 2: needs a start and an end, or points like [[0,0],[100,50]]')
  assert.equal(checkSketch([box])[0].width, 180)
  assert.equal(checkSketch([box, { ...box, id: 7 }, { type: 'arrow', start: { id: 'a' }, end: 7 }])[2].end, '7')
})

test('arrows run from edge to edge, side by side if there are two', () => {
  const box = (type, x, y) => ({ type, x, y, width: 100, height: 50 })
  assert.deepEqual(between(box('rectangle', 0, 0), box('ellipse', 300, 0)), { x: 106, y: 25, points: [[0, 0], [188, 0]] })
  assert.deepEqual(between(box('diamond', 0, 0), box('rectangle', 0, 200)), { x: 50, y: 56, points: [[0, 0], [0, 138]] })
  const both = lanes([{ id: 'there', start: 'a', end: 'b' }, { id: 'back', start: 'b', end: 'a' }, { id: 'one', start: 'a', end: 'c' }])
  assert.deepEqual([...both], [['there', -13], ['back', -13], ['one', 0]]) // the same side of opposite directions is two lanes
})

test('edits by both are joined, unless they touch', () => {
  assert.equal(mergeTexts('one two three', 'ONE two three', 'one two three four'), 'ONE two three four')
  assert.equal(mergeTexts('one two three', 'one two THREE', 'zero one two three'), 'zero one two THREE')
  assert.equal(mergeTexts('one two', 'one 2', 'one deux'), null)
  assert.equal(mergeTexts('same', 'same', 'mine'), 'mine')
})

test('a ticked box is told apart from other changes', () => {
  const list = '# Today\n- [ ] milk\n  * [x] eggs\nsee [ ] here'
  assert.equal(onlyTicked(list, list.replace('[ ] milk', '[x] milk').replace('[x] eggs', '[ ] eggs')), true)
  assert.equal(onlyTicked(list, list.replace('milk', 'oat milk')), false)
  assert.equal(onlyTicked(list, list.replace('see [ ]', 'see [x]')), false)
  assert.equal(onlyTicked(list, list), false)
})

test('file names are readable and never clash', () => {
  assert.equal(fileName('# Niño & {red:Co}\ntext', []), 'niño-co.md')
  assert.equal(fileName('Trip', ['trip.md', 'Trip-2.md']), 'trip-3.md')
  assert.equal(fileName(`${block}`, []), 'note.md')
  assert.equal(fileName('con', []), 'note-con.md')
})

test('the example in the skill is a diagram the app accepts', () => {
  const skill = readFileSync(new URL('../src/claude-skill.md', import.meta.url), 'utf8').replaceAll('\r', '')
  const [, example] = skill.match(/```excalidraw\n([\s\S]*?)\n```/)
  assert.equal(checkSketch(JSON.parse(example)).length, 5)
})

/** Notes and files in memory, with a clock that never stands still. */
function setup(start = []) {
  let clock = Date.now()
  const tick = () => { clock += 10; return clock }
  let notes = start.map((n) => ({ ...blank, modified: n.id, ...n }))
  const files = new Map()
  let saved = null
  const state = { busy: false, during: null, hidden: null } // hidden: a file whose change can't be read yet
  const convert = async (rows) => { checkSketch(rows); return pack(rows) }
  const make = () => createBridge({
    notes: () => notes,
    books: () => [...new Set(notes.map((n) => n.book))],
    opened: () => 1,
    convert,
    memory: { load: () => saved, save: (table) => { saved = table } },
    refresh: async () => {},
    busy: () => state.busy,
    apply: async (id, change) => {
      const version = edit(id, change)
      state.during?.()
      return version
    },
    api: {
      read: async (seen) => ({
        files: Object.fromEntries([...files].filter(([n]) => n[0] !== '_').map(([n, f]) => [n, f.at])),
        changed: [...files].filter(([n, f]) => n[0] !== '_' && seen[n] !== f.at && n !== state.hidden).map(([name, f]) => ({ name, ...f })),
      }),
      write: async (name, text, expected) => {
        if (name[0] !== '_' && (files.get(name)?.at ?? null) !== expected) return null
        files.set(name, { at: tick(), text })
        return files.get(name).at
      },
      remove: async (name) => { files.delete(name) },
    },
  })
  const edit = (id, change) => {
    const old = notes.find((n) => n.id === id) ?? { ...blank, id, text: '' }
    const note = { ...old, ...change, modified: tick() }
    notes = [...notes.filter((n) => n.id !== id), note]
    return note.modified
  }
  return {
    state, make, edit, files,
    note: (id) => notes.find((n) => n.id === id),
    all: () => notes,
    claude: (name, change) => files.set(name, { at: tick(), text: change(files.get(name)?.text ?? '') }),
    status: () => files.get('_app.md').text,
  }
}

test('changes go both ways', async () => {
  const s = setup([{ id: 1, text: '# Trip\nbuy milk' }, { id: 2, text: 'secret', archived: true }])
  const bridge = s.make()
  await bridge.round()
  assert.deepEqual([...s.files.keys()], ['trip.md', '_app.md'])
  assert.match(s.status(), /on screen: trip\.md\nBooks:\n- Notes\nProblems: none/)

  s.claude('trip.md', (t) => `${t.replace('milk', 'bread').replace('color: Paper', 'color: Moss')}\n`)
  await bridge.round()
  assert.deepEqual([s.note(1).text, s.note(1).color], ['# Trip\nbuy bread', 2])
  const written = s.files.get('trip.md').text
  await bridge.round()
  assert.equal(s.files.get('trip.md').text, written, 'the file stays as Claude wrote it')

  s.claude('list.md', () => '# List\n- [ ] one')
  await bridge.round()
  const list = s.all().find((n) => n.text === '# List\n- [ ] one')
  assert.equal(list.font, 13)
  s.claude('list.md', (t) => `${t}\n- [ ] two`)
  await bridge.round()
  assert.equal(s.note(list.id).text, '# List\n- [ ] one\n- [ ] two')

  s.edit(1, { archived: true })
  await bridge.round()
  assert.equal(s.files.has('trip.md'), false)
})

test('Claude can never delete a note', async () => {
  const s = setup([{ id: 1, text: 'keep me' }])
  const bridge = s.make()
  await bridge.round()
  s.files.clear()
  await bridge.round()
  assert.match(s.files.get('keep-me.md').text, /keep me$/)
  s.claude('keep-me.md', () => '')
  await bridge.round()
  assert.equal(s.note(1).text, 'keep me')
  assert.match(s.files.get('keep-me.md').text, /keep me$/)
  assert.match(s.status(), /keep-me\.md: is empty/)
})

test('a deleted note stays deleted', async () => {
  const s = setup([{ id: 1, text: 'gone' }])
  const bridge = s.make()
  await bridge.round()
  s.edit(1, { text: '' })
  s.claude('gone.md', (t) => `${t} more`)
  await bridge.round()
  await bridge.round()
  assert.deepEqual([s.note(1).text, s.files.has('gone.md'), s.all().length], ['', false, 1])
})

test('a broken diagram changes nothing until it is fixed', async () => {
  const s = setup([{ id: 1, text: `a\n${block}` }])
  const bridge = s.make()
  await bridge.round()
  s.claude('a.md', (t) => t.replace('"type":"ellipse"', '"type":"cloud"'))
  await bridge.round()
  assert.equal(s.note(1).text, `a\n${block}`)
  assert.match(s.status(), /a\.md: diagram 1: shape 3 \("8"\): unknown type "cloud"/)
  assert.match(s.files.get('a.md').text, /cloud/, 'Claude\'s file is left for it to fix')
  s.claude('a.md', (t) => t.replace('"type":"cloud"', '"type":"diamond"'))
  await bridge.round()
  assert.match(s.note(1).text, /"type":"diamond"/)
  assert.match(s.status(), /Problems: none/)
})

test('typing at the same time loses nothing', async () => {
  const s = setup([{ id: 1, text: 'first line\nlast line' }])
  const bridge = s.make()
  await bridge.round()
  s.edit(1, { text: 'first line, typed\nlast line' })
  s.claude('first-line.md', (t) => t.replace('last line', 'last line by Claude'))
  await bridge.round()
  assert.equal(s.note(1).text, 'first line, typed\nlast line by Claude')
  assert.match(s.files.get('first-line.md').text, /typed\nlast line by Claude$/)
  s.edit(1, { text: 'first line, mine\nlast line by Claude' })
  s.claude('first-line.md', (t) => t.replace('typed', 'his'))
  await bridge.round()
  assert.equal(s.note(1).text, 'first line, mine\nlast line by Claude')
  assert.match(s.status(), /was not used/)
})

test('after a restart, a note that changed in both places stays as the person left it', async () => {
  const s = setup([{ id: 1, text: 'one' }, { id: 2, text: 'two' }])
  await s.make().round()
  s.claude('one.md', (t) => t.replace('one', 'one, by Claude'))
  s.claude('two.md', (t) => t.replace('two', 'two, by Claude'))
  s.edit(2, { text: 'two, later on the phone' })
  await s.make().round()
  assert.deepEqual([s.note(1).text, s.note(2).text, s.all().length], ['one, by Claude', 'two, later on the phone', 2])
  assert.match(s.files.get('two.md').text, /later on the phone$/)
})

test('a second edit by Claude keeps what was typed before the first', async () => {
  const s = setup([{ id: 1, text: 'one\ntwo\nthree' }])
  const bridge = s.make()
  await bridge.round()
  s.edit(1, { text: 'one, typed\ntwo\nthree' })
  s.claude('one.md', (t) => t.replace('three', 'three, a'))
  s.state.during = () => { s.state.during = null; s.claude('one.md', (t) => t.replace('three, a', 'three, b')) } // while the first is shown
  await bridge.round()
  await bridge.round()
  assert.equal(s.note(1).text, 'one, typed\ntwo\nthree, b')
  await bridge.round()
  assert.match(s.files.get('one.md').text, /one, typed\ntwo\nthree, b$/)
})

test('a change that could not be read yet is not overwritten', async () => {
  const s = setup([{ id: 1, text: 'one\ntwo' }])
  const bridge = s.make()
  await bridge.round()
  s.claude('one.md', (t) => t.replace('two', 'two, by Claude'))
  s.edit(1, { pinned: true })
  s.state.hidden = 'one.md'
  s.note(1).modified -= 5000 // the person stopped typing long ago
  await bridge.round()
  assert.match(s.files.get('one.md').text, /two, by Claude$/)
  s.state.hidden = null
  await bridge.round()
  assert.deepEqual([s.note(1).text, s.note(1).pinned], ['one\ntwo, by Claude', true])
})

test('typing while a change is shown still reaches the file', async () => {
  const s = setup([{ id: 1, text: 'one\ntwo' }])
  const bridge = s.make()
  await bridge.round()
  s.claude('one.md', (t) => t.replace('two', 'two!'))
  s.state.during = () => { s.state.during = null; s.edit(1, { text: 'one, typed\ntwo!' }); s.note(1).modified -= 5000 }
  await bridge.round()
  await bridge.round()
  assert.match(s.files.get('one.md').text, /one, typed\ntwo!$/)
})

test('Claude can move a note to another book', async () => {
  const s = setup([{ id: 1, text: 'one' }])
  const bridge = s.make()
  await bridge.round()
  s.claude('one.md', (t) => t.replace('book: Notes', 'book: Ideas'))
  await bridge.round()
  assert.equal(s.note(1).book, 'Ideas')
  s.claude('one.md', (t) => t.replace('book: Ideas', 'book:'))
  await bridge.round()
  assert.equal(s.note(1).book, 'Ideas')
  assert.match(s.status(), /Books:\n- Ideas\nProblems:\n- one\.md: "book: " isn't possible/)
})

test('a book from another device reaches the file, though the note was not edited', async () => {
  const s = setup([{ id: 1, text: 'one' }])
  await s.make().round()
  Object.assign(s.note(1), { book: 'Work', filed: 7 })
  await s.make().round() // the app started again
  assert.match(s.files.get('one.md').text, /book: Work/)
})

test('a look the person chose is not undone by an older file', async () => {
  const s = setup([{ id: 1, text: 'one' }])
  const bridge = s.make()
  await bridge.round()
  s.edit(1, { color: 4 })
  s.claude('one.md', (t) => t.replace('pinned: false', 'pinned: true'))
  await bridge.round()
  assert.deepEqual([s.note(1).color, s.note(1).pinned], [4, true])
  assert.match(s.files.get('one.md').text, /color: Apricot\n.*\npinned: true/)
})

test('Claude waits while the person draws', async () => {
  const s = setup([{ id: 1, text: 'one' }])
  const bridge = s.make()
  await bridge.round()
  s.state.busy = true
  s.claude('one.md', (t) => `${t} more`)
  await bridge.round()
  assert.equal(s.note(1).text, 'one')
  assert.match(s.files.get('one.md').text, /one more$/)
  s.state.busy = false
  await bridge.round()
  assert.equal(s.note(1).text, 'one more')
})

test('an archived note cannot be changed from memory, and forgotten files make no copies', async () => {
  const s = setup([{ id: 1, text: 'put away' }, { id: 2, text: 'here' }])
  const bridge = s.make()
  await bridge.round()
  const old = s.files.get('put-away.md').text
  s.edit(1, { archived: true })
  await bridge.round()
  s.claude('put-away.md', () => old.replace('put away', 'taken out'))
  await bridge.round()
  assert.deepEqual([s.note(1).text, s.note(1).archived], ['put away', true])
  bridge.forget()
  await bridge.round()
  assert.equal(s.all().filter((n) => n.text === 'here').length, 1)
})
