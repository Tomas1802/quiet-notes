import sampleDiagram from './sample-diagram.json?raw'

const tauri = window.__TAURI__
const call = (name, args) => tauri.core.invoke(name, args)

/** In a plain browser there is no Rust side, so the design preview keeps sample notes in memory. */
function sampleBackend() {
  const hour = 3_600_000
  const note = (hoursAgo, text, look = {}) => {
    const at = Date.now() - Math.round(hoursAgo * hour)
    return { id: at - 7 * hoursAgo, modified: at, text, font: 0, color: 0, pinned: false, archived: false, ...look }
  }
  const notes = [
    note(30, "# Reading list\n1. The Left Hand of Darkness\n2. Piranesi\n3. A Psalm for the Wild-Built\n\n> Start with **Piranesi**, it's short.", { font: 1, color: 1, pinned: true }),
    note(1, '# Garden\n- [x] Water the basil\n- [ ] Repot the fern\n- [ ] Buy soil', { font: 4, color: 2 }),
    note(3, "## Mom's birthday\nTuesday 14, dinner at *eight*. Book the table by the window.", { font: 2, color: 6 }),
    note(6, 'wifi at the cabin\n`pinos-2024`', { font: 5 }),
    note(9, 'Idea: walk to work on Fridays and take a different street every time.', { font: 13, color: 4 }),
    note(26, '# Lisbon in May\n- [x] Flights\n- [ ] Somewhere to stay in Graça\n- [ ] Ask Ana about the ceramics place\n- Tram 28 early, before the queues', { font: 7, color: 3 }),
    note(31, 'Things that went well this week\n- finished the long run\n- called grandpa\n- fixed the kitchen drawer', { font: 3 }),
    note(40, '# How Notes syncs\n```excalidraw\n' + sampleDiagram.trim() + '\n```\nThe newest edit wins.'),
    note(50, '## Lentil soup\nOnion, carrot, cumin, *a lot* of lemon. Blend half.', { font: 10, color: 5 }),
    note(75, 'Return the drill to Leo', { font: 6 }),
    note(98, '# Talk outline\n1. Why small tools\n2. One file, no server\n3. Demo\n4. Questions', { font: 9, color: 1 }),
    note(400, '# Old recipe\nLentils, cumin, lemon', { font: 1, color: 5, archived: true }),
  ]
  let drive = { state: 'saved', at: Date.now(), path: 'G:\\My Drive\\notes.json.gz' }
  const snapshot = async () => ({ notes: [...notes], drive: drive.state === 'saved' ? { ...drive, at: Date.now() } : drive })
  return {
    sync: snapshot,
    put: async (changed) => {
      const at = notes.findIndex((n) => n.id === changed.id)
      notes.splice(at < 0 ? notes.length : at, 1, changed)
    },
    connect: () => { drive = { state: 'saved', path: 'G:\\My Drive\\notes.json.gz' }; return snapshot() },
    disconnect: () => { drive = { state: 'off', installed: true, found: 'G:\\My Drive\\notes.json.gz' }; return snapshot() },
    dark: () => {},
  }
}

export const backend = tauri ? {
  sync: () => call('sync'),
  put: (note) => call('put', { note }),
  connect: (how) => call('connect', { how }),
  disconnect: () => call('disconnect'),
  /** Match the window's title bar to the theme; null follows Windows. */
  dark: (dark) => tauri.window.getCurrentWindow().setTheme(dark === null ? null : dark ? 'dark' : 'light'),
} : sampleBackend()
