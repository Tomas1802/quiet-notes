#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod claude;
#[cfg(test)]
mod fake_drive;
mod google;
mod merge;
mod notes;
mod startup;
mod store;

use std::collections::HashMap;
use std::env;
use std::path::PathBuf;

use claude::{Claude, Files, Scan};
use google::Servers;
use notes::Note;
use store::{Snapshot, Store};
use tauri::menu::MenuBuilder;
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{App, AppHandle, Manager, RunEvent, State, WindowEvent};
use tauri_plugin_dialog::DialogExt;
use windows::core::{w, HSTRING};
use windows::Win32::UI::{Shell::ShellExecuteW, WindowsAndMessaging::SW_SHOWNORMAL};

const TRAY: &str = "tray";

/// Runs away from the window's thread, so a slow Drive never freezes the app.
async fn aside<T: Send + 'static>(app: AppHandle, work: impl FnOnce(&Store) -> T + Send + 'static) -> Result<T, String> {
    tauri::async_runtime::spawn_blocking(move || work(&app.state::<Store>())).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn sync(app: AppHandle) -> Result<Snapshot, String> {
    aside(app, Store::sync).await
}

#[tauri::command]
fn put(store: State<'_, Store>, note: Note, was: Option<Note>) {
    store.put(note, was);
}

/// Signs in to Google in the person's own browser, and comes back once that's done.
#[tauri::command]
async fn connect(app: AppHandle) -> Result<Snapshot, String> {
    let now = aside(app.clone(), |store| store.sign_in(browse).map(|_| store.sync())).await??;
    reveal(&app);
    Ok(now)
}

fn browse(page: &str) {
    // SAFETY: plain strings, and Windows keeps nothing.
    unsafe { ShellExecuteW(None, w!("open"), &HSTRING::from(page), None, None, SW_SHOWNORMAL) };
}

#[tauri::command]
async fn disconnect(app: AppHandle) -> Result<Snapshot, String> {
    aside(app, |store| {
        store.google.sign_out();
        store.sync()
    })
    .await
}

#[tauri::command]
async fn claude_scan() -> Scan {
    claude::scan()
}

#[tauri::command]
fn claude_folder(claude: State<'_, Claude>) -> Option<PathBuf> {
    claude.folder()
}

#[tauri::command]
async fn claude_pick(app: AppHandle) -> Option<PathBuf> {
    app.dialog().file().blocking_pick_folder().and_then(|p| p.into_path().ok())
}

#[tauri::command]
async fn claude_connect(claude: State<'_, Claude>, folder: PathBuf, skill: String) -> Result<(), String> {
    claude.connect(&folder, &skill)
}

#[tauri::command]
async fn claude_disconnect(claude: State<'_, Claude>, names: Vec<String>) -> Result<(), String> {
    claude.disconnect(&names);
    Ok(())
}

#[tauri::command]
async fn claude_read(claude: State<'_, Claude>, seen: HashMap<String, i64>) -> Result<Files, String> {
    claude.read(&seen)
}

#[tauri::command]
async fn claude_write(claude: State<'_, Claude>, name: String, text: String, expected: Option<i64>) -> Result<Option<i64>, String> {
    claude.write(&name, &text, expected)
}

#[tauri::command]
async fn claude_remove(claude: State<'_, Claude>, name: String, expected: i64) -> Result<(), String> {
    claude.remove(&name, expected)
}

/// The name in the list of startup apps, which the uninstaller also knows it by.
fn name(app: &AppHandle) -> &str {
    app.config().product_name.as_deref().unwrap_or("Notes")
}

#[tauri::command]
fn starts_with_windows(app: AppHandle) -> bool {
    startup::is_on(name(&app))
}

#[tauri::command]
fn start_with_windows(app: AppHandle, on: bool) -> Result<(), String> {
    startup::set(name(&app), on).map_err(|e| format!("Windows didn't allow that: {e}"))?;
    show_tray(&app);
    Ok(())
}

#[tauri::command]
fn reveal_window(app: AppHandle) {
    reveal(&app);
}

fn reveal(app: &AppHandle) {
    if let Some(window) = app.get_webview_window("main") {
        let _ = window.show();
        let _ = window.unminimize();
        let _ = window.set_focus();
    }
}

/// The icon by the clock is the way back to a closed window, so it's there whenever closing doesn't quit.
fn show_tray(app: &AppHandle) {
    if let Some(tray) = app.tray_by_id(TRAY) {
        let _ = tray.set_visible(startup::is_on(name(app)));
    }
}

fn add_tray(app: &App) -> tauri::Result<()> {
    let menu = MenuBuilder::new(app).text("open", "Open Notes").text("quit", "Quit").build()?;
    let tray = TrayIconBuilder::with_id(TRAY).tooltip("Notes").menu(&menu).show_menu_on_left_click(false);
    let tray = match app.default_window_icon() {
        Some(icon) => tray.icon(icon.clone()),
        None => tray,
    };
    tray.on_menu_event(|app, event| match event.id().as_ref() {
        "open" => reveal(app),
        "quit" => {
            leave(app);
            app.exit(0);
        }
        _ => {}
    })
    .on_tray_icon_event(|tray, event| {
        if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = event {
            reveal(tray.app_handle());
        }
    })
    .build(app)?;
    show_tray(app.handle());
    Ok(())
}

/// Saves on this PC and puts the window away. Drive may be slow, and by then everything is safe here.
fn put_away(app: &AppHandle) {
    if let Err(why) = app.state::<Store>().save_local() {
        eprintln!("{why}");
    }
    if let Some(window) = app.get_webview_window("main") {
        let _ = window.hide();
    }
}

/// The last things to do before the app quits.
fn leave(app: &AppHandle) {
    put_away(app);
    app.state::<Claude>().sleep();
    app.state::<Store>().finish();
}

fn main() {
    tauri::Builder::default()
        // Two copies would overwrite each other's local file, so a second launch just shows the first.
        .plugin(tauri_plugin_single_instance::init(|app, args, _| {
            if !args.iter().any(|a| a == startup::QUIETLY) {
                reveal(app);
            }
        }))
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_updater::Builder::new().build())
        .setup(|app| {
            let folder = app.path().app_data_dir()?;
            app.manage(Store::open(folder.clone(), Servers::default())?);
            app.manage(Claude::open(&folder));
            add_tray(app)?;
            // Without its icon, a hidden app would be out of reach.
            if !(env::args().any(|a| a == startup::QUIETLY) && startup::is_on(name(app.handle()))) {
                reveal(app.handle());
            }
            Ok(())
        })
        .on_window_event(|window, event| {
            if let WindowEvent::CloseRequested { api, .. } = event {
                let app = window.app_handle();
                if startup::is_on(name(app)) {
                    api.prevent_close(); // the page goes on syncing, out of sight
                    put_away(app);
                    show_tray(app); // Task Manager may have turned it on since the start
                } else {
                    leave(app);
                }
            }
        })
        .invoke_handler(tauri::generate_handler![
            sync,
            put,
            connect,
            disconnect,
            starts_with_windows,
            start_with_windows,
            reveal_window,
            claude_scan,
            claude_folder,
            claude_pick,
            claude_connect,
            claude_disconnect,
            claude_read,
            claude_write,
            claude_remove
        ])
        .build(tauri::generate_context!())
        .expect("Notes could not start")
        .run(|app, event| {
            // Windows shutting down ends the app without closing its window first.
            if let RunEvent::Exit = event {
                put_away(app);
                app.state::<Claude>().sleep();
            }
        });
}
