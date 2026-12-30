//! Signs in to Google and keeps the notes in one file in that person's Drive.
//! The only permission it asks for reaches files these apps made, nothing else in the Drive.

use std::fs;
use std::io::{self, BufRead, BufReader, Read, Write};
use std::net::{TcpListener, TcpStream};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine};
use reqwest::blocking::{Client, RequestBuilder, Response};
use reqwest::StatusCode;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use tauri::Url;
use windows::core::PCWSTR;
use windows::Win32::Foundation::{LocalFree, HLOCAL};
use windows::Win32::Security::Cryptography::{CryptProtectData, CryptUnprotectData, CRYPTPROTECT_UI_FORBIDDEN, CRYPT_INTEGER_BLOB};

use crate::notes::MAX_BYTES;
use crate::store::lock;

const FILE_NAME: &str = "Quiet Notes.json.gz";
const SCOPE: &str = "https://www.googleapis.com/auth/drive.file";
const CLIENT: &str = "842670421916-1cui1spo3g5agv5g7emki2jg87e05s87.apps.googleusercontent.com";
/// Google wants this from desktop apps, though anyone could find it in the installed app. PKCE is what protects the sign-in.
/// It comes from the build's environment only to keep it out of the repository.
const CLIENT_SECRET: &str = match option_env!("NOTES_GOOGLE_SECRET") {
    Some(secret) => secret,
    None => "",
};
const SIGN_IN_TIME: Duration = Duration::from_secs(5 * 60);
const UNFINISHED: &str = "Google didn't finish the sign-in. Try again.";
const SOON: Duration = Duration::from_secs(60);

#[derive(Debug, PartialEq)]
pub enum Trouble {
    /// Google no longer accepts this sign-in.
    SignedOut,
    Full,
    /// That file was deleted.
    Gone,
    Unreachable,
}

impl Trouble {
    pub fn why(&self) -> String {
        match self {
            Self::SignedOut => "Google signed you out. Sign in again to keep your devices in step. Your notes are safe on this PC.",
            Self::Full => "Your Google Drive is full, so your last changes are only on this PC.",
            Self::Gone | Self::Unreachable => "Can't reach Google Drive. Your notes are safe on this PC and will be saved there when it's back.",
        }
        .to_owned()
    }
}

/// Where Google lives. Tests put a stand-in here.
pub struct Servers {
    pub consent: String,
    pub token: String,
    pub api: String,
}

impl Default for Servers {
    fn default() -> Self {
        Self {
            consent: "https://accounts.google.com/o/oauth2/v2/auth".into(),
            token: "https://oauth2.googleapis.com/token".into(),
            api: "https://www.googleapis.com".into(),
        }
    }
}

#[derive(Clone, Serialize, Deserialize)]
struct Account {
    email: String,
    /// Gets new keys to Drive. Empty once Google stopped accepting it.
    refresh: String,
}

/// A key to Drive that lasts about an hour.
struct Access {
    key: String,
    until: Instant,
    /// Whose key it is: one account's key must never serve another.
    refresh: String,
}

#[derive(Clone, Debug, PartialEq)]
pub struct DriveFile {
    pub id: String,
    /// Changes whenever the content does.
    pub md5: String,
}

impl DriveFile {
    fn from(row: &Value) -> Option<Self> {
        Some(Self { id: row["id"].as_str()?.into(), md5: row["md5Checksum"].as_str().unwrap_or_default().into() })
    }
}

pub struct Google {
    vault: PathBuf,
    servers: Servers,
    http: Client,
    account: Mutex<Option<Account>>,
    access: Mutex<Option<Access>>,
    attempts: AtomicU64,
}

impl Google {
    pub fn open(dir: &Path, servers: Servers) -> Self {
        #[allow(deprecated)] // the same one the updater uses; the other one doubles the build
        let _ = rustls::crypto::ring::default_provider().install_default(); // fails only if the updater already did it
        let vault = dir.join("google.bin");
        let account = fs::read(&vault).ok().and_then(|sealed| unseal(&sealed).ok()).and_then(|json| serde_json::from_slice(&json).ok());
        let http = Client::builder()
            .connect_timeout(Duration::from_secs(10))
            .timeout(Duration::from_secs(30))
            .build()
            .expect("the HTTP client has no settings that can fail");
        Self { vault, servers, http, account: Mutex::new(account), access: Mutex::default(), attempts: AtomicU64::new(0) }
    }

