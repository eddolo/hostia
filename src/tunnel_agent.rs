//! Own a single disposable provider process. The caller owns the loopback
//! guest listener, its authorization policy and expiry.
use crate::Failure;
use axum::http::StatusCode;
use std::{
    env, fs,
    io::{self, Read, Write},
    path::{Path, PathBuf},
    process::{Child, Command, Stdio},
    time::Duration,
};
use zeroize::Zeroizing;

const START_FAILED: Failure = (
    StatusCode::SERVICE_UNAVAILABLE,
    "Could not start the tunnel provider. Check its installation and whether this hub allows background tools.",
);
const NGROK_AUTH: Failure = (
    StatusCode::PRECONDITION_FAILED,
    "Configure the ngrok agent with ngrok config add-authtoken on this host, then try again.",
);

#[derive(Clone, Copy, PartialEq, Eq)]
enum Provider {
    Cloudflare,
    Ngrok,
}

fn provider(name: &str) -> Option<Provider> {
    match name {
        "cloudflare" => Some(Provider::Cloudflare),
        "ngrok" => Some(Provider::Ngrok),
        _ => None,
    }
}

fn candidate(dir: &Path, name: &str, cwd: &Path) -> Option<PathBuf> {
    if !dir.is_absolute() {
        return None;
    }
    #[cfg(windows)]
    if !matches!(dir.components().next(), Some(std::path::Component::Prefix(p)) if matches!(p.kind(),std::path::Prefix::Disk(_)|std::path::Prefix::VerbatimDisk(_))) {
        return None;
    }
    let dir = dir.canonicalize().ok()?;
    if dir == cwd {
        return None;
    }
    let path = dir.join(name).canonicalize().ok()?;
    let parent = path.parent()?;
    let meta = path.metadata().ok()?;
    if parent == cwd || !meta.is_file() {
        return None;
    }
    #[cfg(windows)]
    if !matches!(path.components().next(), Some(std::path::Component::Prefix(p)) if matches!(p.kind(),std::path::Prefix::Disk(_)|std::path::Prefix::VerbatimDisk(_)))
        || !path.extension()?.eq_ignore_ascii_case("exe")
    {
        return None;
    }
    #[cfg(unix)]
    {
        use std::os::unix::fs::MetadataExt;
        if meta.mode() & 0o111 == 0
            || (meta.mode() | dir.metadata().ok()?.mode() | parent.metadata().ok()?.mode()) & 0o002 != 0
        {
            return None;
        }
    }
    Some(path)
}

fn executable(kind: Provider) -> Option<PathBuf> {
    let name = match kind {
        Provider::Cloudflare => "cloudflared",
        Provider::Ngrok => "ngrok",
    };
    let file = format!("{name}{}", env::consts::EXE_SUFFIX);
    let cwd = env::current_dir().ok()?.canonicalize().ok()?;
    let mut dirs = Vec::<PathBuf>::new();
    #[cfg(windows)]
    {
        if kind == Provider::Cloudflare && let Some(root) = env::var_os("LOCALAPPDATA") {
            dirs.push(PathBuf::from(root).join("HostiaTools"));
        }
        for root in ["ProgramFiles", "ProgramFiles(x86)"].into_iter().filter_map(env::var_os) {
            dirs.push(PathBuf::from(root).join(name));
        }
    }
    #[cfg(unix)]
    dirs.extend(["/opt/homebrew/bin", "/usr/local/bin", "/usr/bin", "/snap/bin"].map(PathBuf::from));
    if let Some(path) = env::var_os("PATH") {
        dirs.extend(env::split_paths(&path));
    }
    dirs.iter().find_map(|d| candidate(d, &file, &cwd))
}

pub fn installed(name: &str) -> bool {
    provider(name).and_then(executable).is_some()
}

fn ngrok_config() -> Option<PathBuf> {
    #[cfg(windows)]
    let base = PathBuf::from(env::var_os("LOCALAPPDATA")?);
    #[cfg(target_os = "macos")]
    let base = PathBuf::from(env::var_os("HOME")?).join("Library/Application Support");
    #[cfg(not(any(windows, target_os = "macos")))]
    let base = env::var_os("XDG_CONFIG_HOME")
        .map(PathBuf::from)
        .filter(|p|p.is_absolute())
        .or_else(||env::var_os("HOME").map(|p|PathBuf::from(p).join(".config")))?;
    base.is_absolute().then(||base.join("ngrok/ngrok.yml"))
}

