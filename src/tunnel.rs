//! Temporary public access always targets a dedicated loopback guest router.
//! Reserve a fresh port before starting the helper. Serve only after validation.
use super::*;
use std::net::{IpAddr, Ipv4Addr, SocketAddr, TcpListener};
use axum_server::Handle;

static BUSY: tokio::sync::Mutex<()> = tokio::sync::Mutex::const_new(());
const ACTIVE: Failure = (StatusCode::CONFLICT, "Stop the current sharing session before starting a temporary link.");
const WORKING: Failure = (StatusCode::CONFLICT, "Another tunnel operation is in progress.");
const VIEWER: Failure = (StatusCode::BAD_REQUEST, "First enable a Viewer account for your guest.");
const INSTALLABLE: bool = cfg!(all(windows, target_arch="x86_64"));

#[derive(Serialize)]
pub struct Tools {
    cloudflare: bool,
    ngrok: bool,
    installable: bool,
}

fn unsupported() -> bool {
    cfg!(target_os="android") || (cfg!(windows) && std::env::args_os().nth(1).as_deref()==Some(std::ffi::OsStr::new("--hardened")))
}

pub async fn status(State(h): State<Shared>, headers: HeaderMap) -> Result<Json<Tools>, Failure> {
    owner(&h,&headers)?;
    if unsupported() {
        return Err((StatusCode::CONFLICT,"This host cannot run tunnel helpers. Use a standard desktop hub or a private VPN."));
    }
    Ok(Json(Tools {
        cloudflare: tunnel_agent::installed("cloudflare"),
        ngrok: tunnel_agent::installed("ngrok"),
        installable: INSTALLABLE,
    }))
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Install { confirm: bool }

pub async fn install(State(h): State<Shared>, headers: HeaderMap, Json(i): Json<Install>) -> Result<StatusCode, Failure> {
    owner(&h,&headers)?;
    if h.security.locked(){return Err(security::BLOCKED)}
    if !i.confirm||!INSTALLABLE||unsupported(){return Err(FORBIDDEN)}
    let permit=BUSY.try_lock().map_err(|_|WORKING)?;
    if tunnel_agent::installed("cloudflare"){return Ok(StatusCode::NO_CONTENT)}
    tokio::task::spawn_blocking(move || {
        let _permit=permit;
        #[cfg(all(windows,target_arch="x86_64"))]
        { super::tunnel_install::download()?; Ok(StatusCode::NO_CONTENT) }
        #[cfg(not(all(windows,target_arch="x86_64")))]
        { Err(FORBIDDEN) }
    }).await.map_err(|_|INTERNAL)?
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Start { provider:String, confirm:bool }

pub fn viewer(db:&Connection,user:Option<&str>) -> Result<bool,Failure> {
    db.query_row("SELECT EXISTS(SELECT 1 FROM people WHERE enabled=1 AND role='viewer' AND (?1 IS NULL OR user=?1))",
        [user],|r|r.get(0)).map_err(|_|INTERNAL)
}

// Forwarded headers never convey identity or grant privileges. Require the
// provider's last scheme value to reject visits over plain HTTP.
pub fn permitted(req:&axum::extract::Request)->bool {
    let headers=req.headers();
    let tls=headers.get_all("x-forwarded-proto").iter().last().and_then(|v|v.to_str().ok())
        .and_then(|v|v.rsplit(',').next()).is_some_and(|v|v.trim()=="https");
    let path=req.uri().path();
    tls && !["/api/tv/","/api/cast/","/api/invitation"].iter().any(|prefix|path.starts_with(prefix))
}

fn hostname(provider:&str,host:&str)->bool {
    let Some((label,suffix))=host.split_once('.') else {return false};
    if label.starts_with("xn--")||label.is_empty()||label.len()>63||label.starts_with('-')||label.ends_with('-')
        ||!label.bytes().all(|b|b.is_ascii_lowercase()||b.is_ascii_digit()||b==b'-'){return false}
    match provider {
        "cloudflare"=>suffix=="trycloudflare.com",
        "ngrok"=>matches!(suffix,"ngrok-free.dev"|"ngrok-free.app"|"ngrok.app"|"ngrok.dev"),
        _=>false,
    }
}

pub async fn start(State(h):State<Shared>,headers:HeaderMap,Json(i):Json<Start>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    if !i.confirm||unsupported(){return Err(FORBIDDEN)}
    let provider=match i.provider.as_str(){
        "cloudflare"=>"cloudflare","ngrok"=>"ngrok",
        _=>return Err((StatusCode::BAD_REQUEST,"Choose Cloudflare or ngrok.")),
    };
    let _permit=BUSY.try_lock().map_err(|_|WORKING)?;
    if h.security.locked(){return Err(security::BLOCKED)}
    if h.network.lock().map_err(|_|INTERNAL)?.is_some(){return Err(ACTIVE)}
    if !viewer(&*h.db.lock().map_err(|_|INTERNAL)?,None)?{return Err(VIEWER)}
    let listener=TcpListener::bind((Ipv4Addr::LOCALHOST,0)).map_err(|_|INTERNAL)?;
    let port=listener.local_addr().map_err(|_|INTERNAL)?.port();
    if matches!(port,47831|47832|47834){return Err((StatusCode::CONFLICT,"The system assigned a reserved port. Try again."))}
    let (agent,host)=tunnel_agent::launch(provider,port).await?;
    serve(h,listener,provider,host,Some(agent),&headers)?;
    Ok(StatusCode::NO_CONTENT)
}

fn serve(h:Shared, listener:TcpListener, provider:&'static str, host:String, agent:Option<tunnel_agent::Agent>,headers:&HeaderMap) -> Result<(),Failure>{
    if !hostname(provider,&host){return Err((StatusCode::BAD_GATEWAY,"Tunnel did not return a supported HTTPS address."))}
    let local=IpAddr::V4(Ipv4Addr::LOCALHOST);
    if listener.local_addr().map_err(|_|INTERNAL)?.ip()!=local{return Err(INTERNAL)}
    listener.set_nonblocking(true).map_err(|_|INTERNAL)?;
    let stop=Handle::<SocketAddr>::new();
    // This ID only identifies a listener. Clients verify the provider's
    // certificate through their regular HTTPS trust store.
    let id=pairing::random(32);
    let gate=internet::Gate(Arc::downgrade(&h),id.clone());
    let app=router(h.clone(),Some((host.clone(),gate.clone(),id.clone())));
    let server=axum_server::from_tcp(listener).map_err(|_|INTERNAL)?.acceptor(gate).handle(stop.clone());
    let scope=internet::Scope::direct(local);
    let info=network::Info{
        tunnel:Some(provider), paused:false,vpn:false,guests:vec![internet::Guest{ip:local,viewer:true}],
        persistent:false,forwarding:None,behind_router:false,url:format!("https://{host}"),fingerprint:id.clone(),
        pairing:true,guest:Some(local),bind:local,remaining:None,
    };
    {
        let db=h.db.lock().map_err(|_|INTERNAL)?;
        let limit=timeouts::load(&db)?.sharing;
        let mut net=h.network.lock().map_err(|_|INTERNAL)?;
        if h.security.locked(){return Err(security::BLOCKED)}
        if net.is_some(){return Err(ACTIVE)}
        if !viewer(&db,None)?{return Err(VIEWER)}
        owner(&h,headers)?;
        pairing::clear(&db)?;
        *net=Some(network::Network{
            agent,interrupt:Default::default(),identity:None,timer:timeouts::Timer::new(limit),public:local,lease:None,
            scope,announcement:None,info,registry:Default::default(),cast:Default::default(),tv:Default::default(),stop:stop.clone(),
        });
    }
    timeouts::monitor(&h,id.clone());
    let weak=Arc::downgrade(&h);
    let current=id.clone();
    tokio::spawn(async move{
        loop {
            tokio::time::sleep(Duration::from_secs(1)).await;
            let Some(state)=weak.upgrade() else{break};
            let Ok(mut net)=state.network.lock() else{break};
            let Some(n)=net.as_mut().filter(|n|n.info.fingerprint==current) else{return};
            if scope.remaining().is_zero()||n.agent.as_mut().is_some_and(|a|!a.alive()){break}
        }
        stop.shutdown();
    });
    tokio::spawn(async move{
        let _=server.serve(app.into_make_service_with_connect_info::<SocketAddr>()).await;
        if let Ok(mut net)=h.network.lock(){
            if net.as_ref().is_some_and(|n|n.info.fingerprint==id){
                *net=None;
                if let Ok(mut sessions)=h.sessions.lock(){sessions.retain(|_,p|!p.remote)}
            }
        }
    });
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::{Value, json};
    use tokio::{io::{AsyncReadExt, AsyncWriteExt}, net::TcpStream, time::timeout};

    // This name only appears in HTTP headers. No DNS, provider or public socket.
    const HOST: &str = "test-guest.ngrok-free.dev";
    const PASSWORD: &str = "dummy-test-pass";

    async fn fixture() -> (Shared, HeaderMap) {
        let db = Connection::open_in_memory().unwrap();
        init(&db).unwrap();
        let hash = Argon2::default()
            .hash_password(PASSWORD.as_bytes(), &SaltString::generate(&mut OsRng))
            .unwrap().to_string();
        db.execute("INSERT INTO owner VALUES(1,'Test','owner',?1)", [&hash]).unwrap();
        db.execute("INSERT INTO people(user,role,hash) VALUES('reader','viewer',?1),('writer','member',?1)", [&hash]).unwrap();
        let h = Arc::new(Hub {
            parties: Mutex::default(), security: security::Guard::load(&db).unwrap(),
            key: None, network: Mutex::default(), started: Instant::now(), db: Mutex::new(db),
            sessions: Mutex::default(), attempts: Mutex::default(),
            busy: Arc::new(tokio::sync::Semaphore::new(1)),
        });
        let creds = serde_json::from_value(json!({"user":"owner","password":PASSWORD})).unwrap();
        let (_, Json(session)) = authenticate(h.clone(), creds, false, HeaderMap::new()).await.unwrap();
        let mut owner = HeaderMap::new();
        owner.insert(header::AUTHORIZATION, format!("Bearer {}", session.token).parse().unwrap());
        (h, owner)
    }

    fn start_listener(h: &Shared, owner: &HeaderMap) -> (SocketAddr, String) {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
        let addr = listener.local_addr().unwrap();
        serve(h.clone(), listener, "ngrok", HOST.into(), None, owner).unwrap();
        let net = h.network.lock().unwrap();
        let n = net.as_ref().unwrap();
        assert!(n.info.pairing && !n.info.persistent && n.info.guests[0].viewer);
        assert_eq!(n.info.url, format!("https://{HOST}"));
        assert!(n.scope.remaining() <= internet::WINDOW);
        (addr, n.info.fingerprint.clone())
    }

    async fn invite(h: &Shared, owner: &HeaderMap, user: &str, instant: bool) -> Result<Value, Failure> {
        let issue = serde_json::from_value(json!({"user":user,"label":"Test","instant":instant})).unwrap();
        let Json(ticket) = pairing::issue(State(h.clone()), owner.clone(), Json(issue)).await?;
        Ok(serde_json::to_value(ticket).unwrap())
    }

    fn headers() -> String {
        format!("Host: {HOST}\r\nOrigin: https://{HOST}\r\nX-Forwarded-Proto: https\r\n")
    }

    async fn call(addr: SocketAddr, path: &str, data: Value, headers: &str, expected: u16) -> Value {
        assert_eq!(addr.ip(), Ipv4Addr::LOCALHOST);
        let (method, body) = if data.is_null() { ("GET", String::new()) } else { ("POST", data.to_string()) };
        let request = format!("{method} /api/{path} HTTP/1.1\r\n{headers}Connection: close\r\nContent-Type: application/json\r\nContent-Length: {}\r\n\r\n{body}", body.len());
        let reply = timeout(Duration::from_secs(15), async {
            let mut client = TcpStream::connect(addr).await.unwrap();
            client.write_all(request.as_bytes()).await.unwrap();
            let mut response = String::new();
            client.take(1024 * 1024).read_to_string(&mut response).await.unwrap();
            response
        }).await.expect("loopback request timed out");
        let (head, body) = reply.split_once("\r\n\r\n").unwrap();
        let status = head.split_ascii_whitespace().nth(1).unwrap().parse::<u16>().unwrap();
        assert_eq!(status, expected, "{method} /api/{path}");
        if status == 200 { serde_json::from_str(body).unwrap() } else { Value::Null }
    }

    async fn rejected_before_http(addr: SocketAddr) {
        assert_eq!(addr.ip(), Ipv4Addr::LOCALHOST);
        timeout(Duration::from_secs(5), async {
            let mut client = TcpStream::connect(addr).await.unwrap();
            let mut byte = [0u8; 1];
            assert!(matches!(client.read(&mut byte).await, Ok(0) | Err(_)));
        }).await.expect("gate left an unauthorized connection open");
    }

    async fn stop(h: &Shared, owner: &HeaderMap) {
        let change = serde_json::from_value(json!({})).unwrap();
        assert_eq!(network::switch(State(h.clone()), owner.clone(), Json(change)).await.unwrap(), StatusCode::NO_CONTENT);
        assert!(h.network.lock().unwrap().is_none());
        assert!(h.sessions.lock().unwrap().values().all(|p| !p.remote));
        assert!(crate::owner(h, owner).is_ok());
    }

    #[tokio::test(flavor="multi_thread", worker_threads=2)]
    async fn temporary_guest_boundary() {
        let (h, owner) = fixture().await;
        let (addr, id) = start_listener(&h, &owner);
        let valid = headers();
        let status = call(addr, "status", Value::Null, &valid, 200).await;
        assert_eq!(status["pairing"], true);
        assert!(status["profile"].is_null() && status["sharingId"].is_null());
        for wrong in [
            valid.replacen(HOST, "bad.invalid", 1),
            valid.replace(&format!("https://{HOST}"), "https://bad.invalid"),
            valid.replace("X-Forwarded-Proto: https\r\n", ""),
            valid.replace("Proto: https", "Proto: http"),
            valid.replace("Proto: https", "Proto: https, http"),
            format!("{valid}X-Forwarded-Proto: http\r\n"),
        ] {
            call(addr, "status", Value::Null, &wrong, 403).await;
        }
        let login = |user: &str| json!({"user":user, "password":PASSWORD});
        call(addr, "login", login("owner"), &valid, 401).await;
        call(addr, "login", login("writer"), &valid, 403).await;
        call(addr, "login", login("reader"), &valid, 401).await;
        assert_eq!(invite(&h, &owner, "reader", true).await.unwrap_err().0, StatusCode::BAD_REQUEST);
        assert_eq!(invite(&h, &owner, "writer", false).await.unwrap_err().0, StatusCode::BAD_REQUEST);
        let ticket = invite(&h, &owner, "reader", false).await.unwrap();
        let mut creds = login("reader");
        creds["code"] = ticket["code"].clone();
        creds["invitation"] = ticket["id"].clone();
        call(addr, "login", creds.clone(), &valid, 403).await;
        creds.as_object_mut().unwrap().remove("invitation");
        let session = call(addr, "login", creds.clone(), &valid, 200).await;
        let bearer = format!("{valid}Authorization: Bearer {}\r\n", session["token"].as_str().unwrap());
        let status = call(addr, "status", Value::Null, &bearer, 200).await;
        assert_eq!(status["profile"]["role"], "viewer");
        assert!(status.get("guestActivity").is_none());
        call(addr, "login", creds, &valid, 401).await;
        let spoof = format!("{valid}Authorization: Bearer {}\r\nX-Hostia-Source: 192.0.2.1\r\nX-Forwarded-For: 192.0.2.1\r\n", token(&owner));
        call(addr, "library", Value::Null, &spoof, 403).await;
        for path in ["tv/start", "tv/request", "invitation", "invitation/redeem", "cast/open"] {
            call(addr, path, json!({}), &bearer, 403).await;
        }
        for path in ["devices", "tunnel", "security", "internet", "backups"] {
            call(addr, path, Value::Null, &bearer, 404).await;
        }
        for path in ["network", "network/pause", "tunnel/install", "accounts"] {
            call(addr, path, json!({}), &bearer, 404).await;
        }
        let pending = invite(&h, &owner, "reader", false).await.unwrap();
        let pause = serde_json::from_value(json!({"paused":true,"fingerprint":id})).unwrap();
        assert_eq!(network::pause(State(h.clone()), owner.clone(), Json(pause)).await.unwrap(), StatusCode::NO_CONTENT);
        rejected_before_http(addr).await;
        stop(&h, &owner).await;

        // Reusing the same provider hostname must not revive a previous session or code.
        let (fresh, new_id) = start_listener(&h, &owner);
        assert_ne!(new_id, id);
        call(fresh, "library", Value::Null, &bearer, 403).await;
        let mut stale = login("reader");
        stale["code"] = pending["code"].clone();
        call(fresh, "login", stale, &valid, 401).await;
        {
            let mut net = h.network.lock().unwrap();
            let internet::Scope::Direct { wall, .. } = &mut net.as_mut().unwrap().scope else { panic!("expected a timed guest") };
            *wall = std::time::UNIX_EPOCH;
        }
        rejected_before_http(fresh).await;
        stop(&h, &owner).await;
    }
}
