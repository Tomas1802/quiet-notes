<p align="center"><img src="windows/icon.svg" width="96" alt="Notes logo" /></p>
<h1 align="center">Notes</h1>
<p align="center">Calm Markdown notes for Windows and Android, kept in step through one small file in your own Google Drive.<br />
  <a href="https://github.com/Tomas1802/quiet-notes/releases/latest"><b>Download for Windows or Android</b></a></p>

<p align="center"><img src="docs/screenshots/windows.png" width="900" alt="The Windows app: books on a shelf next to a lit lamp" /></p>

## Features

- **Notes live in books on a shelf.** Every note starts in a book, such as Journal or Work. Each book gets its own cover, grows
  thicker with every note, and a new shelf appears when one is full.
- **Two bedtime shelves:** Lamplight, whose lamp you can switch off, and Moonlight, with a cat asleep next to the books.
- **Markdown as you type:** headings, bold, lists and checkboxes take shape in place, and the markers get out of the way.
- **Diagrams inside notes**, drawn with [Excalidraw](https://excalidraw.com): boxes, arrows that stay attached, text, and import from
  Mermaid. On Windows you can export them as PNG or SVG.
- **A font and a color for each note:** 14 fonts and 7 paper colors, plus 6 colors for single words and justified text.
- **Long notes read like a book:** choose to scroll a note or to turn its pages.
- **Work with Claude:** connect [Claude Code](https://claude.com/claude-code) on Windows and watch it write and draw in your notes.
- **A grid or a list** of boxes, each with the start of a note. Drag them into the order you like, and both devices show it.
- **13 themes**, light and dark, or follow the system: Lamplight by day and Moonlight by night.
- **Hold a note** (or right-click it) to pin, archive or delete it, to move it to another book, or to change its look.
- **Saves by itself**, on the device first and then to Drive.
- **Can start with Windows** and stay out of the way: closing the window then leaves it by the clock, still in step.
- **No server and no tracking.** Your notes go straight to your own Google Drive, and only if you sign in.

![A note open in the Windows app, with the font picker](docs/screenshots/editor.png)

![A note with a diagram in the Windows app](docs/screenshots/diagram.png)

<p>
  <img src="docs/screenshots/phone-lamplight.png" width="240" alt="The Android app: the Lamplight shelf" />
  <img src="docs/screenshots/phone-book.png" width="240" alt="The Android app: the notes of an open book" />
  <img src="docs/screenshots/phone-moonlight.png" width="240" alt="The Android app: the Moonlight shelf with a sleeping cat" />
</p>

## Install

**Windows:** download the file ending in `_x64-setup.exe` from the [latest release](https://github.com/Tomas1802/quiet-notes/releases/latest)
and run it. No admin rights needed. New versions download in the background, and one click restarts into them.

> Windows SmartScreen may warn about an unrecognized app because the installer isn't code-signed.
> Choose **More info → Run anyway**.

**Android** (8.0 or newer): download the `.apk` on your phone and open it. New versions install over the old one.

## Sync

Tap the cloud in each app, choose **Sign in with Google**, and use the same account in both. That's all: they share one small file in
your Google Drive and look for changes every few seconds while they're open.

The apps can only open the file they made, nothing else in your Drive ([privacy](PRIVACY.md)). When a note was changed in both places, both
changes are kept, line by line. The newest one wins where they touched the same line.

## Connect Claude

On Windows, click the speech bubble, then **Look for Claude**, and choose the folder where your Claude Code session runs. In that
session, type `/quiet-notes` and what you want, such as "draw how our login works in a new note". Every change shows up as it
happens, and you can undo each one.

This only works while Notes is running. To keep it running without its window, turn on **Start with Windows** in the menu.

The app puts two things in that folder: a skill that teaches Claude the app (`.claude/skills/quiet-notes`), and a copy of every note
that isn't archived (`notes-live`). Both hide themselves from git, and **Disconnect** removes them. Claude can't delete notes. What it
reads is sent to Anthropic.

## The file

`Quiet Notes.json.gz` is a gzipped JSON list with one row per note, so any unzip tool opens it:

`[created, changed - created, pinned + 2 * archived + 4 * justified + 8 * pages, font, color, "text"]`

A note that was moved has two more: `place - created, moved - created`. Notes with a higher place come first, and an unmoved note's place is
when it was created.

A note in a book has those two and two more: `"name of the book", put there - created`. There is no list of books: a book exists while
notes carry its name.

Times are in milliseconds. A row with empty text is a deleted note, kept for 90 days so other devices hear about it.
A diagram is part of the text: one line of shortened Excalidraw JSON in a code block marked `excalidraw`. So are colored words:
`{red:like these}`.

## A plan on the launcher

On Android, a launcher can show and tick the pinned notes titled `Tasks`, `Habits` and `Goals`, and no others. Only an app signed with
the same key as Notes gets in, so this is for your own builds. `PlanProvider.kt` says how to ask.

## Development

The Android app is Kotlin and Jetpack Compose. The Windows app, in `windows/`, is Rust ([Tauri](https://tauri.app)) with plain
JavaScript and CodeMirror. Both apps test that they can read a file written by the other, and that they join changes and fill the shelf the same way (`shared/`).

The diagram canvas is one web page that both apps share, so the Android build needs Node and `npm install` in `windows/` too.

```sh
cd windows
npm install
npm run tauri dev                               # run
npm run dev                                     # design preview at localhost:5183/preview.html
npm test
cargo test --manifest-path src-tauri/Cargo.toml

cd ..
./gradlew testDebugUnitTest installDebug        # Android
```

Google sign-in on Windows needs the client secret of the desktop app in the Google Cloud project, as `NOTES_GOOGLE_SECRET` in the
build's environment. Everything else works without it. Android needs nothing, but Google only accepts builds signed with the release key.

## Releasing

1. Raise the version in `app/build.gradle.kts`, `windows/package.json`, `windows/src-tauri/Cargo.toml` and `windows/src-tauri/tauri.conf.json`.
2. Push a tag like `v0.3.1`. The workflow publishes the signed Windows installer plus `latest.json`, which installed copies read.
   It needs the `TAURI_SIGNING_PRIVATE_KEY`, `TAURI_SIGNING_PRIVATE_KEY_PASSWORD` and `NOTES_GOOGLE_SECRET` secrets.
3. Run `./gradlew assembleRelease` on the PC that holds the Android key, then attach the APK with `gh release upload`.
   A build signed with another key won't install over existing copies.

## License

[MIT](LICENSE) for the code. The fonts are under the [SIL Open Font License](app/src/main/assets/FONT_LICENSES.txt), and most icons are
[Material Symbols](https://fonts.google.com/icons) (Apache 2.0). [Excalidraw](https://github.com/excalidraw/excalidraw) is MIT.
