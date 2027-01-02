import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'
import { booksOf, cool, lettersOf, marks, named, shelve, thickness, warm } from '../src/books.js'

const cases = JSON.parse(readFileSync(new URL('../../shared/shelves.json', import.meta.url), 'utf8'))

test('books are the same as in the Android app', () => {
  for (const { name, notes, books } of cases) {
    const all = notes.map(([id, book, filed, text, archived = false]) => ({ id, book, filed, text, archived }))
    assert.deepEqual(booksOf(all).map((b) => [b.name, b.count, b.cover, b.mark]), books, name)
  }
})

test('every cover is readable, and every mark exists', () => {
  const light = (hex) => [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255).map((c) => (c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4))
    .reduce((sum, c, i) => sum + c * [0.2126, 0.7152, 0.0722][i], 0)
  assert.equal(warm.length, cool.length)
  for (const [cover, ink] of [...warm, ...cool]) {
    const [dark, bright] = [light(cover), light(ink)].sort((a, b) => a - b)
    assert.ok((bright + 0.05) / (dark + 0.05) >= 4.5, `${ink} on ${cover}`)
  }
  const many = booksOf(Array.from({ length: 40 }, (_, i) => ({ id: i, book: `Book ${i}`, filed: i + 1, text: 'a', archived: false })))
  assert.ok(many.every((b) => marks[b.mark] && warm[b.cover]))
  assert.equal(new Set(many.slice(0, 13).map((b) => b.cover)).size, 13)
  assert.equal(new Set(many.slice(13, 26).map((b) => b.cover)).size, 13)
})

test('a name finds the book there is', () => {
  const note = (book, archived = false) => ({ id: 1, book, filed: 1, text: 'a', archived })
  const books = [note('Diseño'), note(''), note('Trips', true)]
  assert.equal(named('  diseno ', books), 'Diseño')
  assert.equal(named('notes', books), 'Notes')
  assert.equal(named('trips', books), 'Trips', 'it only has archived notes')
  assert.equal(named('が', [note('か')]), 'が')
  assert.equal(named(' My   new\nbook ', books), 'My new book')
  assert.equal(named(' \n', books), null)
  assert.equal(named('x'.repeat(40), books).length, 24)
  assert.equal(named(`${'x'.repeat(23)}🌱`, books), 'x'.repeat(23))
})

test('long names take two lines', () => {
  assert.deepEqual(['Journal', 'Money matters', 'Gifts for Leo', 'Bookkeepingdepartments'].map(lettersOf), [7, 7, 7, 12])
})

test('books fill one shelf after the other', () => {
  assert.deepEqual(shelve([], 300, 100), [[]])
  assert.deepEqual(shelve([60, 60, 60, 60], 200, 70), [[0, 1], [2, 3]])
  assert.deepEqual(shelve([60, 60, 60, 60, 60], 200, 0), [[0, 1, 2], [3, 4]])
  assert.deepEqual(shelve([60, 300, 60], 200, 180), [[], [0], [1], [2]]) // too wide for any shelf
  assert.ok(thickness({ name: 'Work', count: 3 }) < thickness({ name: 'Work', count: 9 }))
  assert.equal(thickness({ name: 'Work', count: 900 }), 84)
})
