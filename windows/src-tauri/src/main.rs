#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod claude;
#[cfg(test)]
mod fake_drive;
mod google;
mod notes;
mod store;

use std::collections::HashMap;
use std::path::PathBuf;

use claude::{Claude, Files, Scan};
use google::Servers;
use notes::Note;
use store::{Snapshot, Store};
use tauri::{AppHandle, Manager, State, WindowEvent};
use tauri_plugin_dialog::DialogExt;
use windows::core::{w, HSTRING};
use windows::Win32::UI::{Shell::ShellExecuteW, WindowsAndMessaging::SW_SHOWNORMAL};

/// Runs away from the window's thread, so a slow Drive never freezes the app.
async fn aside<T: Send + 'static>(app: AppHandle, work: impl FnOnce(&Store) -> T + Send + 'static) -> Result<T, String> {
    tauri::async_runtime::spawn_blocking(move || work(&app.state::<Store>())).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn sync(app: AppHandle) -> Result<Snapshot, String> {
    aside(app, Store::sync).await
}

#[tauri::command]
fn put(store: State<'_, Store>, note: Note) {
    store.put(note);
}

/// Signs in to Google in the person's own browser, and comes back once that's done.
#[tauri::command]
async fn connect(app: AppHandle) -> Result<Snapshot, String> {
    let now = aside(app.clone(), |store| store.sign_in(browse).map(|_| store.sync())).await??;
    if let Some(window) = app.get_webview_window("main") {
        let _ = window.unminimize();
        let _ = window.set_focus();
    }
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

fn main() {
    tauri::Builder::default()
        // Two copies would overwrite each other's local file, so a second launch just shows the first.
        .plugin(tauri_plugin_single_instance::init(|app, _, _| {
            if let Some(window) = app.get_webview_window("main") {
                let _ = window.unminimize();
                let _ = window.set_focus();
            }
        }))
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_updater::Builder::new().build())
        .setup(|app| {
            let folder = app.path().app_data_dir()?;
            app.manage(Store::open(folder.clone(), Servers::default())?);
            app.manage(Claude::open(&folder));
            Ok(())
        })
        .on_window_event(|window, event| {
            if let WindowEvent::CloseRequested { .. } = event {
                let store = window.state::<Store>();
                if let Err(why) = store.save_local() {
                    eprintln!("{why}");
                }
                let _ = window.hide(); // Drive may be slow; everything is already safe on this PC
                window.state::<Claude>().sleep();
                store.finish();
            }
        })
        .invoke_handler(tauri::generate_handler![
            sync,
            put,
            connect,
            disconnect,
            claude_scan,
            claude_folder,
            claude_pick,
            claude_connect,
            claude_disconnect,
            claude_read,
            claude_write,
            claude_remove
        ])
        .run(tauri::generate_context!())
        .expect("Notes could not start");
}