// Recognize only the plain token scalars written by ngrok config add-authtoken
// in v2 and v3 files. Never load endpoints, proxies, CA overrides or other
// settings from that file. Custom layouts can use NGROK_AUTHTOKEN.
fn configured_token(text: &str) -> Option<&str> {
    let mut in_agent = false;
    let mut found = None;
    for line in text.lines() {
        let line = line.split('#').next()?.trim_end();
        if line.is_empty() {
            continue;
        }
        let key = line.trim_start();
        if key == line {
            in_agent = key == "agent:";
        } else if !in_agent {
            continue;
        }
        if let Some(value) = key.strip_prefix("authtoken:") {
            let value = value.trim().trim_matches(['\'', '"']);
            if found.is_some() || value.is_empty() || value.len() > 1024 ||
                !value.bytes().all(|b| b.is_ascii_alphanumeric() || b"-_.".contains(&b)) {
                return None;
            }
            found = Some(value);
        }
    }
    found
}

fn authenticate_ngrok(cmd: &mut Command) -> Result<(), Failure> {
    if let Some(value) = env::var_os("NGROK_AUTHTOKEN").filter(|t| !t.is_empty()) {
        cmd.env("NGROK_AUTHTOKEN", value);
        return Ok(());
    }
    let path = ngrok_config().filter(|p|p.is_file()).ok_or(NGROK_AUTH)?;
    let mut text = Zeroizing::new(String::new());
    fs::File::open(path)
        .and_then(|f|f.take(65537).read_to_string(&mut text))
        .ok().filter(|&n| n <= 65536).ok_or(NGROK_AUTH)?;
    cmd.env("NGROK_AUTHTOKEN", configured_token(&text).ok_or(NGROK_AUTH)?);
    Ok(())
}

// Non-secret, disposable config. An explicit config also keeps cloudflared
// from loading any user/system ingress rules or named tunnel credentials.
struct Config(PathBuf);
impl Config {
    fn create(kind: Provider) -> io::Result<Self> {
        let path = env::temp_dir().join(format!("hostia-tunnel-{:032x}.yml", rand::random::<u128>()));
        if !path.is_absolute() || path.to_string_lossy().contains(',') {
            return Err(io::ErrorKind::InvalidInput.into());
        }
        let mut opts = fs::OpenOptions::new();
        opts.write(true).create_new(true);
        #[cfg(unix)]
        {
            use std::os::unix::fs::OpenOptionsExt;
            opts.mode(0o600);
        }
        let mut file = opts.open(&path)?;
        let config = Self(path);
        let contents = match kind {
            Provider::Cloudflare => "{}\n",
            Provider::Ngrok => "version: \"2\"\nweb_addr: false\nremote_management: false\nupdate_check: false\n",
        };
        file.write_all(contents.as_bytes())?;
        Ok(config)
    }
}
impl Drop for Config {
    fn drop(&mut self) {
        let _ = fs::remove_file(&self.0);
    }
}

fn command(kind: Provider, path: &Path, config: &Path, origin: &str) -> Result<Command, Failure> {
    let mut cmd = Command::new(path);
    cmd.env_clear().stdin(Stdio::null()).current_dir(path.parent().ok_or(START_FAILED)?);
    for key in ["SystemRoot", "WINDIR", "TEMP", "TMP", "TMPDIR", "HOME", "USERPROFILE", "LOCALAPPDATA", "LANG"] {
        if let Some(val) = env::var_os(key) {
            cmd.env(key, val);
        }
    }
    match kind {
        Provider::Cloudflare => {
            cmd.args(["tunnel", "--config"]).arg(config)
                .args(["--no-autoupdate", "--metrics", "127.0.0.1:0", "--url", origin]);
        }
        Provider::Ngrok => {
            authenticate_ngrok(&mut cmd)?;
            cmd.args(["http", "--config"]).arg(config)
                .args(["--inspect=false", "--log=stdout", "--log-format=logfmt", "--log-level=info", origin]);
        }
    }
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        cmd.creation_flags(windows_sys::Win32::System::Threading::CREATE_NO_WINDOW);
    }
    #[cfg(target_os="linux")]
    {
        use std::os::unix::process::CommandExt;
        let parent = std::process::id();
        // Only async-signal-safe system calls between fork and exec.
        unsafe {
            cmd.pre_exec(move || {
                if libc::prctl(libc::PR_SET_PDEATHSIG, libc::SIGKILL) != 0 {
                    return Err(io::Error::last_os_error());
                }
                if libc::getppid() as u32 != parent {
                    return Err(io::ErrorKind::Interrupted.into());
                }
                Ok(())
            });
        }
    }
    Ok(cmd)
}

pub struct Agent {
    child: Child,
    #[cfg(windows)]
    job: Option<std::os::windows::io::OwnedHandle>,
}

impl Agent {
    pub fn alive(&mut self) -> bool {
        matches!(self.child.try_wait(), Ok(None))
    }

