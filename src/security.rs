//! Local owner controls. The database flag survives a restart. Network starts
//! and session creation check the in-memory flag under the network mutex.
use super::*;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering::SeqCst};

pub const BLOCKED: Failure = (
    StatusCode::FORBIDDEN,
    "Guest access is locked. The local owner can unlock it in Security.",
);

pub struct Guard {
    locked: AtomicBool,
    generation: AtomicU64,
    pub failures: AtomicU64,
}

impl Guard {
    pub fn load(db: &Connection) -> rusqlite::Result<Self> {
        db.execute_batch("CREATE TABLE IF NOT EXISTS access_control(
            id INTEGER PRIMARY KEY CHECK(id=1),locked INTEGER NOT NULL);
            INSERT OR IGNORE INTO access_control VALUES(1,0);")?;
        let locked = db.query_row("SELECT locked FROM access_control WHERE id=1", [], |r| r.get(0))?;
        Ok(Self { generation: AtomicU64::new(0), locked: AtomicBool::new(locked), failures: AtomicU64::new(0) })
    }

    pub fn locked(&self) -> bool {
        self.locked.load(SeqCst)
    }
}

#[derive(Serialize)]
pub struct Report {
    locked: bool,
    encrypted: bool,
    mode: &'static str,
    pairing: bool,
    addresses: usize,
    forwarding: bool,
    remote_sessions: usize,
    local_guests: usize,
    failed_remote_logins: u64,
}

pub async fn report(State(h): State<Shared>, headers: HeaderMap) -> Result<Json<Report>, Failure> {
    owner(&h, &headers)?;
    let guard = h.network.lock().map_err(|_| INTERNAL)?;
    let net = guard.as_ref();
    let sessions = h.sessions.lock().map_err(|_| INTERNAL)?;
    let mut report = Report {
        locked: h.security.locked(),
        encrypted: h.key.is_some(),
        mode: match net {
            None => "Off",
            Some(n) if n.info.tunnel.is_some() => "Temporary tunnel",
            Some(n) if n.info.vpn => "Private VPN",
            Some(n) if n.info.guest.is_some() => "Direct",
            Some(_) => "Local network",
        },
        pairing: net.is_some_and(|n| n.info.pairing),
        addresses: net.filter(|n|n.info.tunnel.is_none()).map_or(0, |n| n.info.guests.len()),
        forwarding: net.is_some_and(|n| n.lease.is_some()),
        remote_sessions: 0,
        local_guests: 0,
        failed_remote_logins: h.security.failures.load(SeqCst),
    };
    for p in sessions.values() {
        if !p.live() { continue }
        if p.remote { report.remote_sessions += 1 }
        else if p.role != "owner" { report.local_guests += 1 }
    }
    Ok(Json(report))
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Change { locked: bool, password: Option<String> }

pub async fn change(State(h): State<Shared>, headers: HeaderMap, Json(input): Json<Change>) -> Result<StatusCode, Failure> {
    owner(&h, &headers)?;
    if !input.locked {
        let generation = h.security.generation.load(SeqCst);
        if !h.security.locked() { return Err(FORBIDDEN) }
        let password = zeroize::Zeroizing::new(input.password.ok_or(FORBIDDEN)?);
        let permit = sign_in_permit(&h, false)?;
        return tokio::task::spawn_blocking(move || {
            let _permit = permit;
            let hash: String = h.db.lock().map_err(|_| INTERNAL)?
                .query_row("SELECT hash FROM owner WHERE id=1", [], |r| r.get(0)).map_err(|_| INTERNAL)?;
            let parsed = PasswordHash::new(&hash).map_err(|_| INTERNAL)?;
            Argon2::default().verify_password(password.as_bytes(), &parsed)
                .map_err(|_| (StatusCode::UNAUTHORIZED, "Incorrect owner password. Guest access stays locked."))?;
            let db = h.db.lock().map_err(|_| INTERNAL)?;
            let _net = h.network.lock().map_err(|_| INTERNAL)?;
            owner(&h, &headers)?;
            if h.security.generation.load(SeqCst) != generation || !h.security.locked() {
                return Err((StatusCode::CONFLICT, "Lockdown changed. Refresh Security and try again."))
            }
            pairing::clear(&db)?;
            if db.execute("UPDATE access_control SET locked=0 WHERE id=1", []).map_err(|_| INTERNAL)? != 1 {
                return Err(INTERNAL)
            }
            h.security.locked.store(false, SeqCst);
            h.attempts.lock().map_err(|_| INTERNAL)?.retain(|e| e.1);
            Ok(StatusCode::NO_CONTENT)
        }).await.map_err(|_| INTERNAL)?;
    }

    // An emergency stop must still work when the disk is full. Do not
    // wait for an active password check or router reply to stop the listener.
    let (lease, saved) = {
        let db = h.db.lock().map_err(|_| INTERNAL)?;
        let mut net = h.network.lock().map_err(|_| INTERNAL)?;
        owner(&h, &headers)?;
        h.security.generation.fetch_add(1, SeqCst);
        h.security.locked.store(true, SeqCst);
        let lease = net.take().and_then(network::shutdown);
        h.sessions.lock().map_err(|_| INTERNAL)?.retain(|key, _| key == token(&headers));
        let saved = matches!(db.execute("UPDATE access_control SET locked=1 WHERE id=1", []), Ok(1)) && pairing::clear(&db).is_ok() && db.execute("DELETE FROM local_devices",[]).is_ok();
        (lease, saved)
    };
    let removed = match lease {
        Some(lease) => lease.remove().await,
        None => true,
    };
    if !saved {
        return Err((StatusCode::INTERNAL_SERVER_ERROR,
            "Locked for this run only. Check storage, verify router rules and retry before restarting."))
    }
    Ok(if removed { StatusCode::NO_CONTENT } else { StatusCode::ACCEPTED })
}
