#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod claude;
mod notes;
mod store;

use std::collections::HashMap;
use std::path::PathBuf;

use claude::{Claude, Files, Scan};
use notes::Note;
use store::{drive_folder, Snapshot, Store, FILE_NAME};
use tauri::{AppHandle, Manager, State, WindowEvent};
use tauri_plugin_dialog::DialogExt;

/// Async commands run off the window's thread, so a slow Drive never freezes the app.
#[tauri::command]
async fn sync(store: State<'_, Store>) -> Result<Snapshot, String> {
    Ok(store.sync())
}

#[tauri::command]
fn put(store: State<'_, Store>, note: Note) {
    store.put(note);
}

/// `how` is "found" (the file already in Drive), "create" or "open".
#[tauri::command]
async fn connect(app: AppHandle, store: State<'_, Store>, how: String) -> Result<Snapshot, String> {
    let folder = drive_folder();
    let mut dialog = app.dialog().file().set_file_name(FILE_NAME);
    if let Some(folder) = &folder {
        dialog = dialog.set_directory(folder);
    }
    let picked: Option<PathBuf> = match how.as_str() {
        "found" => folder.map(|f| f.join(FILE_NAME)).filter(|f| f.exists()),
        "create" => dialog.add_filter("Notes", &["gz"]).blocking_save_file().and_then(|p| p.into_path().ok()),
        _ => dialog.add_filter("Notes", &["gz"]).blocking_pick_file().and_then(|p| p.into_path().ok()),
    };
    if let Some(path) = picked {
        store.connect(&path)?;
    }
    Ok(store.sync())
}

#[tauri::command]
async fn disconnect(store: State<'_, Store>) -> Result<Snapshot, String> {
    store.disconnect();
    Ok(store.sync())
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
            app.manage(Store::open(folder.clone())?);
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
                store.sync();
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