    pub fn email(&self) -> Option<String> {
        lock(&self.account).as_ref().map(|a| a.email.clone())
    }

    /// Only signing in again helps.
    pub fn lapsed(&self) -> bool {
        lock(&self.account).as_ref().is_some_and(|a| a.refresh.is_empty())
    }

    /// Opens Google's page with `browse` and waits for the answer. A newer attempt ends an older one quietly.
    pub fn sign_in(&self, browse: impl FnOnce(&str)) -> Result<(), String> {
        let attempt = self.attempts.fetch_add(1, Ordering::SeqCst) + 1;
        let local = |e: io::Error| format!("Couldn't start signing in: {e}");
        let door = TcpListener::bind("127.0.0.1:0").map_err(local)?;
        door.set_nonblocking(true).map_err(local)?;
        let redirect = format!("http://127.0.0.1:{}", door.local_addr().map_err(local)?.port());
        let (verifier, state) = (random()?, random()?);
        let challenge = URL_SAFE_NO_PAD.encode(Sha256::digest(&verifier));
        let page = Url::parse_with_params(&self.servers.consent, [
            ("client_id", CLIENT),
            ("redirect_uri", &redirect),
            ("response_type", "code"),
            ("scope", SCOPE),
            ("code_challenge", &challenge),
            ("code_challenge_method", "S256"),
            ("state", &state),
            ("prompt", "select_account"),
        ])
        .map_err(|e| e.to_string())?;
        browse(page.as_str());

        let start = Instant::now();
        let code = loop {
            if self.attempts.load(Ordering::SeqCst) != attempt {
                return Ok(());
            }
            if start.elapsed() > SIGN_IN_TIME {
                return Err("Signing in wasn't finished in the browser. Try again.".into());
            }
            match door.accept() {
                Ok((visitor, _)) => {
                    if let Some(answer) = hear(visitor, &state) {
                        break answer.ok_or("Google's page was closed without giving access. Try again and choose Continue.")?;
                    }
                }
                Err(e) if e.kind() == io::ErrorKind::WouldBlock => std::thread::sleep(Duration::from_millis(100)),
                Err(e) => return Err(local(e)),
            }
        };

        let answer = self
            .grant(&[("grant_type", "authorization_code"), ("code", &code), ("code_verifier", &verifier), ("redirect_uri", &redirect)])
            .map_err(|_| UNFINISHED)?;
        if !answer["scope"].as_str().unwrap_or_default().split(' ').any(|s| s == SCOPE) {
            return Err("Notes needs the Google Drive permission to share your notes. Try again and leave it checked.".into());
        }
        let refresh = answer["refresh_token"].as_str().ok_or(UNFINISHED)?.to_owned();
        let access = self.keep(&answer, &refresh).map_err(|_| UNFINISHED)?;
        let about = format!("{}/drive/v3/about?fields=user(emailAddress)", self.servers.api);
        let about = self.http.get(about).bearer_auth(access).send().and_then(Response::error_for_status).and_then(|r| r.json::<Value>());
        let email = about.map_err(|_| UNFINISHED)?["user"]["emailAddress"].as_str().unwrap_or("your Google account").to_owned();
        if self.attempts.load(Ordering::SeqCst) != attempt {
            return Ok(());
        }
        self.remember(Account { email, refresh }).map_err(|e| format!("Couldn't remember the sign-in on this PC: {e}"))
    }

    fn remember(&self, account: Account) -> io::Result<()> {
        fs::write(&self.vault, seal(&serde_json::to_vec(&account)?)?)?;
        *lock(&self.account) = Some(account);
        Ok(())
    }

    /// Only forgets the account here. Taking back the permission would sign out the phone too.
    pub fn sign_out(&self) {
        self.attempts.fetch_add(1, Ordering::SeqCst);
        *lock(&self.account) = None;
        *lock(&self.access) = None;
        let _ = fs::remove_file(&self.vault); // already gone is fine
    }

