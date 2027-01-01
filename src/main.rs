#[cfg(windows)]
mod tray_event;
mod timeouts;
mod resources;
mod local_login;
mod profiles;
mod paths;
mod beacon;
mod discovery;
mod pairing;
mod tv_login;
mod cast;
mod party;
mod chat;
mod vault;
mod backups;
mod storage;
mod drive;
mod cinema;
mod playlists;
mod transfers;
mod media;
#[cfg(any(test,target_os="android"))]
mod phone_import;
mod sites;
mod security;
mod network;
mod tunnel;
mod tunnel_agent;
#[cfg(all(windows,target_arch="x86_64"))]
mod tunnel_install;
mod internet;
mod pcp;
use axum::{Json, Router, extract::{State,DefaultBodyLimit}, http::{HeaderMap,StatusCode,Method,header}, response::Html, routing::{get,post}};
use serde::{Serialize,Deserialize};
use std::{time::{Instant,Duration},sync::{Arc,Mutex},collections::{HashMap,VecDeque}};
use argon2::{Argon2,PasswordHasher,PasswordVerifier,PasswordHash,password_hash::SaltString};
use rand::rngs::OsRng;
use rusqlite::{Connection,params,OptionalExtension};
use tower_http::cors::CorsLayer;

#[cfg(target_os="android")]
static CLAIM: std::sync::OnceLock<String> = std::sync::OnceLock::new();
const ADDR:&str="127.0.0.1:47831";
const LOCAL:&str="http://127.0.0.1:47831";
const DESKTOP:&str="http://tauri.localhost";
struct Hub {
    parties:Mutex<party::Rooms>,
    security:security::Guard,
    key:Option<vault::Key>,
    started:Instant,
    db:Mutex<Connection>,
    network:Mutex<Option<network::Network>>,
    sessions:Mutex<HashMap<String,Principal>>,
    attempts:Mutex<VecDeque<(Instant,bool)>>,
    busy:Arc<tokio::sync::Semaphore>,
}
type Shared=Arc<Hub>;
type Failure=(StatusCode,&'static str);
const INTERNAL:Failure=(StatusCode::INTERNAL_SERVER_ERROR,"Could not read or save hub settings.");
const LIMIT:Failure=(StatusCode::TOO_MANY_REQUESTS,"Too many attempts. Wait a minute and try again.");

#[derive(Serialize)]
struct Status {
    service:&'static str,version:&'static str,uptime:u64,address:&'static str,
    platform:&'static str,arch:&'static str,installed:bool,pid:u32,sharing:bool,paused:bool,pairing:bool,configured:bool,profile:Option<Profile>,
    #[serde(skip_serializing_if="Option::is_none")]
    tunnel:Option<&'static str>,
    #[serde(rename="sharingId")]
    sharing_id:Option<String>,
    #[serde(rename="guestActivity",skip_serializing_if="Option::is_none")]
    guest_activity:Option<pairing::GuestActivity>,
}
#[derive(Serialize)]
struct Profile { name:String, user:String, storage:String,role:String }
#[derive(Clone)]
struct Principal {media_only:bool,until:Option<u64>,timer:timeouts::Timer,trusted:bool,audio:Option<cinema::Playback>,playback:Option<cinema::Playback>,seen:Instant,ip:Option<std::net::IpAddr>,user:String,role:String,created:Instant,browser:Option<String>,remote:bool}
const FORBIDDEN:Failure=(StatusCode::FORBIDDEN,"Access denied.");
impl Principal{
    fn cinema_only(&self)->bool{self.media_only}
    fn live(&self)->bool{
        if let Some(end)=self.until{let t=pairing::now();if t>=end||end-t>30*86400{return false}}
        if !self.remote&&self.role=="owner"{return self.timer.live()}
        self.created.elapsed()<Duration::from_secs(3600)||
        (self.trusted&&self.remote&&self.role=="viewer"&&self.ip.is_none()&&self.browser.is_some())
    }
}
fn principal(h:&Hub,headers:&HeaderMap)->Result<Principal,Failure>{
    let mut sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    sessions.retain(|_,p|p.live());
    let p=sessions.get_mut(token(headers)).filter(|p|p.ip==internet::source_ip(headers)&&p.remote==headers.contains_key("x-hostia-lan")).ok_or(FORBIDDEN)?;
    if p.remote&&headers.contains_key("x-hostia-tv"){p.media_only=true;p.role="viewer".into()}
    if p.cinema_only()&&!headers.contains_key("x-hostia-media-route"){return Err(FORBIDDEN)}
    p.seen=Instant::now();
    Ok(p.clone())
}
fn owner(h:&Hub,headers:&HeaderMap)->Result<(),Failure>{
    let p=principal(h,headers)?;
    if p.role=="owner"&&!p.remote{Ok(())}else{Err(FORBIDDEN)}
}
fn token(headers:&HeaderMap)->&str {
    headers.get(header::AUTHORIZATION).and_then(|v|v.to_str().ok()).and_then(|s|s.strip_prefix("Bearer ")).unwrap_or("")
}
async fn status(State(h):State<Shared>,headers:HeaderMap)->Result<Json<Status>,Failure>{
    let me=match principal(&h,&headers){
        Ok(p)=>Some(p),
        Err(_)=>{pairing::resume(&h,&headers)?;principal(&h,&headers).ok()}
    };
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let name:Option<String>=db.query_row("SELECT name FROM owner",[],|r|r.get(0)).optional().map_err(|_|INTERNAL)?;
    let configured=name.is_some();
    let local_owner=me.as_ref().is_some_and(|p|!p.remote&&p.role=="owner");
    let profile=me.map(|p|Profile{
        name:name.unwrap_or_default(),user:p.user,
        storage:if p.role=="owner"{db.path().unwrap_or_default().into()}else{String::new()},role:p.role
    });
    let net=h.network.lock().map_err(|_|INTERNAL)?;
    Ok(Json(Status{service:"hostia-hub",version:env!("CARGO_PKG_VERSION"),uptime:h.started.elapsed().as_secs(),
        address:ADDR,platform:std::env::consts::OS,arch:std::env::consts::ARCH,
        installed:cfg!(windows)&&std::env::current_exe().is_ok_and(|exe|exe.with_file_name("Uninstall.exe").is_file()),
        pid:std::process::id(),sharing:net.is_some(),paused:net.as_ref().is_some_and(|n|n.info.paused),
        tunnel:net.as_ref().and_then(|n|n.info.tunnel),
        sharing_id:net.as_ref().filter(|_|local_owner).map(|n|n.info.fingerprint.clone()),pairing:net.as_ref().is_some_and(|n|n.info.pairing),configured,
        guest_activity:local_owner.then(||pairing::guest_activity(&db,net.as_ref(),&h)),
        profile}))
}
#[derive(Deserialize)]
struct Credentials {remember:Option<String>,factor:Option<String>,name:Option<String>,user:String,password:String,code:Option<String>,invitation:Option<String>}
#[derive(Serialize)]
struct Session {token:String,#[serde(skip_serializing_if="Option::is_none")] device:Option<String>}
fn sign_in_permit(h:&Hub,remote:bool)->Result<tokio::sync::OwnedSemaphorePermit,Failure>{
    let permit=h.busy.clone().try_acquire_owned().map_err(|_|(StatusCode::TOO_MANY_REQUESTS,"Another sign-in is in progress."))?;
    {
        let mut a=h.attempts.lock().map_err(|_|INTERNAL)?;
        a.retain(|(t,_)|t.elapsed()<Duration::from_secs(60));
        if a.iter().filter(|e|e.1==remote).count()>=8{return Err(LIMIT)}
        a.push_back((Instant::now(),remote));
    }
    Ok(permit)
}
async fn authenticate(h:Shared,input:Credentials,setup:bool,headers:HeaderMap)->Result<(HeaderMap,Json<Session>),Failure>{
    #[cfg(target_os="android")]
    if setup && !CLAIM.get().is_some_and(|key|input.code.as_ref()==Some(key)) {
        return Err((StatusCode::FORBIDDEN,"Use Open dashboard in the Hostia app to create the owner."));
    }
    let remote=headers.contains_key("x-hostia-lan");
    let permit=sign_in_permit(&h,remote)?;
    let state=h.clone();
    let result=tokio::task::spawn_blocking(move ||{
        let _permit=permit;
        let user=input.user.trim();
        let pass=input.password.as_bytes();
        let invalid=(StatusCode::BAD_REQUEST,"Use a 1–48 character hub name, 1–32 character username and a 12–128 character password.");
        if user.is_empty()||user.chars().count()>32||user.chars().any(char::is_control)||!(12..=128).contains(&input.password.chars().count()){return Err(invalid)}
        let existing=h.db.lock().map_err(|_|INTERNAL)?.query_row("SELECT user,hash FROM owner WHERE id=1",[],|r|Ok((r.get::<_,String>(0)?,r.get::<_,String>(1)?))).optional().map_err(|_|INTERNAL)?;
        let argon=Argon2::default();
        let mut role=String::from("owner");
        if setup {
            let name=input.name.as_deref().unwrap_or("").trim();
            if name.is_empty()||name.chars().count()>48||name.chars().any(char::is_control){return Err(invalid)}
            let conflict=(StatusCode::CONFLICT,"This hub already has an administrator. Sign in instead.");
            if existing.is_some(){return Err(conflict)}
            let hash=argon.hash_password(pass,&SaltString::generate(&mut OsRng)).map_err(|_|INTERNAL)?.to_string();
            let n=h.db.lock().map_err(|_|INTERNAL)?.execute("INSERT OR IGNORE INTO owner VALUES(1,?1,?2,?3)",params![name,user,hash]).map_err(|_|INTERNAL)?;
            if n!=1{return Err(conflict)}
        }else{
            let denied=(StatusCode::UNAUTHORIZED,"Incorrect username or password.");
            let (mut stored,mut hash)=existing.ok_or(denied)?;
            if user!=stored || remote {
                let record:Option<(String,String)>=h.db.lock().map_err(|_|INTERNAL)?.query_row(
                    "SELECT hash,role FROM people WHERE user=?1 AND enabled=1",[user],|r|Ok((r.get(0)?,r.get(1)?))
                ).optional().map_err(|_|INTERNAL)?;
                if let Some((v,r))=record {stored=user.into();hash=v;role=r}
                else {stored.clear()}
            }
            let parsed=PasswordHash::new(&hash).map_err(|_|INTERNAL)?;
            if argon.verify_password(pass,&parsed).is_err()||user!=stored{return Err(denied)}
        }
        if !setup {
            let db=h.db.lock().map_err(|_|INTERNAL)?;
            factor::login(&db,user,input.factor.as_deref().unwrap_or(""))?;
        }
        let db=h.db.lock().map_err(|_|INTERNAL)?;
        let limit=timeouts::load(&db)?.owner;
        // Keep registration and session creation atomic with revoke and stop-sharing.
        let mut net=h.network.lock().map_err(|_|INTERNAL)?;
        if h.security.locked() && (remote||role!="owner"){return Err(security::BLOCKED)}
        let mut response=HeaderMap::new();
        let mut browser=None;
        let ip=internet::source_ip(&headers);
        if remote{
            let n=net.as_mut().ok_or(FORBIDDEN)?;
            if n.info.paused||headers.get("x-hostia-lan").and_then(|v|v.to_str().ok())!=Some(n.info.fingerprint.as_str()){return Err(FORBIDDEN)}
            if n.info.tunnel.is_some() && (role!="viewer"||input.invitation.is_some()){return Err(FORBIDDEN)}
            if n.info.guest.is_some(){
                let guest=n.info.guests.iter().find(|g|Some(g.ip)==ip).ok_or(FORBIDDEN)?;
                if guest.viewer{role="viewer".into()}
            }
            if let Some(id)=input.invitation.as_deref(){
                n.registry.check_link(id,user,input.code.as_deref())?;
            }
            if n.info.pairing{
                let (id,cookie)=n.registry.authorize(user,input.code.as_deref(),&headers)?;
                browser=Some(id);
                if let Some(c)=cookie{response.insert(header::SET_COOKIE,c.parse().map_err(|_|INTERNAL)?);}
            }
        }
        h.attempts.lock().map_err(|_|INTERNAL)?.retain(|e|e.1!=remote);
        let device=if !remote&&role=="owner"&&limit.never()&&!h.security.locked(){
            input.remember.as_deref().and_then(|k|local_login::enroll(&db,&h,&headers,k).ok())
        }else{None};
        if device.is_some(){browser=device.clone()}
        let media_only=remote&&headers.contains_key("x-hostia-tv");
        if media_only{role="viewer".into()}
        let token=if media_only{format!("tv-{}",pairing::random(32))}else{pairing::random(32)};
        if let Some(n)=net.as_mut(){n.timer.touch()}
        let mut sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
        sessions.retain(|_,p|p.live());
        sessions.insert(token.clone(),Principal{media_only,until:None,timer:timeouts::Timer::new(limit),trusted:false,audio:None,playback:None,seen:Instant::now(),ip,created:Instant::now(),role,user:user.into(),remote,browser});
        Ok((response,Json(Session{token,device})))
    }).await.map_err(|_|INTERNAL)?;
    if remote && matches!(&result,Err((StatusCode::UNAUTHORIZED,_))){
        state.security.failures.fetch_add(1,std::sync::atomic::Ordering::Relaxed);
    }
    result
}
async fn logout(State(h):State<Shared>,headers:HeaderMap)->Result<StatusCode,Failure>{
    if principal(&h,&headers).is_err(){pairing::resume(&h,&headers)?}
    if principal(&h,&headers).is_ok(){
        let db=h.db.lock().map_err(|_|INTERNAL)?;
        let mut sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
        if let Some(p)=sessions.get(token(&headers)).filter(|p|!p.remote&&p.role=="owner"){
            if let Some(id)=&p.browser{db.execute("DELETE FROM local_devices WHERE id=?1",[id]).map_err(|_|INTERNAL)?;}
        }
        pairing::sign_out(&db,token(&headers))?;
        sessions.remove(token(&headers));
    }
    Ok(StatusCode::NO_CONTENT)
}

mod factor;
mod recovery;
fn init(db:&Connection)->rusqlite::Result<()>{
    // All schema changes and backfills succeed together, including upgrades
    // of staged backups. Drop rolls back on the first error.
    let tx=db.unchecked_transaction()?;
    init_schema(&tx)?;
    tx.commit()
}

#[test]
fn schema_failure_preserves_existing_data(){
    let db=Connection::open_in_memory().unwrap();
    db.execute_batch("CREATE TABLE existing(value TEXT); INSERT INTO existing VALUES('saved');
        CREATE VIEW sites AS SELECT value FROM existing;").unwrap();
    // Simulate an incompatible object late in the migration, after Drive setup.
    assert!(init(&db).is_err());
    assert!(db.is_autocommit());
    assert_eq!(db.query_row("SELECT count(*) FROM sqlite_master WHERE name IN ('owner','documents','playlists')",[],|r|r.get::<_,i64>(0)).unwrap(),0);
    assert_eq!(db.query_row("SELECT value FROM sites",[],|r|r.get::<_,String>(0)).unwrap(),"saved");
    db.execute("DROP VIEW sites",[]).unwrap();
    init(&db).unwrap();
    init(&db).unwrap();
    assert_eq!(db.query_row("SELECT value FROM existing",[],|r|r.get::<_,String>(0)).unwrap(),"saved");
}

fn init_schema(db:&Connection)->rusqlite::Result<()>{
    db.execute("CREATE TABLE IF NOT EXISTS owner(id INTEGER PRIMARY KEY CHECK(id=1),name TEXT NOT NULL,user TEXT NOT NULL,hash TEXT NOT NULL)",[])?;
    db.execute_batch(storage::SCHEMA)?;
    db.execute_batch(local_login::SCHEMA)?;
    db.execute_batch(profiles::SCHEMA)?;
    sites::init(&db)?;
    db.execute_batch(factor::SCHEMA)?;
    db.execute_batch(recovery::SCHEMA)?;
    db.execute_batch(chat::SCHEMA)?;
    Ok(())
}

#[cfg(not(target_os="android"))]
fn service_database(path:&std::path::Path)->Option<Connection>{
    if vault::protected(path).ok()? {return None}
    let db=Connection::open_with_flags(path,rusqlite::OpenFlags::SQLITE_OPEN_READ_WRITE).ok()?;
    db.query_row("SELECT 1 FROM owner WHERE id=1",[],|_|Ok(())).ok()?;
    Some(db)
}

#[cfg(all(test,not(target_os="android")))]
#[test]
fn service_never_claims_a_new_hub(){
    let p=std::env::temp_dir().join(format!("hostia-{}.sqlite3",pairing::random(12)));
    assert!(service_database(&p).is_none()&&!p.exists());
    let db=Connection::open(&p).unwrap();
    init(&db).unwrap();
    assert!(service_database(&p).is_none());
    db.execute("INSERT INTO owner VALUES(1,'test','test','test')",[]).unwrap();
    drop(db);
    assert!(service_database(&p).is_some());
    std::fs::write(&p,[0u8;64]).unwrap();
    assert!(service_database(&p).is_none());
    std::fs::remove_file(p).unwrap();
}

#[cfg(windows)]
mod windows_guard;

fn main()->Result<(),Box<dyn std::error::Error>>{
    #[cfg(not(target_os="android"))]
    if std::env::args_os().nth(1).as_deref()==Some(std::ffi::OsStr::new("--convert")){
        return cinema::convert()
    }
    #[cfg(windows)]
    let _guard=if std::env::args().nth(1).as_deref()==Some("--hardened"){
        Some(windows_guard::enable().map_err(|e|format!("Windows protections unavailable ({e}). Hub stopped."))?)
    }else{None};
    run_hub()
}

#[tokio::main]
async fn run_hub()->Result<(),Box<dyn std::error::Error>>{
    if std::env::args().nth(1).as_deref()==Some("--check-backup"){return vault::check_saved()}
    let listener=tokio::net::TcpListener::bind(ADDR).await.map_err(|_|"Hostia needs local port 47831. Stop the running hub before starting a second copy or protecting the database.")?;
    let dir=paths::prepare()?;
    eprintln!("Data folder: {}",dir.display());
    let file=dir.join("hub.sqlite3");
    #[cfg(target_os="android")]
    if std::env::args().nth(1).as_deref()==Some("--restore-phone"){
        return vault::restore_phone(&file)
    }
    #[cfg(not(target_os="android"))]
    {
        if std::env::args_os().nth(1).as_deref()==Some(std::ffi::OsStr::new("--restore-backup")){
            return vault::restore_saved(&file)
        }
        vault::check_interrupted(&file)?;
    }
    if std::env::args().nth(1).as_deref()==Some("--protect"){return vault::protect(&file)}
    #[cfg(not(target_os="android"))]
    let (db,key)=if std::env::args().nth(1).as_deref()==Some("--service") {
        let Some(db)=service_database(&file) else {
            eprintln!("Hostia service requires an existing unencrypted hub with an owner. Verify the data path or start interactively to unlock.");
            std::process::exit(78)
        };
        (db,None)
    } else if std::env::args().nth(1).as_deref()==Some("--encrypted-only"){
        if !file.is_file() || !vault::protected(&file)? {
            return Err("Isolated startup requires an existing encrypted hub. Verify the storage folder.".into())
        }
        vault::open_encrypted(&file)?
    } else {vault::open(&file)?};
    #[cfg(target_os="android")]
    let (db,key)=vault::phone(&file)?;
    init(&db)?;
    media::start(&dir,&db)?;
    let h=Arc::new(Hub{parties:Mutex::default(),security:security::Guard::load(&db)?,key:key.clone(),network:Mutex::default(),started:Instant::now(),db:Mutex::new(db),sessions:Mutex::default(),
        attempts:Mutex::default(),busy:Arc::new(tokio::sync::Semaphore::new(1))});
    backups::watch(dir.join("Backups"),key);
    #[cfg(target_os="android")]
    {
        // Parent keeps stdin open for the service lifetime. Don't leave an orphan listener.
        let import=h.clone();
        std::thread::spawn(move || {
            let _=phone_import::listen(import);
            std::process::exit(0);
        });
        println!("READY {}",CLAIM.get_or_init(||pairing::random(24)));
    }
    println!("Hostia running at {LOCAL} on this PC. Press Ctrl+C to stop.");
    let server=axum::serve(listener,router(h,None));
    #[cfg(windows)]
    let desktop=std::env::args().nth(1).as_deref()==Some("--desktop");
    #[cfg(windows)]
    if desktop{
        use std::io::Write;
        let mut out=std::io::stdout().lock();
        writeln!(out,"HOSTIA_READY")?;
        out.flush()?;
    }
    #[cfg(windows)]
    if let Some(stop)=tray_event::listen("stop"){
        tokio::select!{
            result=server=>result?,
            _=async{
                while !tray_event::triggered(&stop,0){tokio::time::sleep(Duration::from_millis(400)).await;}
                backups::wait_for_shutdown().await;
            }=>if !desktop {println!("Hub stopped from the dashboard tray.")},
        }
        return Ok(())
    }
    server.await?;
    Ok(())
}
// Consume small rejected bodies before replying. Closing a TLS connection
// with unread POST data can reset the peer before it sees the status code.
async fn discard_small(req:axum::extract::Request){
    if req.method()==Method::POST{
        let _=tokio::time::timeout(Duration::from_secs(2),axum::body::to_bytes(req.into_body(),4096)).await;
    }
}
fn router(h:Shared,lan:Option<(String,internet::Gate,String)>)->Router{
    let remote=lan.is_some();
    let cors=CorsLayer::new().allow_origin([DESKTOP.parse().unwrap(),LOCAL.parse().unwrap()])
        .expose_headers([sites::SCRIPTS,axum::http::HeaderName::from_static("x-hostia-remote")]).allow_methods([Method::GET,Method::POST]).allow_headers([header::AUTHORIZATION,header::CONTENT_TYPE,header::RANGE]);
    let mut app=Router::new();
    if remote{
        app=app.route("/api/invitation",post(pairing::preview))
            .route("/api/invitation/redeem",post(pairing::redeem))
            .route("/api/cast/open",post(cast::open))
            .route("/api/cast/ready",post(cast::ready))
            .route("/api/cast/input/{code}",post(cast::browser::input).layer(DefaultBodyLimit::max(4096)))
            .route("/api/cast/view/{code}",get(cast::receive).post(cast::receive))
            .route("/api/tv/start",post(tv_login::start))
            .route("/api/tv/request",post(tv_login::request))
            .route("/api/tv/phone",post(tv_login::phone))
            .route("/api/tv/approve",post(tv_login::approve))
            .route("/api/tv/poll",post(tv_login::poll))
            .route("/api/tv/cancel",post(tv_login::cancel));
    }else{
        app=app.route("/api/setup",post(|State(h):State<Shared>,headers:HeaderMap,Json(c):Json<Credentials>|authenticate(h,c,true,headers)))
            .route("/api/resources",get(resources::report))
            .route("/api/backups",get(backups::summary).post(backups::create))
            .route("/api/backups/restore",post(backups::restore).layer(DefaultBodyLimit::max(512)))
            .route("/api/backups/check",post(backups::check).layer(DefaultBodyLimit::max(512)))
            .route("/api/schedule",post(backups::schedule))
            .route("/api/rooms",post(chat::create))
            .route("/api/security",get(security::report).post(security::change))
            .route("/api/accounts",post(storage::account))
            .route("/api/quota",post(storage::set_quota))
            .route("/api/sites/edit",post(sites::edit))
            .route("/api/sites/upload",post(sites::upload).layer(DefaultBodyLimit::max(sites::LIMIT_BYTES)))
            .route("/api/tunnel",get(tunnel::status).post(tunnel::start))
            .route("/api/tunnel/install",post(tunnel::install))
            .route("/api/internet",get(internet::list).post(internet::check))
            .route("/api/internet/adapter",post(internet::adapter))
            .route("/api/internet/guests",post(internet::change))
            .route("/api/internet/forward",post(pcp::create))
            .route("/api/cinema/compatibility",post(media::compat::configure))
            .route("/api/local-login",post(local_login::restore).layer(DefaultBodyLimit::max(1024)))
            .route("/api/owner-profiles",get(profiles::list).post(profiles::change).layer(DefaultBodyLimit::max(1024)))
            .route("/api/forget-local",post(local_login::forget))
            .route("/api/timeouts",get(timeouts::read).post(timeouts::save))
            .route("/api/network",post(network::switch))
            .route("/api/network/pause",post(network::pause))
            .route("/api/discovery",get(discovery::status).post(discovery::change))
            .route("/api/devices",get(pairing::list).post(pairing::issue))
            .route("/api/revoke",post(pairing::remove))
            .route("/api/tv/requests",get(tv_login::queue).post(tv_login::decide))
            .route("/api/tv/delegate",post(tv_login::delegate))
            .route("/api/trust-viewer",post(pairing::trust_viewer))
            .route("/api/end-sessions",post(pairing::end_sessions))
            .route("/api/remove/{id}",post(storage::remove));
    }
    app=app
        .fallback(|req:axum::extract::Request|async move{
            discard_small(req).await;
            StatusCode::NOT_FOUND
        })
        .route("/api/activity",post(timeouts::activity))
        .route("/",get(||async{Html(include_str!("../dist/index.html"))}))
        .route("/app.js",get(||async{([("content-type","text/javascript")],include_str!("../dist/app.js"))}))
        .route("/app.css",get(||async{([("content-type","text/css")],include_str!("../dist/app.css"))}))
        .route("/site-frame",get(sites::shell))
        .route("/api/sites",get(sites::list))
        .route("/api/sites/{id}/{version}",get(sites::read))
        .route("/api/status",get(status))
        .route("/api/login",post(move|State(h):State<Shared>,headers:HeaderMap,Json(c):Json<Credentials>|authenticate(h,c,false,headers)))
        .route("/api/logout",post(logout))
        .route("/api/factor",get(factor::status).post(factor::change))
        .route("/api/account-password",get(recovery::status).post(recovery::update).layer(DefaultBodyLimit::max(4096)))
        .route("/api/transfers/{id}/{part}",get(transfers::read))
        .route("/api/drive",get(drive::list).post(drive::change))
        .route("/api/library",get(storage::library))
        .route("/api/cinema/folder",post(media::configure))
        .route("/api/cinema/media",get(media::list).post(media::rescan))
        .route("/api/cinema/captions/{id}",get(media::captions_for))
        .route("/api/cinema/subtitle/{id}",get(media::subtitle))
        .route("/api/cinema/autoplay",get(cinema::autoplay).post(cinema::set_autoplay))
        .route("/api/cinema/description/{source}/{id}",post(cinema::describe))
        .route("/api/cinema/playlists",get(playlists::list).post(playlists::save).layer(DefaultBodyLimit::max(16384)))
        .route("/api/cinema/watchlist",get(cinema::watchlist).post(cinema::save_title))
        .route("/api/cinema/progress",get(cinema::history).post(cinema::remember))
        .route("/api/cinema/clear",post(cinema::clear))
        .route("/api/cinema/preview",post(cinema::preview))
        .route("/api/cinema/compatible",post(cinema::compatible))
        .route("/api/cinema/compatible/cancel",post(cinema::cancel_compatible))
        .route("/api/cinema",post(cinema::open))
        .route("/api/cinema/stop/{key}",post(cinema::stop))
        .route("/api/cinema/{key}",get(cinema::stream))
        .route("/api/files/{id}",get(storage::download))
        .layer(DefaultBodyLimit::max(4096))
        .route("/api/cinema/cover/{source}/{id}",get(cinema::cover).post(cinema::save).layer(DefaultBodyLimit::max(256*1024)))
        .route("/api/sync/{id}/{part}",get(drive::sync_read))
        .route("/api/drive/{id}/{part}",get(drive::read).post(drive::write).layer(DefaultBodyLimit::max(drive::CHUNK)))
        .route("/api/chat",get(chat::read).post(chat::send).layer(DefaultBodyLimit::max(16384)))
        .route("/api/party",post(party::update).layer(DefaultBodyLimit::max(32768)))
        .route("/api/files",post(storage::upload).layer(DefaultBodyLimit::max(storage::MAX_FILE)));
    if !remote {app=app.route("/api/cast/receivers",get(cast::receivers))
        .route("/api/cast/launch/{code}/{engine}",post(cast::launch))
        .route("/api/cast/claim",post(cast::claim))
        .route("/api/cast/companion",get(cast::companion))
        .route("/api/cast/browser/{code}",post(cast::browser::start))
        .route("/api/cast/pulse/{code}",post(cast::browser::pulse))
        .route("/api/cast/send/{code}",post(cast::send).layer(DefaultBodyLimit::max(524288))).layer(cors)}
    let state=h.clone();
    app.layer(axum::middleware::from_fn(move|mut req:axum::extract::Request,next:axum::middleware::Next|{
        let lan=lan.clone();
        let state=state.clone();
        async move{
            // Rebuild the media marker for every request, including resumed TV sessions.
            req.headers_mut().remove("x-hostia-media-route");
            let path=req.uri().path();
            if matches!(path,"/api/status"|"/api/logout"|"/api/activity"|"/api/cinema"|"/api/party")||
                path.starts_with("/api/cinema/")||path.starts_with("/api/cast/"){
                req.headers_mut().insert("x-hostia-media-route","1".parse().unwrap());
            }
            req.headers_mut().remove("x-hostia-source");
            req.headers_mut().remove("x-hostia-lan");
            let headers=req.headers();
            let origin=headers.get("origin").and_then(|v|v.to_str().ok());
            let host=headers.get("host").and_then(|h|h.to_str().ok()).or_else(||req.uri().authority().map(|x|x.as_str()));
            let check=req.method()==Method::POST||origin.is_some();
            if let Some((addr,scope,fingerprint))=lan{
                let peer=req.extensions().get::<axum::extract::ConnectInfo<std::net::SocketAddr>>().ok_or(StatusCode::FORBIDDEN)?;
                if !scope.allows(peer.0.ip())||host!=Some(addr.as_str())||(check&&origin!=Some(format!("https://{addr}").as_str())){return Err(StatusCode::FORBIDDEN)}
                let ip=peer.0.ip();
                let (guest,tunnel)=state.network.lock().map_err(|_|StatusCode::FORBIDDEN)?.as_ref()
                    .filter(|n|n.info.fingerprint==fingerprint)
                    .map(|n|(n.info.guest.is_some(),n.info.tunnel.is_some())).ok_or(StatusCode::FORBIDDEN)?;
                if tunnel&&!tunnel::permitted(&req){return Err(StatusCode::FORBIDDEN)}
                if guest{req.headers_mut().insert("x-hostia-source",ip.to_string().parse().unwrap());}
                req.headers_mut().insert("x-hostia-lan",fingerprint.parse().unwrap());
            }else if host!=Some(ADDR)||(check&&!matches!(origin,Some(LOCAL)|Some(DESKTOP))){return Err(StatusCode::FORBIDDEN)}
            if (req.uri().path()=="/api/files" || req.uri().path().starts_with("/api/drive/")) && req.method()==Method::POST {
                if !principal(&state,req.headers()).is_ok_and(|who|who.role!="viewer"){
                    discard_small(req).await;
                    return Err(StatusCode::FORBIDDEN)
                }
            }
            if req.uri().path()=="/api/sites/upload" && req.method()==Method::POST && owner(&state,req.headers()).is_err(){
                discard_small(req).await;
                return Err(StatusCode::FORBIDDEN)
            }
            let dashboard=!remote && req.uri().path()=="/";
            let frame=req.uri().path()=="/site-frame";
            let mut res=next.run(req).await;
            res.headers_mut().insert("cache-control","no-store".parse().unwrap());
            if !res.headers().contains_key(header::CONTENT_SECURITY_POLICY){
                let policy=if dashboard{
                    "default-src 'self'; connect-src 'self' https://eddolo.github.io/hostia/updates.json; media-src 'self' blob:; img-src 'self' blob:; frame-ancestors 'none'; object-src 'none'"
                }else{"default-src 'self'; media-src 'self' blob:; img-src 'self' blob:; frame-ancestors 'none'; object-src 'none'"};
                res.headers_mut().insert(header::CONTENT_SECURITY_POLICY,policy.parse().unwrap());
            }
            if frame{res.headers_mut().insert("referrer-policy","no-referrer".parse().unwrap());}
            Ok(res)
        }
    })).with_state(h)
}
