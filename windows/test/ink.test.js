import assert from 'node:assert/strict'
import { test } from 'node:test'
import { copied, inkAt, inkChange, pieces } from '../src/ink.js'
import { colors, inks, themes } from '../src/look.js'
import { pageHtml, preview } from '../src/markdown.js'

/** `[` and `]` in `text` mark the selection, a lone `|` the caret; the result marks it the same way. */
function paint(text, ink) {
  const caret = text.includes('|')
  const from = text.search(/[[|]/)
  const to = caret ? from : text.indexOf(']') - 1
  const plain = text.replace(/[[\]|]/g, '')
  const change = inkChange(plain, from, to, ink)
  if (!change) return null
  const result = plain.slice(0, change.from) + change.insert + plain.slice(change.to)
  return `${result.slice(0, change.anchor)}[${result.slice(change.anchor, change.head)}]${result.slice(change.head)}`
}

test('colors the selected words, or the word at the caret', () => {
  assert.equal(paint('buy [red apples ]now', 'red'), 'buy {red:[red apples]} now')
  assert.equal(paint('buy ap|ples now', 'blue'), 'buy {blue:[apples]} now')
  assert.equal(paint('apples|', 'blue'), '{blue:[apples]}')
  assert.equal(paint('niñ|o', 'blue'), '{blue:[niño]}')
  assert.equal(paint('a  |  b', 'blue'), null)
  assert.equal(paint('|', 'blue'), null)
})

test('recolors, splits and clears what is already colored', () => {
  assert.equal(paint('{red:ap|ples}', 'blue'), '{blue:[apples]}')
  assert.equal(paint('{red:one [two] three}', 'blue'), '{red:one }{blue:[two]}{red: three}')
  assert.equal(paint('{red:one [two]}'), '{red:one }[two]')
  assert.equal(paint('[{red:one} two]', 'red'), '{red:[one two]}')
  assert.equal(paint('[{red:one} two {blue:three}]'), '[one two three]')
})

test('several lines keep their list, heading and code marks', () => {
  assert.equal(paint('[# Title\n- [ ] to do\n\n> quote]'.replace('- [ ]', '-'), 'red'), '# {red:[Title}\n- {red:to do}\n\n> {red:quote]}')
  assert.equal(inkChange('- [ ] milk', 0, 10, 'red').insert, '- [ ] {red:milk}')
  assert.equal(paint('[a\n```\nb\n```\nc]', 'red'), '{red:[a}\n```\nb\n```\n{red:c]}')
  assert.equal(paint('```\nco|de\n```', 'red'), null)
  assert.equal(paint('one\nt|wo\nthree', 'red'), 'one\n{red:[two]}\nthree')
})

test('tells the color at the caret', () => {
  assert.equal(inkAt('a {red:b} c', 7), 'red')
  assert.equal(inkAt('a {red:b} c', 1), undefined)
})

test('cards and pages show colored words', () => {
  assert.equal(preview('a {red:b} **{blue:c}**'), '<span>a <span class="ink red">b</span> <b><span class="ink blue">c</span></b></span>')
  assert.equal(preview('{nope:b} {red:}'), '<span>{nope:b} {red:}</span>')
  assert.doesNotMatch(preview('{red:<img src=x>}'), /<img/)
  const text = 'a\n```excalidraw\n[{"type":"rectangle","id":"0"}]\n```\nb'
  assert.equal(pageHtml(text, (source) => source.length), '<span>a</span>31<span>b</span>')
})

test('word colors are readable on every paper', () => {
  const light = (hex) => [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255)
    .map((c) => (c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4)).reduce((sum, c, i) => sum + c * [0.2126, 0.7152, 0.0722][i], 0)
  const contrast = (a, b) => (Math.max(light(a), light(b)) + 0.05) / (Math.min(light(a), light(b)) + 0.05)
  for (const kind of ['light', 'dark']) {
    const papers = [...colors.slice(1).map((c) => c[kind]), ...themes.filter((t) => t.dark === (kind === 'dark')).map((t) => t.paper)]
    for (const ink of inks) for (const paper of papers) assert.ok(contrast(ink[kind], paper) >= 4.49, `${ink.name} on ${paper}`)
  }
})

test('copying never takes half a marker', () => {
  const copy = (marked) => copied(marked.replace(/[[\]]/g, ''), marked.indexOf('['), marked.indexOf(']') - 1)
  assert.equal(copy('a {red:[cd}] e'), 'cd')
  assert.equal(copy('a {red:c[d]} e'), 'd')
  assert.equal(copy('a {red:[cd} ef {blue:gh]}'), 'cd ef gh')
  assert.equal(copy('[a {red:cd} e]'), 'a {red:cd} e')
  assert.equal(copy('[a } b]'), 'a } b')
  assert.equal(copy('{red:a} [b] {red:c}'), 'b')
})

test('a color goes around inline code, not into it', () => {
  assert.equal(paint('run `ma|ke` now', 'red'), null)
  assert.equal(paint('[run `ma]ke` now', 'red'), '{red:[run]} `make` now')
  assert.equal(paint('[run `make` now]', 'red'), '{red:[run `make` now]}')
})

test('what a color can hold', () => {
  const split = (words) => pieces(words).map(([a, b]) => words.slice(a, b))
  assert.deepEqual(split('ab}cd'), ['ab', 'cd'])
  assert.deepEqual(split('ab{blue:x}cd\n- ef'), ['ab', 'cd', 'ef'])
  assert.deepEqual(split('abcd'), ['abcd'])
})