    /// The oldest notes file, so two devices that each made one end up sharing it.
    /// `known` is one this app just used, in case Drive's search doesn't show it yet.
    pub fn find(&self, known: Option<&str>) -> Result<Option<DriveFile>, Trouble> {
        let search = Url::parse_with_params(&format!("{}/drive/v3/files", self.servers.api), [
            ("q", "trashed = false and 'me' in owners"),
            ("orderBy", "createdTime"),
            ("pageSize", "1"),
            ("fields", "files(id,md5Checksum)"),
        ])
        .map_err(|_| Trouble::Unreachable)?;
        let found = json_of(self.send(self.http.get(search))?)?;
        if let Some(file) = DriveFile::from(&found["files"][0]) {
            return Ok(Some(file));
        }
        let Some(id) = known else { return Ok(None) };
        let row = match self.send(self.http.get(format!("{}?fields=id,md5Checksum,trashed", self.file(id)))) {
            Ok(answer) => json_of(answer)?,
            Err(Trouble::Gone) => return Ok(None),
            Err(other) => return Err(other),
        };
        Ok(DriveFile::from(&row).filter(|_| row["trashed"] != true))
    }

    pub fn read(&self, id: &str) -> Result<Vec<u8>, Trouble> {
        let mut bytes = Vec::new();
        let answer = self.send(self.http.get(format!("{}?alt=media", self.file(id))))?;
        answer.take(MAX_BYTES).read_to_end(&mut bytes).map_err(|_| Trouble::Unreachable)?;
        Ok(bytes)
    }

    /// An empty file, which counts as no notes. If the first write fails, the next sync fills it.
    pub fn create(&self) -> Result<DriveFile, Trouble> {
        let about = json!({ "name": FILE_NAME, "mimeType": "application/gzip" });
        let row = json_of(self.send(self.http.post(format!("{}/drive/v3/files", self.servers.api)).json(&about))?)?;
        DriveFile::from(&row).ok_or(Trouble::Unreachable)
    }

    pub fn write(&self, id: &str, bytes: Vec<u8>) -> Result<DriveFile, Trouble> {
        let address = format!("{}/upload/drive/v3/files/{id}?uploadType=media&fields=id,md5Checksum", self.servers.api);
        let row = json_of(self.send(self.http.patch(address).header("Content-Type", "application/gzip").body(bytes))?)?;
        DriveFile::from(&row).ok_or(Trouble::Unreachable)
    }

    fn file(&self, id: &str) -> String {
        format!("{}/drive/v3/files/{id}", self.servers.api)
    }
    fn send(&self, request: RequestBuilder) -> Result<Response, Trouble> {
        let answer = request.bearer_auth(self.key()?).send().map_err(unreachable)?;
        match answer.status() {
            s if s.is_success() => Ok(answer),
            StatusCode::NOT_FOUND => Err(Trouble::Gone),
            StatusCode::UNAUTHORIZED => {
                *lock(&self.access) = None; // the next sync asks for a new key
                Err(Trouble::Unreachable)
            }
            s => {
                let why = answer.text().unwrap_or_default();
                eprintln!("Google Drive answered {s}: {why}");
                Err(if why.contains("storageQuotaExceeded") { Trouble::Full } else { Trouble::Unreachable })
            }
        }
    }

    fn key(&self) -> Result<String, Trouble> {
        let Account { email, refresh } = lock(&self.account).clone().filter(|a| !a.refresh.is_empty()).ok_or(Trouble::SignedOut)?;
        if let Some(access) = lock(&self.access).as_ref().filter(|a| a.refresh == refresh && Instant::now() < a.until) {
            return Ok(access.key.clone());
        }
        match self.grant(&[("grant_type", "refresh_token"), ("refresh_token", &refresh)]) {
            Ok(answer) => self.keep(&answer, &refresh),
            Err(Trouble::SignedOut) => {
                let current = lock(&self.account).as_ref().is_some_and(|a| a.refresh == refresh); // or they just signed in again
                if !current {
                    return Err(Trouble::Unreachable);
                }
                if let Err(e) = self.remember(Account { email, refresh: String::new() }) {
                    eprintln!("Couldn't note that the sign-in ended: {e}"); // Google says so again next time
                }
                Err(Trouble::SignedOut)
            }
            Err(other) => Err(other),
        }
    }