    #[cfg(windows)]
    fn bind_to_host(&mut self) -> Result<(), Failure> {
        use std::os::windows::io::{AsRawHandle, FromRawHandle, OwnedHandle};
        use windows_sys::Win32::System::JobObjects::*;
        let mut limits = JOBOBJECT_EXTENDED_LIMIT_INFORMATION::default();
        limits.BasicLimitInformation.LimitFlags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE;
        // The unnamed, non-inheritable job handle belongs only to this Agent.
        unsafe {
            let raw = CreateJobObjectW(std::ptr::null(), std::ptr::null());
            if raw.is_null() {
                return Err(START_FAILED);
            }
            let job = OwnedHandle::from_raw_handle(raw);
            if SetInformationJobObject(
                raw, JobObjectExtendedLimitInformation,
                (&limits as *const JOBOBJECT_EXTENDED_LIMIT_INFORMATION).cast(),
                size_of_val(&limits) as u32,
            ) == 0 || AssignProcessToJobObject(raw, self.child.as_raw_handle()) == 0 {
                return Err(START_FAILED);
            }
            self.job = Some(job);
        }
        Ok(())
    }
}

impl Drop for Agent {
    fn drop(&mut self) {
        #[cfg(windows)]
        drop(self.job.take());
        let _ = self.child.kill();
        let _ = self.child.wait();
    }
}

