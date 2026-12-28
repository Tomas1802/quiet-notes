// The simple form of a diagram that Claude reads and writes: one shape per line, words inside their shape, and arrows
// that only name what they connect. canvas.js turns it back into full elements.

const SHAPES = new Set(['rectangle', 'ellipse', 'diamond'])
const LINES = new Set(['arrow', 'line'])
const REDRAWN = new Set(['freedraw', 'frame', 'magicframe']) // kept as they are, but not drawn from scratch
const SIZE = { width: 180, height: 80 }
const GAP = 6 // between an arrow's tip and the shape
const LANE = 26 // between two arrows that connect the same shapes
const MAX_SHAPES = 2000
/** Rebuilt from the rest, so Claude never has to keep them right. */
const HIDDEN = ['seed', 'boundElements', 'startBinding', 'endBinding', 'originalText', 'autoResize', 'containerId', 'lineHeight']

const omit = (object, keys) => Object.fromEntries(Object.entries(object).filter(([key]) => !keys.includes(key)))

function labelOf(text, shape) {
  const { fontSize, strokeColor } = text
  const words = text.originalText ?? text.text
  const own = { ...(fontSize && fontSize !== 20 && { fontSize }), ...(strokeColor && strokeColor !== shape.strokeColor && { strokeColor }) }
  return Object.keys(own).length ? { text: words, ...own } : words
}

/** Simple rows for the packed `rows` of a diagram. */
export function toSketch(rows) {
  const ids = new Set(rows.map((r) => r.id))
  const isLabel = (r) => r.type === 'text' && ids.has(r.containerId)
  const labels = new Map(rows.filter(isLabel).map((r) => [r.containerId, r]))
  return rows.filter((r) => !isLabel(r)).map((row) => {
    const { type, id, ...rest } = omit(row, HIDDEN)
    const label = labels.has(id) && { label: labelOf(labels.get(id), row) }
    if (type === 'text') return { type, id, ...omit(rest, ['width', 'height']) }
    if (!LINES.has(type)) return { type, id, ...label, ...rest }
    const [start, end] = [row.startBinding?.elementId, row.endBinding?.elementId].map((to) => (ids.has(to) ? to : undefined))
    const ends = { ...(start && { start }), ...(end && { end }) }
    const automatic = start && end && start !== end && (row.points?.length ?? 2) === 2
    return { type, id, ...label, ...ends, ...omit(rest, automatic ? ['x', 'y', 'width', 'height', 'points'] : ['width', 'height']) }
  })
}

/** Throws what is wrong with `rows`, in words Claude can act on. Returns them with ids and sizes filled in. */
export function checkSketch(rows) {
  if (!Array.isArray(rows)) throw new Error('a diagram must be a JSON list of shapes')
  if (rows.length > MAX_SHAPES) throw new Error(`a diagram can have at most ${MAX_SHAPES} shapes`)
  const ids = new Set()
  const named = rows.map((row, i) => {
    const where = `shape ${i + 1}${row?.id === undefined ? '' : ` ("${row.id}")`}`
    const fail = (why) => { throw new Error(`${where}: ${why}`) }
    if (!row || typeof row !== 'object') fail('must be an object')
    if (!SHAPES.has(row.type) && !LINES.has(row.type) && !REDRAWN.has(row.type) && row.type !== 'text') fail(`unknown type "${row.type}"`)
    const id = String(row.id ?? `shape-${i + 1}`)
    if (ids.has(id)) fail('another shape has the same id')
    ids.add(id)
    const shape = { ...row, id }
    for (const end of ['start', 'end']) if (shape[end] !== undefined) shape[end] = String(shape[end]?.id ?? shape[end])
    const automatic = LINES.has(row.type) && shape.start && shape.end && !row.points
    if (!automatic && !(Number.isFinite(row.x) && Number.isFinite(row.y))) fail('needs numbers for x and y')
    if (row.type === 'text' && !String(row.text ?? '').trim()) fail('needs a text')
    if (LINES.has(row.type) && !automatic && !(Array.isArray(row.points) && row.points.length > 1 && row.points.flat().every(Number.isFinite))) {
      fail('needs a start and an end, or points like [[0,0],[100,50]]')
    }
    if (!SHAPES.has(row.type)) return shape
    const size = Object.fromEntries(Object.entries(SIZE).map(([side, usual]) => [side, row[side] ?? usual]))
    if (!(size.width > 0 && size.height > 0)) fail('needs a positive width and height')
    return { ...shape, ...size }
  })
  for (const { id, start, end } of named) {
    for (const to of [start, end]) if (to !== undefined && !ids.has(to)) throw new Error(`arrow "${id}": there is no shape with the id "${to}"`)
  }
  return named
}

const center = ({ x, y, width, height }) => [x + width / 2, y + height / 2]

/** How far from its center a shape's edge is in the direction `dx`,`dy` (of length 1). */
function reach({ type, width, height }, dx, dy) {
  const [a, b] = [Math.abs(dx) / (width / 2), Math.abs(dy) / (height / 2)]
  if (type === 'ellipse') return 1 / Math.hypot(a, b)
  return type === 'diamond' ? 1 / (a + b) : 1 / Math.max(a, b)
}

/** Where a straight arrow between two shapes runs. `lane` moves it sideways, so arrows between the same two don't overlap. */
export function between(from, to, lane = 0) {
  const [[ax, ay], [bx, by]] = [center(from), center(to)]
  const length = Math.hypot(bx - ax, by - ay) || 1
  const [dx, dy] = [(bx - ax) / length, (by - ay) / length]
  const [first, last] = [reach(from, dx, dy) + GAP, length - reach(to, dx, dy) - GAP]
  const run = Math.max(last - first, 1)
  return { x: ax + dx * first - dy * lane, y: ay + dy * first + dx * lane, points: [[0, 0], [dx * run, dy * run]] }
}

/** The lane of every arrow, by id: 0 for one alone, else spread evenly around the middle. */
export function lanes(rows) {
  const groups = Map.groupBy(rows.filter((r) => r.start && r.end), ({ start, end }) => JSON.stringify([start, end].sort()))
  return new Map([...groups.values()].flatMap((group) => group.map(({ id, start, end }, i) => {
    const side = (i - (group.length - 1) / 2) * LANE
    return [id, start < end ? side : -side] // seen from the other end, left is right
  })))
}