    fn keep(&self, answer: &Value, refresh: &str) -> Result<String, Trouble> {
        let key = answer["access_token"].as_str().ok_or(Trouble::Unreachable)?.to_owned();
        let life = Duration::from_secs(answer["expires_in"].as_u64().unwrap_or(0)).saturating_sub(SOON);
        *lock(&self.access) = Some(Access { key: key.clone(), until: Instant::now() + life, refresh: refresh.to_owned() });
        Ok(key)
    }

    fn grant(&self, ask: &[(&str, &str)]) -> Result<Value, Trouble> {
        let answer = self.http.post(&self.servers.token).form(&[&[("client_id", CLIENT), ("client_secret", CLIENT_SECRET)], ask].concat()).send().map_err(unreachable)?;
        let ok = answer.status().is_success();
        let answer = json_of(answer)?;
        match answer["error"].as_str() {
            None if ok => Ok(answer),
            Some("invalid_grant") => Err(Trouble::SignedOut),
            error => {
                eprintln!("Google refused a key: {error:?} {}", answer["error_description"]);
                Err(Trouble::Unreachable)
            }
        }
    }
}

fn unreachable(e: reqwest::Error) -> Trouble {
    eprintln!("Google Drive: {}", e.without_url());
    Trouble::Unreachable
}

fn json_of(answer: Response) -> Result<Value, Trouble> {
    answer.json().map_err(unreachable)
}

/// Reads one visit from the browser. None if it isn't Google's answer; Some(None) if the person said no.
fn hear(visitor: TcpStream, state: &str) -> Option<Option<String>> {
    // The browser may open a connection it never uses, so don't wait on one for long.
    visitor.set_nonblocking(false).ok()?;
    visitor.set_read_timeout(Some(Duration::from_secs(2))).ok()?;
    let mut line = String::new();
    BufReader::new((&visitor).take(8 * 1024)).read_line(&mut line).ok()?;
    let address = Url::parse("http://127.0.0.1").ok()?.join(line.split(' ').nth(1)?).ok()?;
    let part = |name: &str| address.query_pairs().find(|(key, _)| key == name).map(|(_, value)| value.into_owned());
    let ours = part("state").as_deref() == Some(state);
    let (status, text) = if ours { ("200 OK", "Go back to Notes. You can close this tab.") } else { ("404 Not Found", "Nothing here.") };
    let page = format!("<!doctype html><meta charset=utf-8><title>Notes</title><body style=\"font:20px system-ui;margin:20vh auto;width:fit-content;color-scheme:light dark\">{text}");
    let _ = write!(&visitor, "HTTP/1.1 {status}\r\nContent-Type: text/html\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{page}", page.len());
    ours.then(|| part("code"))
}

fn random() -> Result<String, String> {
    let mut bytes = [0; 32];
    getrandom::fill(&mut bytes).map_err(|e| e.to_string())?;
    Ok(URL_SAFE_NO_PAD.encode(bytes))
}

/// Locks bytes to this Windows account, so a copy of the file is useless to anyone else.
fn seal(plain: &[u8]) -> windows::core::Result<Vec<u8>> {
    // SAFETY: Windows only reads `input`, and fills `output` when it succeeds.
    crypt(plain, |input, output| unsafe { CryptProtectData(input, PCWSTR::null(), None, None, None, CRYPTPROTECT_UI_FORBIDDEN, output) })
}

fn unseal(sealed: &[u8]) -> windows::core::Result<Vec<u8>> {
    // SAFETY: as in `seal`.
    crypt(sealed, |input, output| unsafe { CryptUnprotectData(input, None, None, None, None, CRYPTPROTECT_UI_FORBIDDEN, output) })
}

type Blob = CRYPT_INTEGER_BLOB;
fn crypt(bytes: &[u8], run: impl FnOnce(*const Blob, *mut Blob) -> windows::core::Result<()>) -> windows::core::Result<Vec<u8>> {
    let input = Blob { cbData: bytes.len() as u32, pbData: bytes.as_ptr().cast_mut() };
    let mut output = Blob::default();
    run(&input, &mut output)?;
    // SAFETY: on success `output` is a buffer of that length, which is ours to free.
    unsafe {
        let copy = std::slice::from_raw_parts(output.pbData, output.cbData as usize).to_vec();
        LocalFree(Some(HLOCAL(output.pbData.cast())));
        Ok(copy)
    }
}
