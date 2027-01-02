import { previewClaude } from './preview-claude.js'
import sampleDiagram from './sample-diagram.json?raw'

const tauri = window.__TAURI__
const call = (name, args) => tauri.core.invoke(name, args)

const STORY = `# The lighthouse keeper's radio
Ines had kept the light at Punta Brava for eleven years, and in all that time the radio had only ever said three things: the weather, the tides, and good night. She liked it that way. A lighthouse is a place for people who enjoy being useful from a distance.

So when the radio said {blue:hello} on a Tuesday in the middle of the afternoon, she put her cup down very carefully and looked at it for a while.

"Hello," she answered, because it would have been rude not to.

"Oh, good," said the voice. "I was beginning to think I had the **wrong century**."

## The first evening
They talked until the lamp needed lighting. The voice belonged to a man called Teo, who kept a light on the same rock, with the same crack in the third stair and the same stubborn window. He described the harbor, and she corrected him: there was no harbor. There had been plans for one, once, in a drawer somewhere.

"There will be," said Teo. "It's {green:rather pretty}. They painted the boats."

Ines wrote that down. She was a person who wrote things down:
- the third stair was still cracked
- the window had never been fixed
- somebody would paint the boats

## What the sea keeps
Winter came in sideways, as it does there. On the worst night the lamp went out, and she climbed the stairs in the dark with a match between her teeth, counting. At the top, her hands were too cold to be of any use to anyone.

"Left drawer," said the radio, faint and full of wind. "Behind the maps. I found them there my first winter, and I always wondered who had left them."

There was nothing behind the maps. She stood there a moment. Then she took off {red:her own gloves}, the good ones, and laid them in the drawer, and lit the lamp with her bare hands.

> Some gifts take a long time to arrive. That is not the same as being late.

In the morning the sea was flat and innocent, and the radio said the weather, the tides, and good night, which was the wrong time of day for it. Ines laughed until the gulls left.`

/** In a plain browser there is no Rust side, so the design preview keeps sample notes in memory. */
function sampleBackend() {
  const hour = 3_600_000
  const note = (hoursAgo, text, look = {}) => {
    const at = Date.now() - Math.round(hoursAgo * hour)
    return { id: at, modified: at, order: at, moved: 0, book: 'Notes', filed: at, text, font: 0, color: 0, pinned: false, archived: false, justified: false, paged: false, ...look }
  }
  const notes = [
    note(30, "# Reading list\n1. The Left Hand of Darkness\n2. Piranesi\n3. A Psalm for the Wild-Built\n\n> Start with **Piranesi**, it's short.", { book: 'Reading', font: 1, color: 1, pinned: true }),
    note(1, '# Garden\n- [x] Water the basil\n- [ ] Repot the fern\n- [ ] Buy soil', { book: 'Garden', font: 4, color: 2 }),
    note(3, "## Mom's birthday\nTuesday 14, dinner at *eight*. Book the table by the window.", { book: 'Assistant', font: 2, color: 6 }),
    note(6, 'wifi at the cabin\n`pinos-2024`', { book: 'Home', font: 5 }),
    note(9, 'Idea: walk to work on Fridays and take a different street every time.', { book: 'Ideas', font: 13, color: 4 }),
    note(26, '# Lisbon in May\n- [x] Flights\n- [ ] Somewhere to stay in Graça\n- [ ] Ask Ana about the ceramics place\n- Tram 28 early, before the queues', { book: 'Travel', font: 7, color: 3 }),
    note(31, 'Things that went well this week\n- finished the long run\n- called grandpa\n- fixed the kitchen drawer', { book: 'Journal', font: 3 }),
    note(40, '# How Notes syncs\n```excalidraw\n' + sampleDiagram.trim() + '\n```\nThe newest edit wins.', { book: 'Work' }),
    note(50, '## Lentil soup\nOnion, carrot, cumin, *a lot* of lemon. Blend half.', { book: 'Recipes', font: 10, color: 5 }),
    note(75, 'Return the drill to Leo', { book: 'Assistant', font: 6 }),
    note(98, '# Talk outline\n1. Why small tools\n2. One file, no server\n3. Demo\n4. Questions', { book: 'Work', font: 9, color: 1 }),
    note(20, STORY, { book: 'Journal', font: 1, color: 3, justified: true, paged: true }),
    note(400, '# Old recipe\nLentils, cumin, lemon', { book: 'Recipes', font: 1, color: 5, archived: true }),
  ]
  const signedIn = { state: 'saved', email: 'ana@example.com' }
  let drive = signedIn
  let startup = false
  const snapshot = async () => ({ notes: [...notes], drive: drive.state === 'saved' ? { ...drive, at: Date.now() } : drive })
  return {
    sync: snapshot,
    put: async (changed) => {
      const at = notes.findIndex((n) => n.id === changed.id)
      notes.splice(at < 0 ? notes.length : at, 1, changed)
    },
    connect: async () => {
      await new Promise((resolve) => { setTimeout(resolve, 2500) }) // the time in the browser
      drive = signedIn
      return snapshot()
    },
    disconnect: () => { drive = { state: 'off' }; return snapshot() },
    dark: () => {},
    startup: { get: async () => startup, set: async (on) => { startup = on } },
    reveal: () => {},
    inView: async () => document.visibilityState === 'visible',
    claude: previewClaude(),
  }
}

export const backend = tauri ? {
  sync: () => call('sync'),
  /** `was` is the version that `note` was made from. */
  put: (note, was) => call('put', { note, was }),
  connect: () => call('connect'),
  disconnect: () => call('disconnect'),
  /** Match the window's title bar to the theme; null follows Windows. */
  dark: (dark) => tauri.window.getCurrentWindow().setTheme(dark === null ? null : dark ? 'dark' : 'light'),
  /** Whether the app starts with Windows, and stays running when its window is closed. */
  startup: { get: () => call('starts_with_windows'), set: (on) => call('start_with_windows', { on }) },
  reveal: () => call('reveal_window'),
  /** The page can't tell by itself that its window was closed. That's also why its timers keep their pace then. */
  inView: async () => document.visibilityState === 'visible' && tauri.window.getCurrentWindow().isVisible(),
  /** The files that Claude Code works on. */
  claude: {
    scan: () => call('claude_scan'),
    folder: () => call('claude_folder'),
    pick: () => call('claude_pick'),
    connect: (folder, skill) => call('claude_connect', { folder, skill }),
    disconnect: (names) => call('claude_disconnect', { names }),
    read: (seen) => call('claude_read', { seen }),
    write: (name, text, expected) => call('claude_write', { name, text, expected }),
    remove: (name, expected) => call('claude_remove', { name, expected }),
  },
} : sampleBackend()
