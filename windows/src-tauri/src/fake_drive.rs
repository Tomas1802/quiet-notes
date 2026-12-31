//! A stand-in for Google in the tests: a tiny web server that signs anyone in and keeps files in memory.

use std::collections::hash_map::DefaultHasher;
use std::hash::{Hash, Hasher};
use std::io::{BufRead, BufReader, Read, Write};
use std::net::{TcpListener, TcpStream};
use std::sync::{Arc, Mutex};

use serde_json::{json, Value};
use tauri::Url;

use crate::google::Servers;
use crate::store::lock;

#[derive(Default)]
struct State {
    files: Vec<Vec<u8>>,
    shown: Option<usize>,
    transfers: usize,
    fails: Option<u16>,
    withdrawn: bool,
    uploads: Uploads,
}

#[derive(Clone, Copy, Default, PartialEq)]
pub enum Uploads {
    #[default]
    Work,
    Fail,
    /// They arrive, but the connection breaks before the answer.
    LoseAnswers,
}

pub struct FakeDrive {
    address: String,
    state: Arc<Mutex<State>>,
}

impl FakeDrive {
    pub fn start() -> Self {
        let door = TcpListener::bind("127.0.0.1:0").unwrap();
        let address = format!("http://{}", door.local_addr().unwrap());
        let state = Arc::new(Mutex::new(State::default()));
        let shared = state.clone();
        std::thread::spawn(move || door.incoming().for_each(|visitor| serve(visitor.unwrap(), &shared)));
        Self { address, state }
    }

    pub fn servers(&self) -> Servers {
        Servers { consent: format!("{}/consent", self.address), token: format!("{}/token", self.address), api: self.address.clone() }
    }

    /// What the browser does after the person chose an account.
    pub fn agree(&self, page: &str) {
        self.visit(page, "code=good");
    }

    pub fn visit(&self, page: &str, answer: &str) {
        let page = Url::parse(page).unwrap();
        let part = |name: &str| page.query_pairs().find(|(k, _)| k == name).unwrap().1.into_owned();
        let address = format!("{}/?state={}&{answer}", part("redirect_uri"), part("state"));
        std::thread::spawn(move || reqwest::blocking::get(address));
    }

    pub fn files(&self) -> Vec<Vec<u8>> {
        lock(&self.state).files.clone()
    }

    pub fn add(&self, bytes: &[u8]) {
        lock(&self.state).files.push(bytes.to_vec());
    }

    pub fn delete_all(&self) {
        lock(&self.state).files.clear();
    }

    /// Downloads and uploads so far.
    pub fn transfers(&self) -> usize {
        lock(&self.state).transfers
    }

    /// Searches keep showing only the files there are now.
    pub fn hide_new_files(&self, hide: bool) {
        let mut state = lock(&self.state);
        state.shown = hide.then_some(state.files.len());
    }

    pub fn fail_with(&self, status: u16) {
        lock(&self.state).fails = Some(status);
    }

    pub fn set_uploads(&self, uploads: Uploads) {
        lock(&self.state).uploads = uploads;
    }

    pub fn withdraw(&self) {
        lock(&self.state).withdrawn = true;
    }
}

fn row(state: &State, id: usize) -> Value {
    let mut hasher = DefaultHasher::new();
    state.files[id].hash(&mut hasher);
    json!({ "id": id.to_string(), "md5Checksum": hasher.finish().to_string(), "trashed": false })
}

fn serve(visitor: TcpStream, state: &Mutex<State>) {
    let mut reader = BufReader::new(&visitor);
    let (mut first, mut length, mut key) = (String::new(), 0, false);
    reader.read_line(&mut first).unwrap();
    loop {
        let mut line = String::new();
        reader.read_line(&mut line).unwrap();
        let line = line.trim().to_ascii_lowercase();
        if line.is_empty() {
            break;
        }
        length = line.strip_prefix("content-length: ").map_or(length, |n| n.parse().unwrap());
        key |= line == "authorization: bearer key";
    }
    let mut body = vec![0; length];
    reader.read_exact(&mut body).unwrap();
    let mut words = first.split(' ');
    let (method, address) = (words.next().unwrap(), words.next().unwrap());
    let (status, answer) = respond(&mut lock(state), method, address, body, key);
    let _ = write!(&visitor, "HTTP/1.1 {status} X\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", answer.len());
    let _ = (&visitor).write_all(&answer);
}

fn respond(state: &mut State, method: &str, address: &str, body: Vec<u8>, key: bool) -> (u16, Vec<u8>) {
    let (path, query) = address.split_once('?').unwrap_or((address, ""));
    let good = |value: Value| (200, value.to_string().into_bytes());
    if path == "/token" {
        return if state.withdrawn {
            (400, json!({ "error": "invalid_grant" }).to_string().into_bytes())
        } else {
            let scope = "https://www.googleapis.com/auth/drive.file";
            good(json!({ "access_token": "key", "expires_in": 3600, "refresh_token": "refresh-1", "scope": scope }))
        };
    }
    if let Some(status) = state.fails {
        return (status, b"{}".to_vec());
    }
    if !key {
        return (401, b"{}".to_vec());
    }
    let id = path.rsplit('/').next().and_then(|id| id.parse::<usize>().ok());
    match (method, id) {
        (_, Some(id)) if id >= state.files.len() => (404, b"{}".to_vec()),
        ("GET", Some(id)) if query == "alt=media" => {
            state.transfers += 1;
            (200, state.files[id].clone())
        }
        ("GET", Some(id)) => good(row(state, id)),
        ("PATCH", Some(id)) => {
            state.transfers += 1;
            if state.uploads != Uploads::Fail {
                state.files[id] = body;
            }
            if state.uploads == Uploads::Work { good(row(state, id)) } else { (503, b"{}".to_vec()) }
        }
        ("POST", None) => {
            state.files.push(Vec::new());
            good(row(state, state.files.len() - 1))
        }
        _ if path.ends_with("/about") => good(json!({ "user": { "emailAddress": "ana@example.com" } })),
        _ => {
            let shown = state.shown.unwrap_or(state.files.len()).min(1);
            good(json!({ "files": (0..shown).map(|id| row(state, id)).collect::<Vec<_>>() }))
        }
    }
}