fn hostname(kind: Provider, url: &str) -> Option<String> {
    let host = url.strip_prefix("https://")?;
    let host = host.strip_suffix('/').unwrap_or(host);
    let (label, domain) = host.split_once('.')?;
    let allowed = match kind {
        Provider::Cloudflare => domain == "trycloudflare.com",
        Provider::Ngrok => matches!(domain, "ngrok-free.app" | "ngrok-free.dev" | "ngrok.app" | "ngrok.dev"),
    };
    (allowed && (1..=63).contains(&label.len()) &&
        !label.starts_with('-') && !label.ends_with('-') &&
        label.bytes().all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-'))
        .then(||host.to_owned())
}

#[derive(Default)]
struct Startup {
    host: Option<String>,
    connected: bool,
}

impl Startup {
    fn parse(&mut self, kind: Provider, origin: &str, line: &str) -> Option<String> {
        match kind {
            Provider::Cloudflare => {
                // The quick URL is printed in a box before edge registration.
                if let Some((_, text)) = line.split_once('|')
                    && let Some(url) = text.trim_end().strip_suffix('|')
                    && self.host.is_none()
                {
                    self.host = hostname(kind, url.trim());
                }
                if line.contains("Registered tunnel connection") {
                    self.connected = true;
                }
                if self.connected { self.host.take() } else { None }
            }
            Provider::Ngrok => {
                let (_, fields) = line.split_once("msg=\"started tunnel\" ")?;
                let field = |prefix: &str| fields.split_ascii_whitespace()
                    .find_map(|s|s.strip_prefix(prefix)).map(|s|s.trim_matches('"'));
                let addr = field("addr=")?;
                if addr.strip_suffix('/').unwrap_or(addr) != origin {
                    return None;
                }
                hostname(kind, field("url=")?)
            }
        }
    }
}

// One pipe, one bounded reader and one result. Discard oversized lines in
// full. After startup, drain without retaining, printing or forwarding logs.
fn monitor(mut pipe: impl Read, kind: Provider, origin: &str, tx: tokio::sync::oneshot::Sender<String>) {
    let mut startup = Startup::default();
    let mut bytes = [0u8; 4096];
    let mut line = Vec::with_capacity(8192);
    let mut overflow = false;
    loop {
        let n = match pipe.read(&mut bytes) {
            Err(e) if e.kind()==io::ErrorKind::Interrupted => continue,
            Err(_) | Ok(0) => return,
            Ok(n) => n,
        };
        for &b in &bytes[..n] {
            if b == b'\n' {
                if !overflow && let Ok(s) = std::str::from_utf8(&line)
                    && let Some(host) = startup.parse(kind, origin, s)
                {
                    let _ = tx.send(host);
                    let _ = io::copy(&mut pipe, &mut io::sink());
                    return;
                }
                overflow = false;
                line.clear();
            } else if line.len() < 8192 {
                line.push(b);
            } else {
                overflow = true;
            }
        }
    }
}

pub async fn launch(name: &str, port: u16) -> Result<(Agent, String), Failure> {
    let kind = provider(name).ok_or((StatusCode::BAD_REQUEST, "Unknown tunnel provider."))?;
    if port < 1024 || (47831..=47834).contains(&port) {
        return Err((StatusCode::BAD_REQUEST, "A dedicated guest listener is required."));
    }
    let exe = executable(kind).ok_or((StatusCode::SERVICE_UNAVAILABLE, "Install the selected tunnel provider on the host first."))?;
    let config = Config::create(kind).map_err(|_|START_FAILED)?;
    let origin = format!("http://127.0.0.1:{port}");
    let mut cmd = command(kind, &exe, &config.0, &origin)?;
    let (pipe, output) = io::pipe().map_err(|_|START_FAILED)?;
    cmd.stdout(output.try_clone().map_err(|_|START_FAILED)?).stderr(output);
    let mut agent = Agent {
        child: cmd.spawn().map_err(|_|START_FAILED)?,
        #[cfg(windows)]
        job: None,
    };
    drop(cmd);
    #[cfg(windows)]
    agent.bind_to_host()?;
    let (tx, rx) = tokio::sync::oneshot::channel();
    std::thread::Builder::new().name("tunnel-output".into())
        .spawn(move||monitor(pipe,kind,&origin,tx)).map_err(|_|START_FAILED)?;
    let failure = match kind {
        Provider::Cloudflare => (StatusCode::BAD_GATEWAY, "Cloudflare could not connect. Check your internet connection and cloudflared version."),
        Provider::Ngrok => (StatusCode::BAD_GATEWAY, "ngrok could not connect. Check your agent version, authtoken and account limits."),
    };
    let host = tokio::time::timeout(Duration::from_secs(35),rx).await
        .map_err(|_|(StatusCode::GATEWAY_TIMEOUT,"The tunnel provider did not connect in time. Try again."))?
        .map_err(|_|failure)?;
    if !agent.alive() {
        return Err(failure);
    }
    Ok((agent,host))
}

#[cfg(test)]
mod tests {
    use super::*;
    use Provider::*;

    const ORIGIN: &str = "http://127.0.0.1:61001";
    const CF: &str = "2026-01-01T00:00:00Z INF |  https://quiet-hill.trycloudflare.com  |\r";
    const EDGE: &str = "2026-01-01T00:00:01Z INF Registered tunnel connection connIndex=0";
    const NG: &str = "lvl=info msg=\"started tunnel\" obj=tunnels name=command_line addr=http://127.0.0.1:61001 url=https://quiet-hill.ngrok-free.dev/";

    #[test]
    fn quick_url_and_registration_are_both_required() {
        for events in [[CF, CF, EDGE], [EDGE, EDGE, CF]] {
            let mut startup = Startup::default();
            for line in &events[..2] {
                assert!(startup.parse(Cloudflare, ORIGIN, line).is_none());
            }
            assert_eq!(startup.parse(Cloudflare, ORIGIN, events[2]).as_deref(), Some("quiet-hill.trycloudflare.com"));
        }
    }

    #[test]
    fn ngrok_matches_upstream_and_https() {
        let mut s = Startup::default();
        assert_eq!(s.parse(Ngrok, ORIGIN, NG).as_deref(), Some("quiet-hill.ngrok-free.dev"));
        assert!(s.parse(Ngrok, "http://127.0.0.1:61002", NG).is_none());
        assert!(s.parse(Ngrok, ORIGIN, &NG.replace("https:", "http:")).is_none());
        assert!(s.parse(Ngrok, ORIGIN, &NG.replace("started", "stopped")).is_none());
    }

    #[test]
    fn reject_other_destinations_and_paths() {
        for bad in ["https://example.org","https://ok.trycloudflare.com.evil.test","https://evil@ok.trycloudflare.com","https://ok.trycloudflare.com:443","https://ok.trycloudflare.com/#secret","https://a.b.trycloudflare.com","https://-ok.trycloudflare.com","https://ok.ngrok.app"] {
            assert!(hostname(Cloudflare, bad).is_none());
        }
        assert!(hostname(Ngrok,"https://ok.ngrok.io").is_none());
        assert!(hostname(Ngrok,"https://ok.trycloudflare.com").is_none());
    }

    #[test]
    fn skips_oversized_lines_and_invalid_bytes() {
        let (tx,mut rx) = tokio::sync::oneshot::channel();
        let input = format!("{}{}\n{}\n{}\n", "x".repeat(8193), CF, EDGE, CF.replace("quiet","safe"));
        let stream = (&b"\xff\n"[..]).chain(input.as_bytes());
        monitor(stream,Cloudflare,ORIGIN,tx);
        assert_eq!(rx.try_recv().unwrap(),"safe-hill.trycloudflare.com");
    }

    #[test]
    fn generated_config_token_only() {
        assert_eq!(configured_token("version: '2'\nauthtoken: sample_123\n"),Some("sample_123"));
        assert_eq!(configured_token("version: 3\nagent:\n  authtoken: \"sample_abc\"\n"),Some("sample_abc"));
        assert_eq!(configured_token("endpoints:\n  authtoken: sample\n"),None);
        assert_eq!(configured_token("authtoken: foo\nauthtoken: bar"),None);
        assert_eq!(configured_token("authtoken: !include token.txt"),None);
    }
}
