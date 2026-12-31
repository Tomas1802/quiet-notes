//! Starting with Windows. The registry is the only place that remembers it, so Task Manager's list of startup apps
//! always agrees with the app, and the uninstaller cleans it up.

use std::env;
use std::io;

use windows_registry::{Key, CURRENT_USER};

/// The program and how to start it, one value per app. The uninstaller removes the one with the app's name.
const RUN: &str = r"Software\Microsoft\Windows\CurrentVersion\Run";
/// What was switched off in Task Manager: then the first byte is odd.
const SWITCHES: &str = r"Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\Run";
/// Given to the app when Windows starts it, so it keeps its window closed.
pub const QUIETLY: &str = "--hidden";

pub fn is_on(app: &str) -> bool {
    on_in(CURRENT_USER, app)
}

pub fn set(app: &str, on: bool) -> io::Result<()> {
    Ok(set_in(CURRENT_USER, app, on)?)
}

fn on_in(root: &Key, app: &str) -> bool {
    let listed = root.open(RUN).and_then(|key| key.get_string(app)).is_ok();
    let switched_off = root.open(SWITCHES).and_then(|key| key.get_value(app)).is_ok_and(|v| v.first().is_some_and(|b| b & 1 == 1));
    listed && !switched_off
}

fn set_in(root: &Key, app: &str, on: bool) -> windows_registry::Result<()> {
    let forget = |path: &str| match root.open(path).and_then(|key| key.get_value(app)) {
        Ok(_) => root.create(path)?.remove_value(app),
        Err(_) => Ok(()), // it isn't there
    };
    forget(SWITCHES)?;
    if !on {
        return forget(RUN);
    }
    let program = env::current_exe()?;
    root.create(RUN)?.set_string(app, format!("\"{}\" {QUIETLY}", program.display()))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn follows_the_switch_here_and_in_task_manager() {
        let path = format!(r"Software\quiet-notes-test-{}", std::process::id()); // stands in for the whole registry
        let root = CURRENT_USER.create(&path).unwrap();
        assert!(!on_in(&root, "Notes"));
        set_in(&root, "Notes", false).unwrap(); // already off
        set_in(&root, "Notes", true).unwrap();
        assert!(on_in(&root, "Notes") && !on_in(&root, "Other"));
        let line = root.open(RUN).unwrap().get_string("Notes").unwrap();
        assert!(line.starts_with('"') && line.ends_with(".exe\" --hidden"), "{line}");

        let switches = root.create(SWITCHES).unwrap();
        switches.set_bytes("Notes", windows_registry::Type::Bytes, &[3, 0, 0, 0, 9, 9, 9, 9, 9, 9, 9, 9]).unwrap();
        assert!(!on_in(&root, "Notes"));
        set_in(&root, "Notes", true).unwrap(); // turning it on here counts again
        assert!(on_in(&root, "Notes"));
        set_in(&root, "Notes", false).unwrap();
        assert!(!on_in(&root, "Notes") && root.open(RUN).unwrap().get_string("Notes").is_err());
        CURRENT_USER.remove_tree(&path).unwrap();
    }
}
