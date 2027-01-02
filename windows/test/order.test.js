import assert from 'node:assert/strict'
import { test } from 'node:test'
import { byOrder, newest, reorder } from '../src/order.js'

const NOW = 1_800_000_000_000
const note = (id, order = id) => ({ id, order })

function move(notes, from, to) {
  const moved = notes.toSpliced(from, 1).toSpliced(to, 0, notes[from])
  const orders = new Map(reorder(moved, to, NOW + 86_400_000))
  const result = notes.map((n) => ({ ...n, order: orders.get(n.id) ?? n.order })).sort(byOrder)
  assert.deepEqual(result.map((n) => n.id), moved.map((n) => n.id))
  return result
}

test('a moved note stays where it was put, and the others keep their place', () => {
  const notes = Array.from({ length: 5 }, (_, i) => note(NOW - i * 60_000))
  for (const from of notes.keys()) for (const to of notes.keys()) move(notes, from, to)
  assert.equal(reorder(notes, 2, NOW).length, 1)
})

test('notes give way when there is no room between them', () => {
  let close = Array.from({ length: 6 }, (_, i) => note(NOW - i))
  for (let i = 0; i < 40; i++) close = move(close, 5, 1)
  move(Array.from({ length: 4 }, (_, i) => note(NOW - i, NOW)), 3, 1)
})

test('a new note comes before one that was moved to the top', () => {
  const [[, order]] = reorder([note(NOW - 9), note(NOW - 5)], 0, NOW)
  assert.ok(order > NOW - 5 && NOW + 1 > order)
})

test('moving a note keeps newer text from another device, and the other way round', () => {
  const dragged = { text: 'old', modified: 1, order: 70, moved: 9, book: 'Work', filed: 3 }
  const edited = { text: 'new', modified: 5, order: 30, moved: 2, book: 'Ideas', filed: 4 }
  const both = { text: 'new', modified: 5, order: 70, moved: 9, book: 'Ideas', filed: 4 }
  assert.deepEqual(newest(dragged, edited), both)
  assert.deepEqual(newest(edited, dragged), both)
  assert.equal(newest(undefined, edited), edited)
})
