use super::*;
use std::net::{IpAddr,Ipv4Addr,SocketAddr};
use internet::Scope;
use axum_server::{Handle,tls_rustls::RustlsConfig};
use sha2::{Digest,Sha256};
#[derive(Clone,Serialize)]
pub struct Info {#[serde(skip_serializing_if="Option::is_none")] pub tunnel:Option<&'static str>,pub paused:bool,pub vpn:bool,pub guests:Vec<internet::Guest>,pub persistent:bool,pub forwarding:Option<pcp::Status>,pub behind_router:bool,pub url:String,pub fingerprint:String,pub pairing:bool,pub guest:Option<IpAddr>,pub bind:IpAddr,pub remaining:Option<u64>}
pub struct Network {pub agent:Option<tunnel_agent::Agent>,pub interrupt:Arc<tokio::sync::Notify>,pub identity:Option<(Vec<u8>,Vec<u8>)>,pub timer:timeouts::Timer,pub public:IpAddr,pub lease:Option<pcp::Forwarding>,pub scope:Scope,pub announcement:Option<discovery::Announcement>,pub info:Info,pub registry:pairing::Registry,pub cast:cast::Rooms,pub tv:tv_login::Requests,pub(super) stop:Handle<SocketAddr>}
#[derive(Deserialize)]
pub struct Switch {ip:Option<Ipv4Addr>,pairing:Option<bool>}
pub fn adapters()->Vec<if_addrs::Ifv4Addr>{
    if_addrs::get_if_addrs().unwrap_or_default().into_iter().filter_map(|i|match i.addr{
        if_addrs::IfAddr::V4(a) if a.ip.is_private() && a.netmask!=Ipv4Addr::UNSPECIFIED=>Some(a),
        _=>None
    }).collect()
}
pub fn same(a:Ipv4Addr,b:Ipv4Addr,mask:Ipv4Addr)->bool{
    #[cfg(test)]
    if a.is_loopback() && b.is_loopback(){return true}
    b.is_private() && (u32::from(a)&u32::from(mask))==(u32::from(b)&u32::from(mask))
}
pub fn shutdown(net:Network)->Option<pcp::Forwarding>{
    net.stop.shutdown();
    net.lease
}
#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Pause { paused:bool, fingerprint:String }

fn adapter_unchanged(n:&Network)->bool {
    if n.info.tunnel.is_some(){return n.agent.is_some()}
    if n.info.vpn {
        return n.scope.guest().is_some_and(|peer|internet::vpn_route_matches(n.info.bind,peer))
    }
    #[cfg(test)]
    if n.info.bind.is_loopback(){return true}
    match n.scope {
        Scope::Lan(ip,mask)=>adapters().iter().any(|a|a.ip==ip && a.netmask==mask),
        _=>if_addrs::get_if_addrs().is_ok_and(|list|list.iter().any(|i|i.ip()==n.info.bind)),
    }
}

// Keep the listening address reserved. Pausing cuts the existing connections and
// closes admission before TLS, without extending session, lease or sharing timers.
pub async fn pause(State(h):State<Shared>,headers:HeaderMap,Json(change):Json<Pause>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    let mut net=h.network.lock().map_err(|_|INTERNAL)?;
    let changed=(StatusCode::CONFLICT,"Sharing changed or ended. Check the current connection first.");
    let n=net.as_mut().filter(|n|n.info.fingerprint==change.fingerprint).ok_or(changed)?;
    if h.security.locked(){return Err(security::BLOCKED)}
    if !n.timer.live()||n.scope.remaining().is_zero(){return Err(changed)}
    if n.info.paused==change.paused{return Ok(StatusCode::NO_CONTENT)}
    if !change.paused&&!adapter_unchanged(n){
        return Err((StatusCode::CONFLICT,"The network changed. Stop sharing and select the current adapter."))
    }
    let mut sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    if !sessions.get(token(&headers)).is_some_and(|p|p.live()&&!p.remote&&p.role=="owner"){return Err(FORBIDDEN)}
    n.info.paused=change.paused;
    if change.paused {
        n.interrupt.notify_waiters();
        n.announcement=None;
        n.cast=Default::default();
        n.tv.cancel_pending(&mut sessions);
    }
    Ok(StatusCode::NO_CONTENT)
}

pub async fn switch(State(h):State<Shared>,headers:HeaderMap,Json(change):Json<Switch>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    let Some(ip)=change.ip else{
        let (lease,cleared)={
            let db=h.db.lock().map_err(|_|INTERNAL)?;
            let mut sharing=h.network.lock().map_err(|_|INTERNAL)?;
            let cleared=pairing::clear(&db);
            let lease=sharing.take().and_then(shutdown);
            h.sessions.lock().map_err(|_|INTERNAL)?.retain(|_,p|!p.remote);
            (lease,cleared)
        };
        if let Some(lease)=lease {
            if !lease.remove().await{return Ok(StatusCode::ACCEPTED)}
        }
        cleared?;
        return Ok(StatusCode::NO_CONTENT)
    };
    let adapter=adapters().into_iter().find(|a|a.ip==ip).ok_or((StatusCode::BAD_REQUEST,"Choose a private IPv4 adapter on this PC."))?;
    start(h,ip,adapter.netmask,47832,change.pairing.unwrap_or(true)).await?;
    Ok(StatusCode::NO_CONTENT)
}
async fn start(h:Shared,ip:Ipv4Addr,mask:Ipv4Addr,port:u16,pairing:bool)->Result<(),Failure>{

    listen(h,ip.into(),ip.into(),Scope::Lan(ip,mask),port,pairing,false).await
}
pub async fn listen(h:Shared,ip:IpAddr,public:IpAddr,scope:Scope,port:u16,pairing:bool,viewer:bool)->Result<(),Failure>{
    if scope.vpn() && (port!=internet::PORT || public!=ip ||
        !scope.guest().is_some_and(|peer|internet::vpn_route_matches(ip,peer))){
        return Err((StatusCode::CONFLICT,"The VPN route changed. Check the selected addresses again."))
    }
    let pairing=pairing||scope.guest().is_some();
    let home=pairing&&matches!(scope,Scope::Lan(..));
    let address=format!("{public}:{port}");
    let saved={
        let db=h.db.lock().map_err(|_|INTERNAL)?;
        if h.network.lock().map_err(|_|INTERNAL)?.is_some(){return Err((StatusCode::CONFLICT,"Stop sharing before changing adapters."))}
        if home{pairing::identity(&db,&address)?}else{None}
    };
    let (der,private)=if let Some(keys)=saved{keys}else{
        let key=rcgen::generate_simple_self_signed(vec![public.to_string()]).map_err(|_|INTERNAL)?;
        (key.cert.der().to_vec(),key.signing_key.serialize_der())
    };
    let fingerprint=Sha256::digest(&der).iter().map(|v|format!("{v:02X}")).collect::<Vec<_>>().join(":");
    let config=RustlsConfig::from_der(vec![der.clone()],private.clone()).await.map_err(|_|INTERNAL)?;
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let limit=timeouts::load(&db)?.sharing;
    let mut guard=h.network.lock().map_err(|_|INTERNAL)?;
    if h.security.locked(){return Err(security::BLOCKED)}
    if guard.is_some(){return Err((StatusCode::CONFLICT,"Stop sharing before changing adapters."))}
    let listener=std::net::TcpListener::bind((ip,port)).map_err(|_|(StatusCode::CONFLICT,"Cannot bind this address. Check the adapter and port."))?;
    listener.set_nonblocking(true).map_err(|_|INTERNAL)?;
    let host=SocketAddr::new(public,listener.local_addr().map_err(|_|INTERNAL)?.port()).to_string();
    let info=Info{tunnel:None,paused:false,vpn:scope.vpn(),guests:scope.guest().into_iter().map(|ip|internet::Guest{ip,viewer}).collect(),persistent:matches!(scope,Scope::Persistent{..}),forwarding:None,behind_router:ip!=public,url:format!("https://{host}"),fingerprint:fingerprint.clone(),pairing,guest:scope.guest(),bind:ip,remaining:None};
    let gate=internet::Gate(Arc::downgrade(&h),fingerprint.clone());
    let app=router(h.clone(),Some((host,gate.clone(),fingerprint.clone())));
    let stop=Handle::new();
    let acceptor=axum_server::tls_rustls::RustlsAcceptor::new(config).acceptor(gate);
    let server=axum_server::from_tcp(listener).map_err(|_|INTERNAL)?.acceptor(acceptor).handle(stop.clone());
    if let Scope::Direct{guest,vpn,..}=scope{
        let timer=stop.clone();
        let weak=Arc::downgrade(&h);
        let identity=fingerprint.clone();
        tokio::spawn(async move{
            while !scope.remaining().is_zero(){
                let live=weak.upgrade().is_some_and(|state|state.network.lock().is_ok_and(|net|
                    net.as_ref().is_some_and(|n|n.info.fingerprint==identity)));
                if !live {return}
                // Don't keep a listener or its open connections on a changed route.
                if vpn && !internet::vpn_route_matches(ip,guest){break}
                tokio::time::sleep(scope.remaining().min(Duration::from_secs(5))).await;
            }
            timer.shutdown();
        });
    }
    let registry=if home{pairing::Registry::load(&db,&der)?}else{pairing::clear(&db)?;Default::default()};
    timeouts::monitor(&h,fingerprint.clone());
    *guard=Some(Network{agent:None,interrupt:Default::default(),timer:timeouts::Timer::new(limit),public,lease:None,scope,announcement:None,info,stop,registry,identity:home.then_some((der,private)),cast:Default::default(),tv:Default::default()});
    let state=h.clone();
    tokio::spawn(async move{
        let _=server.serve(app.into_make_service_with_connect_info::<SocketAddr>()).await;
        if let Ok(mut net)=state.network.lock(){
            if net.as_ref().is_some_and(|n|n.info.fingerprint==fingerprint){*net=None;if let Ok(mut sessions)=state.sessions.lock(){sessions.retain(|_,p|!p.remote)}}
        }
    });
    Ok(())
}
#[test]
fn scope(){
    let ip=Ipv4Addr::new(192,168,1,10);
    let mask=Ipv4Addr::new(255,255,255,0);
    assert!(same(ip,Ipv4Addr::new(192,168,1,55),mask));
    assert!(!same(ip,Ipv4Addr::new(192,168,2,55),mask));
    assert!(!same(ip,Ipv4Addr::new(8,8,8,8),mask));
}

#[tokio::test(flavor="multi_thread",worker_threads=2)]
async fn https_permissions(){
    exercise(false,false,false,false).await
}

#[tokio::test(flavor="multi_thread",worker_threads=2)]
async fn paired_permissions(){
    exercise(true,false,false,false).await
}

// Browser test only. Never opens an external interface.
#[tokio::test(flavor="multi_thread",worker_threads=2)]
#[ignore="interactive UI fixture on 127.0.0.1"]
async fn browser_fixture(){
    exercise(true,true,false,false).await
}

#[tokio::test(flavor="multi_thread",worker_threads=2)]
async fn direct_permissions(){exercise(true,false,true,false).await;exercise(true,false,true,true).await}

#[cfg(test)]
async fn exercise(pairing:bool,interactive:bool,direct:bool,persistent:bool){
    let db=Connection::open_in_memory().unwrap();
    init(&db).unwrap();
    if interactive && std::env::var_os("HOSTIA_TEST_TV").is_some(){
        if let Some(dir)=std::env::var_os("HOSTIA_TEST_TV_STORE"){
            // The emulator test creates a new, empty folder alongside generated media.
            let storage=std::path::PathBuf::from(dir);
            std::fs::create_dir(&storage).unwrap();
            media::start(&storage,&db).unwrap();
        }
    }
    db.execute("UPDATE settings SET quota=1",[]).unwrap();
    let hash=Argon2::default().hash_password(b"dummy-test-pass",&SaltString::generate(&mut OsRng)).unwrap().to_string();
    db.execute("INSERT INTO owner VALUES(1,'Test','owner',?1)",[&hash]).unwrap();
    db.execute("INSERT INTO people(user,role,hash) VALUES('reader','viewer',?1),('writer','member',?1)",[&hash]).unwrap();
    let h=Arc::new(Hub{parties:Mutex::default(),security:security::Guard::load(&db).unwrap(),key:None,network:Mutex::default(),started:Instant::now(),db:Mutex::new(db),sessions:Mutex::default(),
        attempts:Mutex::default(),busy:Arc::new(tokio::sync::Semaphore::new(1))});
    if pairing&&!interactive&&!direct{
        h.db.lock().unwrap().execute("INSERT INTO files(name,author,data) VALUES('clip.mp4','owner',x'0102'),('other.mp4','owner',x'0102')",[]).unwrap();
    }
    let tv=interactive && std::env::var_os("HOSTIA_TEST_TV").is_some();
    if direct {
        let local=IpAddr::V4(Ipv4Addr::LOCALHOST);
        listen(h.clone(),local,local,if persistent{Scope::Persistent{guest:local}}else{Scope::direct(local)},0,false,false).await.unwrap();
    }else{
        // The optional TV fixture uses a predictable loopback port for emulator forwarding.
        let port=if tv{47832}else{0};
        start(h.clone(),Ipv4Addr::LOCALHOST,Ipv4Addr::BROADCAST,port,pairing).await.unwrap();
    }
    let info=h.network.lock().unwrap().as_ref().unwrap().info.clone();
    let listener=tokio::net::TcpListener::bind(if interactive{ADDR}else{"127.0.0.1:0"}).await.unwrap();
    let local=listener.local_addr().unwrap().to_string();
    let app=router(h.clone(),None);
    let server=tokio::spawn(async move{axum::serve(listener,app).await.unwrap()});
    if interactive{
        println!("Browser test ready.");
        let timeout=if tv{900}else{120};
        for _ in 0..timeout{
            tokio::time::sleep(Duration::from_secs(1)).await;
            if h.network.lock().unwrap().is_none(){break}
        }
    }else{
        let result=tokio::task::spawn_blocking(move||{
            let mut cmd=std::process::Command::new(if cfg!(windows){"python"}else{"python3"});
            if direct{if persistent{cmd.env("HOSTIA_TEST_PERSISTENT","1");}cmd.args(["tests/direct.py",&info.url,&info.fingerprint,&local]);}
            else if pairing{cmd.args(["tests/pairing.py",&info.url,&info.fingerprint,&local]);}
            else{cmd.args(["tests/lan.py",&info.url,&info.fingerprint]);}
            cmd.status().unwrap()
        }).await.unwrap();
        assert!(result.success());
        if direct {
            assert!(h.security.locked());
            let local=IpAddr::V4(Ipv4Addr::LOCALHOST);
            assert_eq!(listen(h.clone(),local,local,Scope::direct(local),0,false,false).await.unwrap_err(),security::BLOCKED);
            assert_eq!(start(h.clone(),Ipv4Addr::LOCALHOST,Ipv4Addr::BROADCAST,0,false).await.unwrap_err(),security::BLOCKED);
        }
    }
    server.abort();
    if let Some(n)=h.network.lock().unwrap().take(){n.stop.shutdown()};
}
