// Stands in for Claude Code in the design preview: files in memory, and a few edits a moment after connecting.
const wait = (ms) => new Promise((resolve) => { setTimeout(resolve, ms) })
const box = (id, label, x, y, fill, type = 'rectangle') => ({ type, id, label, x, y, width: 180, height: 80, backgroundColor: fill })
const arrow = (start, end, label) => ({ type: 'arrow', id: `${start}-${end}`, ...(label && { label }), start, end })
const block = (rows) => `\`\`\`excalidraw\n[\n${rows.map((r) => JSON.stringify(r)).join(',\n')}\n]\n\`\`\``

const main = [box('app', 'Phone app', 0, 0, '#a5d8ff'), box('api', 'Login API', 360, 0, '#b2f2bb'), box('db', 'Users', 720, 0, '#ffec99', 'ellipse'), arrow('app', 'api', 'password'), arrow('api', 'db')]
const more = [...main, box('mail', 'Mail service', 360, 200, '#ffc9c9'), arrow('api', 'mail', 'code'), arrow('mail', 'app')]
const intro = '# How login works\nThe app never keeps the password. It gets a **token** that lasts one hour.\n'

export function previewClaude() {
  const files = new Map() // name → { at, text }
  let folder = null
  const put = (name, text) => files.set(name, { at: Date.now(), text })
  window.previewClaudeFiles = { get: (name) => files.get(name)?.text, names: () => [...files.keys()], put }

  async function work() {
    await wait(5000)
    if (!folder || location.hash === '#quiet') return
    put('how-login-works.md', `${intro}\n${block(main)}`)
    await wait(8000)
    if (folder) put('how-login-works.md', `${intro}\n${block(more)}`)
    await wait(7000)
    if (folder) put('how-login-works.md', `${intro.replace('one hour', '{red:one hour}')}\n${block(more)}\n\n## Still open\n- [ ] What happens when the code expires?`)
  }

  return {
    scan: async () => ({
      found: true,
      folders: [['shop-api', 1], ['shop-app', 180], ['thesis', 3000]].map(([name, minutes]) => ({ path: `C:\\Users\\ana\\Projects\\${name}`, used: Date.now() - minutes * 60_000 })),
    }),
    folder: async () => null,
    pick: async () => 'C:\\Users\\ana\\Desktop\\ideas',
    connect: async (path) => { folder = path; work() },
    disconnect: async () => { folder = null; files.clear() },
    read: async (seen) => ({
      files: Object.fromEntries([...files].map(([name, { at }]) => [name, at])),
      changed: [...files].filter(([name, { at }]) => seen[name] !== at && !name.startsWith('_')).map(([name, { at, text }]) => ({ name, at, text })),
    }),
    write: async (name, text, expected) => {
      if (!name.startsWith('_') && (files.get(name)?.at ?? null) !== expected) return null
      put(name, text)
      return files.get(name).at
    },
    remove: async (name) => { files.delete(name) },
  }
}
