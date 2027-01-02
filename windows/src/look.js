// Notes store positions in `fonts` and `colors`, so both lists must keep the order used in Look.kt.
export const fonts = [
  { name: 'Figtree' }, { name: 'Lora' }, { name: 'Josefin', scale: 1.08 }, { name: 'Caveat', scale: 1.3 },
  { name: 'Patrick Hand', scale: 1.12 }, { name: 'JetBrains Mono', scale: 0.9 }, { name: 'Google Sans' },
  { name: 'Poppins', scale: 0.95 }, { name: 'Nunito' }, { name: 'Space Grotesk' }, { name: 'Playfair' },
  { name: 'Comfortaa', scale: 0.95 }, { name: 'Courier Prime' }, { name: 'Shantell Sans' },
]
/** Where a new note starts: Shantell Sans. */
export const defaultFont = 13
/** The order the picker shows them in: clean, serif, handwritten, typewriter. */
export const fontOrder = [0, 6, 7, 8, 9, 2, 11, 1, 10, 3, 4, 13, 5, 12]

/** Paper has no color of its own: it takes the theme's. */
export const colors = [
  { name: 'Paper' },
  { name: 'Rain', light: '#C9DDE8', dark: '#22485A' },
  { name: 'Moss', light: '#CFE0C9', dark: '#2F4A35' },
  { name: 'Butter', light: '#F1E5B0', dark: '#51461F' },
  { name: 'Apricot', light: '#F5D6BE', dark: '#5A3A26' },
  { name: 'Rose', light: '#F0CFD6', dark: '#57303C' },
  { name: 'Iris', light: '#DAD3EE', dark: '#3E3660' },
]

/** Colors for words. Each stays readable (4.5:1) on every paper of its kind. Notes store the names: never change them. */
export const inks = [
  { name: 'red', light: '#BC0E18', dark: '#FD9A8F' },
  { name: 'orange', light: '#94490D', dark: '#F99E65' },
  { name: 'green', light: '#056D21', dark: '#77C77E' },
  { name: 'blue', light: '#0059C2', dark: '#88B6FA' },
  { name: 'purple', light: '#8038BD', dark: '#CCA3FC' },
  { name: 'pink', light: '#AC256A', dark: '#FC96BF' },
]

const theme = (name, dark, desk, paper, ink, soft, accent, scene) => ({ name, dark, desk, paper, ink, soft, accent, scene })
/**
 * The wall and the boards of a shelf that has its own, what stands on it, and the covers and the font of its books.
 * `page` is the blank page below it, if it isn't the color of other paper: itself, its words and its caret.
 */
const scene = (kind, covers, font, wall, ink, soft, board, edge, under, page) => ({ kind, covers, font, wall, ink, soft, board, edge, under, page })
export const themes = [
  theme('Lamplight', false, '#EBD3AC', '#F7E5C6', '#3A2328', '#6A4740', '#8A3B30',
    scene('lamp', 'warm', 1, '#3D2A34', '#F8E6CB', '#D9BFA6', '#7A5140', '#A87655', '#4B3029')),
  theme('Moonlight', true, '#25304F', '#33406A', '#E9EEFF', '#B5C0E2', '#B9C8FF',
    scene('moon', 'cool', 2, '#2D3A5C', '#E9EEFF', '#B5C0E2', '#1F2947', '#5E70A4', '#141B33', ['#DDE4F7', '#3E4A70', '#54497F'])),
  theme('Fog', false, '#E6ECEE', '#FBFDFD', '#1C2B32', '#52646C', '#2C5F70'),
  theme('Snow', false, '#FFFFFF', '#F0F2F5', '#181A1F', '#5A6069', '#3150C9'),
  theme('Lemon', false, '#F9EC9F', '#FFFDF0', '#25233A', '#615C3C', '#3A43B0'),
  theme('Mint', false, '#CFEBDD', '#F8FFFB', '#12302A', '#446258', '#0B6B56'),
  theme('Sky', false, '#CDE3F6', '#F9FCFF', '#16283A', '#456078', '#A5371D'),
  theme('Blossom', false, '#F8DDE2', '#FFF9FA', '#3B1C28', '#77505D', '#A5315A'),
  theme('Oat', false, '#E9E3D3', '#FEFCF5', '#2B2A20', '#625D4B', '#586424'),
  theme('Night', true, '#172126', '#223038', '#E1EAED', '#A3B4BB', '#9CCBDA'),
  theme('Black', true, '#000000', '#17191C', '#ECEEF1', '#9DA3AA', '#F2C75C'),
  theme('Plum', true, '#23182C', '#35273F', '#F1E7F5', '#BAA8C5', '#F0A3CF'),
  theme('Forest', true, '#12211A', '#1F332A', '#E3EEE6', '#9FB6A8', '#A5D88F'),
]
/** Lamplight once someone turned the lamp off. */
export const lampOff = theme('Lamplight', true, '#1D2138', '#2C2E49', '#EFE3D2', '#BDB6C4', '#E9C79A',
  scene('lamp', 'warm', 1, '#1D2138', '#F8E6CB', '#BDB6C4', '#553F44', '#7C5F5C', '#332A38'))
/** What follows the light or dark mode of the system. */
export const systemTheme = (dark) => themes.find((t) => t.name === (dark ? 'Moonlight' : 'Lamplight'))

const mix = (share) => `color-mix(in srgb, var(--ink) ${share}%, var(--desk))`
/** Any other theme gets a shelf in its own colors. */
export const sceneOf = (t) => t.scene ?? scene('plain', 'warm', defaultFont, t.desk, t.ink, t.soft, mix(22), mix(36), mix(52))

export const views = [
  { id: 'grid', name: 'Grid', icon: 'dashboard' },
  { id: 'list', name: 'List', icon: 'view_agenda' },
]

/** Inline style for a note. Unknown fonts and colors fall back to the first, as on the phone. */
export function noteStyle({ font, color }) {
  const f = fonts[font] ? Number(font) : 0
  const c = colors[color] ? Number(color) : 0
  return `--note:var(--c${c});--font:F${f};--scale:${fonts[f].scale ?? 1}`
}
