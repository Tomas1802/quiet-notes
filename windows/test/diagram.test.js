import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'
import { diagramChange, findDiagrams, pack, unpack, withoutDiagrams } from '../src/diagram.js'
import { firstLine, preview } from '../src/markdown.js'

const sample = readFileSync(new URL('../src/sample-diagram.json', import.meta.url), 'utf8').trim()
const block = `\`\`\`excalidraw\n${sample}\n\`\`\``
const other = '[{"id":"0","type":"ellipse"}]'
const otherBlock = `\`\`\`excalidraw\n${other}\n\`\`\``
const apply = (text, old, caret, source) => {
  const c = diagramChange(text, old, caret, source)
  return c ? text.slice(0, c.from) + c.insert + text.slice(c.to) : text
}

test('packing again changes nothing, so opening a diagram never counts as an edit', () => {
  assert.equal(pack(unpack(sample)), sample)
})

test('packing keeps links between elements and drops what can be rebuilt', () => {
  const full = [
    { id: 'box-long-id', type: 'rectangle', x: 1.26, y: 2, width: 10, height: 10, version: 9, isDeleted: false, strokeWidth: 2, opacity: 50, groupIds: ['g-long'], boundElements: [{ id: 'arrow-long-id', type: 'arrow' }] },
    { id: 'arrow-long-id', type: 'arrow', x: 0, y: 0, points: [[0, 0], [10.04, 5]], endArrowhead: 'arrow', startBinding: { elementId: 'box-long-id', focus: 0.123456, gap: 1 }, endBinding: null },
    { id: 'text', type: 'text', text: '0', originalText: '0', x: 0, y: 0, fontSize: 20 },
    { id: 'gone', type: 'ellipse', isDeleted: true }, { id: 'photo', type: 'image', isDeleted: false },
  ]
  const [box, arrow, text, ...rest] = unpack(pack(full))
  assert.equal(rest.length, 0)
  assert.equal(arrow.startBinding.elementId, box.id)
  assert.equal(box.boundElements[0].id, arrow.id)
  assert.equal(arrow.startBinding.focus, 0.1235)
  assert.deepEqual([box.x, box.opacity, box.strokeWidth, box.groupIds.length, arrow.endArrowhead, arrow.points[1][0]], [1.3, 50, 2, 1, 'arrow', 10])
  assert.deepEqual([text.text, text.originalText, 'version' in box], ['0', '0', false])
  assert.equal(pack([full[3]]), '')
})

test('odd characters and links between elements survive', () => {
  const source = pack([
    { id: 'long-a', type: 'text', text: 'a\u2028b\u2029c\u00a0"\\', x: 0, y: 0, link: 'http://x/?element=long-b' },
    { id: 'long-b', type: 'rectangle', x: 0, y: 0, link: 'https://example.com/?a=1' },
  ])
  assert.equal(findDiagrams(`\`\`\`excalidraw\n${source}\n\`\`\``).length, 1)
  const [text, box] = unpack(source)
  assert.equal(text.text, 'a\u2028b\u2029c\u00a0"\\')
  assert.equal(text.link, `http://x/?element=${box.id}`)
  assert.equal(box.link, 'https://example.com/?a=1')
  assert.equal(pack(unpack(source)), source)
})

test('damaged diagrams stay visible as text', () => {
  for (const bad of ['[]', '[1]', '[{"id":"a"}]', '[{"id":]', '[null]']) {
    const text = `a\n\`\`\`excalidraw\n${bad}\n\`\`\``
    assert.equal(findDiagrams(text).length, 0, bad)
    assert.equal(withoutDiagrams(text), text)
  }
})

test('adding, replacing and removing leaves the rest of the note alone', () => {
  assert.equal(apply('', null, 0, sample), `${block}\n`)
  assert.equal(apply('ab', null, 1, sample), `a\n${block}\nb`)
  assert.equal(apply('a\n\nb', null, 2, sample), `a\n${block}\nb`)
  const two = `a\n${block}\nb\n${block}\nc`
  assert.equal(apply(two, { index: 1, source: sample }, 0, other), `a\n${block}\nb\n${otherBlock}\nc`)
  assert.equal(apply(two, { index: 0, source: sample }, 0, ''), `a\nb\n${block}\nc`)
  assert.equal(apply('a', null, 1, ''), 'a')
})

test('a diagram never overwrites or splits another one', () => {
  const moved = `${otherBlock}\n${block}\n` // another device put one above the diagram that was number 0
  const newer = '[{"id":"0","type":"diamond"}]'
  assert.equal(apply(moved, { index: 0, source: sample }, 0, newer), `${otherBlock}\n\`\`\`excalidraw\n${newer}\n\`\`\`\n`)
  assert.equal(apply(`${otherBlock}\n`, { index: 0, source: sample }, 20, newer), `${otherBlock}\n\`\`\`excalidraw\n${newer}\n\`\`\`\n`)
  assert.equal(apply(`${otherBlock}\n`, null, 0, sample), `${block}\n${otherBlock}\n`)
  assert.equal(apply(otherBlock, { index: 0, source: sample }, 0, ''), otherBlock)
})

test('cards show the words, never the data', () => {
  assert.equal(preview(`# T\n${block}\nend`), '<span class="h1">T</span><span>end</span>')
  assert.equal(firstLine(`${block}\n`), '<span>Diagram</span>')
})

test('web pages in a diagram are dropped, whoever put them there', () => {
  const page = { id: '1', type: 'iframe', customData: { generationData: { status: 'done', html: '<script>1</script>' } } }
  assert.deepEqual(unpack(JSON.stringify([page, { id: '0', type: 'ellipse' }])).map((e) => e.type), ['ellipse'])
  assert.equal(unpack(JSON.stringify([page])), null)
  assert.equal(pack([page, { id: '2', type: 'embeddable' }]), '')
})
