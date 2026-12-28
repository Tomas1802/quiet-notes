// The "Claude" panel: finding Claude Code, choosing where its session runs, and what it did.
import skill from './claude-skill.md?raw'
import { colors, fonts, inks } from './look.js'
import { escape, firstLine } from './markdown.js'

const LOG_SIZE = 12
const BUSY_MS = 4000
const list = (items) => items.map((i) => i.name).join(', ')
const time = (at) => new Date(at).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })
const folderName = (path) => path.split(/[\\/]/).filter(Boolean).at(-1) ?? path

function ago(at) {
  const minutes = Math.round((Date.now() - at) / 60_000)
  if (minutes < 3) return 'in use now'
  if (minutes < 60) return `${minutes} minutes ago`
  const hours = Math.round(minutes / 60)
  if (hours < 24) return hours === 1 ? 'an hour ago' : `${hours} hours ago`
  const days = Math.round(hours / 24)
  return days === 1 ? 'yesterday' : `${days} days ago`
}

/** The skill for `folder`, with what this version of the app can do. */
export const skillFor = (folder) => skill.replaceAll('\r', '')
  .replace('{{folder}}', () => `${folder.replace(/[\\/]+$/, '')}\\notes-live`)
  .replace('{{colors}}', list(colors)).replace('{{fonts}}', list(fonts)).replace('{{inks}}', list(inks))

/**
 * `restore(entry)` takes a change back, or returns false if it can't. `bridge` is created by the caller, which knows the
 * notes, and starts once they are `loaded`.
 */
export function createClaudeView({ box, button, api, bridge, restore, loaded }) {
  let state = { step: 'off' } // off, looking, choose, missing, on
  let log = []
  let busyUntil = 0

  const show = (next) => { state = next; render() }
  const failed = (error) => { if ((state.problem ?? null) !== (error && String(error))) show({ ...state, problem: error && String(error) }) }

  function choices() {
    const folders = state.folders.map(({ path, used }) => `<button role="radio" aria-checked="${path === state.chosen}" data-folder="${escape(path)}">
      <b>${escape(folderName(path))}</b><time>${used ? ago(used) : ''}</time><span>${escape(path)}</span></button>`).join('')
    return `<h2>${state.found ? 'Found Claude Code' : 'Claude Code isn\'t on this PC'}</h2>
      <p>${state.found ? 'Choose the folder where your Claude session runs.' : 'Install it from claude.com/claude-code and look again, or choose the folder where you\'ll use it.'}</p>
      <div class="folders" role="radiogroup" aria-label="Folder">${folders}</div>
      <button data-do="pick">Another folder…</button>
      <p class="fine">Claude can then read and change every note that isn't archived, through a copy in that folder. What it reads is sent to Anthropic.</p>
      ${state.chosen ? `<button class="main" data-do="connect">Connect to ${escape(folderName(state.chosen))}</button>` : '<button data-do="look">Look again</button>'}`
  }

  function connected() {
    const newest = new Set()
    const rows = log.map((entry, i) => {
      const undo = !newest.has(entry.id)
      newest.add(entry.id)
      return `<li><span>${entry.what} <b>${firstLine(entry.text)}</b></span><time>${time(entry.at)}</time>${undo ? `<button data-undo="${i}">Undo</button>` : ''}</li>`
    }).join('')
    return `<h2>Claude is connected</h2><p class="path">${escape(state.folder)}</p>
      <p>In a Claude session in that folder, type <code>/quiet-notes</code> and what you want, such as “draw how our login works in a new note”.</p>
      <button role="switch" aria-checked="${follows()}" data-do="follow"><span>Open the note Claude is working on</span><i></i></button>
      ${rows ? `<h3>What Claude did</h3><ul>${rows}</ul>` : '<p class="fine">Nothing yet. If Claude doesn\'t know the command, start a new session in that folder.</p>'}
      <button data-do="disconnect">Disconnect</button>`
  }

  function render() {
    const html = {
      off: () => `<h2>Claude</h2><p>Let Claude Code write and draw in your notes while you watch.</p><button class="main" data-do="look">Look for Claude</button>`,
      looking: () => '<h2>Looking for Claude<span class="dots"><i></i><i></i><i></i></span></h2><p>Checking this PC for Claude Code and the folders you use it in.</p>',
      choose: choices,
      on: connected,
    }[state.step]()
    box.innerHTML = html + (state.problem ? `<p class="problem" role="alert">${escape(state.problem)}</p>` : '')
    button.classList.toggle('on', state.step === 'on')
    button.classList.toggle('busy', Date.now() < busyUntil)
    button.title = state.step === 'on' ? 'Claude is connected' : 'Connect Claude'
    button.setAttribute('aria-label', button.title)
  }

  const follows = () => localStorage.claudeFollow !== 'no'

  async function look() {
    show({ step: 'looking' })
    const [{ found, folders }] = await Promise.all([api.scan(), new Promise((resolve) => { setTimeout(resolve, 900) })]) // long enough to read
    show({ step: 'choose', found, folders, chosen: folders[0]?.path })
  }

  const actions = {
    look,
    async pick() {
      const path = await api.pick()
      if (path) show({ ...state, chosen: path, folders: [{ path, used: 0 }, ...state.folders.filter((f) => f.path !== path)] })
    },
    async connect() {
      await api.connect(state.chosen, skillFor(state.chosen))
      bridge.forget()
      show({ step: 'on', folder: state.chosen })
      bridge.start(failed)
    },
    async disconnect() {
      bridge.stop()
      await api.disconnect(bridge.names())
      bridge.forget()
      log = []
      show({ step: 'off' })
    },
    follow() {
      localStorage.claudeFollow = follows() ? 'no' : 'yes'
      render()
      box.querySelector('[data-do=follow]').focus()
    },
  }
  box.addEventListener('click', (e) => {
    const { do: action, folder, undo } = e.target.closest('button')?.dataset ?? {}
    if (folder) show({ ...state, chosen: folder })
    if (undo) {
      const entry = log[undo]
      if (!restore(entry)) return show({ ...state, problem: 'You changed the same place afterwards, so this can\'t be undone by itself.' })
      log = log.filter((other) => other !== entry)
      show({ ...state, problem: null })
    }
    if (action) Promise.resolve(actions[action]()).catch((error) => show({ ...state, step: state.step === 'looking' ? 'off' : state.step, problem: String(error) }))
  })

  api.folder().then(async (folder) => {
    if (!folder) return render()
    show({ step: 'on', folder })
    await api.connect(folder, skillFor(folder)).catch(failed) // the skill may be from an older version of the app
    await loaded // with no notes yet, every file would look like a new one
    bridge.start(failed)
  }).catch(failed)
  render()

  return {
    follows,
    connected: () => state.step === 'on',
    /** Notes down what Claude did: `{ id, what, text, before, change }`. */
    did(entry) {
      log = [{ ...entry, at: Date.now() }, ...log].slice(0, LOG_SIZE)
      busyUntil = Date.now() + BUSY_MS
      render()
      setTimeout(render, BUSY_MS + 50)
    },
  }
}
