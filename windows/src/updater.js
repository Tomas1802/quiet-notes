// Same as MABO and GITMA: look for a new GitHub release on start and every few hours,
// download it in the background, then offer a one-click restart.
import { backend } from './backend.js'

const CHECK_EVERY_MS = 6 * 60 * 60 * 1000
const FIRST_CHECK_DELAY_MS = 10 * 1000
const LAST_SAVE_MS = 3_000

let ready = null // downloaded update awaiting install

async function checkForUpdate(button) {
  if (ready) return
  try {
    const update = await window.__TAURI__.updater.check()
    if (!update) return
    await update.download()
    ready = update
    button.textContent = `Update to ${update.version} and restart`
    button.hidden = false
  } catch (error) {
    // Offline or GitHub unreachable: try again on the next interval.
    console.warn('update check failed', error)
  }
}

/** An update starts the app the way it was started before, maybe without a window. But the person is waiting for it. */
async function showAfterUpdate() {
  const [version, before] = [await window.__TAURI__.app.getVersion(), localStorage.version]
  localStorage.version = version
  if (before && before !== version) backend.reveal()
}

export function startUpdater(button) {
  if (import.meta.env.DEV) return // the design preview never updates itself
  showAfterUpdate().catch(console.error)
  button.addEventListener('click', async () => {
    button.disabled = true
    button.textContent = 'Installing…'
    try {
      // Installing ends the app at once, so save first. This PC is quick; don't wait long for a slow Drive.
      await Promise.race([backend.sync(), new Promise((done) => setTimeout(done, LAST_SAVE_MS))])
      await ready.install()
    } catch (error) {
      console.error('update install failed', error)
      button.disabled = false
      button.textContent = 'Update failed. Try again'
      backend.reveal() // installing had closed the window already
    }
  })
  setTimeout(() => checkForUpdate(button), FIRST_CHECK_DELAY_MS)
  setInterval(() => checkForUpdate(button), CHECK_EVERY_MS)
}
