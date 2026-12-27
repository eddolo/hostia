use rand::RngCore;
use std::net::IpAddr;
use super::*;
use sha2::{Digest,Sha256};

const TTL:u64=300;
const LAN_TTL:u64=1800;
pub fn sign_out(db:&Connection,bearer:&str)->Result<(),Failure>{
    db.execute("DELETE FROM home_viewers WHERE session=?1",[digest(bearer)]).map_err(|_|INTERNAL)?;
    Ok(())
}
const MONTH:u64=30*86400;
pub fn now()->u64{
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0,|t|t.as_secs())
}
// Only the local owner sees these counts. A saved device can outlive the
// listener. A session can outlive a request. Neither proves playback.
#[derive(Serialize)]
#[serde(rename_all="camelCase")]
pub struct GuestActivity {
    remembered_devices: Option<i64>,
    recent_sessions: Option<usize>,
}
pub fn guest_activity(db:&Connection, net:Option<&network::Network>, hub:&Hub)->GuestActivity {
    let remembered_devices=i64::try_from(now()).ok().and_then(|t|db.query_row(
        "SELECT count(*) FROM home_viewers v JOIN people p ON p.user=v.user
         WHERE p.enabled=1 AND p.role='viewer' AND v.until>?1 AND v.until<=?2",
        params![t,t.saturating_add(MONTH as i64)], |row| row.get(0)).ok());
    let recent_sessions=match net.filter(|n|!n.info.paused&&!hub.security.locked()) {
        None=>Some(0),
        Some(n)=>hub.sessions.lock().ok().map(|sessions|
            sessions.iter().filter(|(key,p)|p.remote && p.live()
                && p.seen.elapsed()<Duration::from_secs(15) && !n.tv.pending_token(key)).count()),
    };
    GuestActivity{remembered_devices,recent_sessions}
}
pub fn clear(db:&Connection)->Result<(),Failure>{
    db.execute("DELETE FROM home_viewers",[]).map_err(|_|INTERNAL)?;
    Ok(())
}
pub fn identity(db:&Connection,address:&str)->Result<Option<(Vec<u8>,Vec<u8>)>,Failure>{
    let t=i64::try_from(now()).map_err(|_|INTERNAL)?;
    db.execute("DELETE FROM home_viewers WHERE address<>?1 OR until<=?2 OR until>?3 OR user NOT IN
        (SELECT user FROM people WHERE enabled=1 AND role='viewer')",params![address,t,t.saturating_add(MONTH as i64)]).map_err(|_|INTERNAL)?;
    db.query_row("SELECT cert,private FROM home_viewers LIMIT 1",[],|row|Ok((row.get(0)?,row.get(1)?))).optional().map_err(|_|INTERNAL)
}
impl Registry{
    pub fn load(db:&Connection,der:&[u8])->Result<Self,Failure>{
        let mut q=db.prepare("SELECT id,user,label,cookie FROM home_viewers WHERE cert=?1 LIMIT 256").map_err(|_|INTERNAL)?;
        let entries=q.query_map([der],|r|Ok(Entry{
            instant:false,ip:None,id:r.get(0)?,user:r.get(1)?,label:r.get(2)?,secret:r.get(3)?,
            paired:true,created:Instant::now(),issued:std::time::SystemTime::now()
        })).map_err(|_|INTERNAL)?.collect::<Result<Vec<_>,_>>().map_err(|_|INTERNAL)?;
        Ok(Self{entries})
    }
}
// Only the verified LAN status endpoint may rehydrate a previously approved bearer.
// Keep the DB -> network -> sessions lock order through validation and insertion.
pub fn resume(h:&Hub,headers:&HeaderMap)->Result<(),Failure>{
    let bearer=token(headers);
    if bearer.strip_prefix("tv-").unwrap_or(bearer).len()!=64||!headers.contains_key("x-hostia-lan")||internet::source_ip(headers).is_some(){return Ok(())}
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let net=h.network.lock().map_err(|_|INTERNAL)?;
    let Some(n)=net.as_ref().filter(|n|!n.info.paused&&n.identity.is_some()&&n.info.pairing&&matches!(n.scope,internet::Scope::Lan(..))) else{return Ok(())};
    if headers.get("x-hostia-lan").and_then(|v|v.to_str().ok())!=Some(&n.info.fingerprint)||h.security.locked(){return Ok(())}
    let t=i64::try_from(now()).map_err(|_|INTERNAL)?;
    let row:Option<(String,String,i64)>=db.query_row(
        "SELECT v.id,v.user,v.until FROM home_viewers v JOIN people p ON p.user=v.user
         WHERE v.session=?1 AND v.cert=?2 AND p.enabled=1 AND p.role='viewer' AND v.until>?3 AND v.until<=?4",
        params![digest(bearer),n.identity.as_ref().unwrap().0,t,t.saturating_add(MONTH as i64)],
        |r|Ok((r.get(0)?,r.get(1)?,r.get(2)?))).optional().map_err(|_|INTERNAL)?;
    if let Some((id,user,until))=row{
        let until=u64::try_from(until).map_err(|_|INTERNAL)?;
        if !n.registry.entries.iter().any(|e|e.id==id&&e.paired&&e.user==user){return Ok(())}
        h.sessions.lock().map_err(|_|INTERNAL)?.entry(bearer.into()).or_insert_with(||Principal{media_only:bearer.starts_with("tv-")||id.starts_with("tv-"),
            timer:timeouts::Timer::new(Default::default()),trusted:true,until:Some(until),audio:None,playback:None,
            seen:Instant::now(),ip:None,created:Instant::now(),role:"viewer".into(),user,remote:true,browser:Some(id)
        });
    }
    Ok(())
}

const GONE:Failure=(StatusCode::CONFLICT,"Sharing changed. Refresh Network and try again.");
const REQUIRED:Failure=(StatusCode::UNAUTHORIZED,"Pair this browser with a new code from the hub owner. Check the account and code.");
pub fn random(size:usize)->String{
    let mut buf=vec![0u8;size];
    OsRng.fill_bytes(&mut buf);
    buf.iter().map(|b|format!("{b:02x}")).collect()
}
pub fn digest(text:&str)->[u8;32]{Sha256::digest(text.as_bytes()).into()}
fn cookie_name(user:&str)->String{
    let suffix:String=digest(user)[..12].iter().map(|b|format!("{b:02x}")).collect();
    format!("__Host-hostia-{suffix}")
}
#[derive(Default)]
pub struct Registry {entries:Vec<Entry>}
impl Registry {
    pub fn affected(&mut self,user:&str)->HashMap<String,String>{
        self.prune();
        self.entries.iter().filter(|e|e.user==user).map(|e|(e.id.clone(),e.label.clone())).collect()
    }
    pub fn label(&self,id:&str)->Option<String>{
        self.entries.iter().find(|e|e.id==id&&e.paired).map(|e|e.label.clone())
    }
}
struct Entry {instant:bool,ip:Option<IpAddr>,
    id:String,user:String,label:String,created:Instant,issued:std::time::SystemTime,
    secret:[u8;32],paired:bool
}
#[derive(Serialize)]
pub struct Record {delegate:bool,remembered:bool,trusted:bool,eligible:bool,sessions:usize,seen:Option<u64>,ip:Option<IpAddr>,id:String,user:String,label:String,paired:bool,seconds:u64}
#[derive(Deserialize)]
pub struct Issue {#[serde(default)] instant:bool,ip:Option<IpAddr>,user:String,label:String}
#[derive(Serialize)]
pub struct Ticket {id:String,code:String,seconds:u64}
#[derive(Deserialize)]
pub struct Remove {id:String,#[serde(default)] unused_only:bool,#[serde(default)] remember:bool}

impl Entry {
    fn seconds(&self)->u64{
        let ttl=if !self.instant&&self.ip.is_none(){LAN_TTL}else{TTL};
        let elapsed=self.created.elapsed().max(self.issued.elapsed().unwrap_or(Duration::from_secs(ttl)));
        ttl.saturating_sub(elapsed.as_secs())
    }
}

const INACTIVE:Failure=(StatusCode::GONE,"This invitation is invalid, expired, cancelled or already used. Ask the owner for a new invitation.");
#[derive(Serialize)]
pub struct Preview {user:String,seconds:u64}
pub async fn preview(State(h):State<Shared>,headers:HeaderMap,Json(input):Json<Remove>)->Result<Json<Preview>,Failure>{
    let mut guard=h.network.lock().map_err(|_|INTERNAL)?;
    let n=guard.as_mut().filter(|n|n.info.pairing).ok_or(INACTIVE)?;
    if headers.get("x-hostia-lan").and_then(|v|v.to_str().ok())!=Some(n.info.fingerprint.as_str()){
        return Err(INACTIVE)
    }
    let d=n.registry.pending(&input.id)?;
    if d.instant||d.ip!=internet::source_ip(&headers){return Err(INACTIVE)}
    let seconds=d.seconds().min(n.scope.remaining().as_secs());
    if seconds==0{return Err(INACTIVE)}
    Ok(Json(Preview{user:d.user.clone(),seconds}))
}
impl Registry {
    fn pending(&mut self,id:&str)->Result<&Entry,Failure>{
        self.prune();
        self.entries.iter().find(|d|!d.paired&&d.id==id).ok_or(INACTIVE)
    }
    pub fn check_link(&mut self,id:&str,user:&str,code:Option<&str>)->Result<(),Failure>{
        let d=self.pending(id)?;
        if d.instant||user!=d.user||d.secret!=digest(code.ok_or(INACTIVE)?){return Err(INACTIVE)}
        Ok(())
    }
    pub fn forget_ip(&mut self,ip:IpAddr){self.entries.retain(|d|d.ip!=Some(ip))}
    pub fn forget(&mut self,user:&str){self.entries.retain(|d|d.user!=user)}
    fn prune(&mut self){self.entries.retain(|d|d.paired||d.seconds()>0)}
    pub fn approve_tv(&mut self,user:String,label:String,ip:Option<IpAddr>)->Result<String,Failure>{
        let ticket=self.issue(user,label,ip)?;
        let entry=self.entries.last_mut().ok_or(INTERNAL)?;
        entry.paired=true;
        // A TV grant never issues a reusable browser cookie.
        entry.secret=digest(&random(32));
        entry.id=format!("tv-{}",ticket.id);
        Ok(entry.id.clone())
    }
    fn issue(&mut self,user:String,label:String,ip:Option<IpAddr>)->Result<Ticket,Failure>{
        self.prune();
        if self.entries.len()>=256{return Err((StatusCode::CONFLICT,"Remove unused browsers or invitations first."))}
        let code=random(10);
        let id=random(16);
        self.entries.push(Entry{instant:false,ip,id:id.clone(),user,label,secret:digest(&code),created:Instant::now(),issued:std::time::SystemTime::now(),paired:false});
        Ok(Ticket{id,code,seconds:if ip.is_none(){LAN_TTL}else{TTL}})
    }
    pub fn authorize(&mut self,user:&str,code:Option<&str>,headers:&HeaderMap)->Result<(String,Option<String>),Failure>{
        self.prune();
        let ip=internet::source_ip(headers);
        let name=cookie_name(user);
        let code=code.unwrap_or("").trim().replace([' ','-'],"").to_ascii_lowercase();
        if !code.is_empty(){
            return self.consume(user,&code,ip,None)
        }
        let value=headers.get_all(header::COOKIE).iter().filter_map(|s|s.to_str().ok())
            .flat_map(|s|s.split(';')).filter_map(|s|s.trim().split_once('='))
            .find(|(k,_)|*k==name).map(|(_,v)|v).ok_or(REQUIRED)?;
        let hash=digest(value);
        let d=self.entries.iter().find(|e|e.paired&&e.user==user&&e.ip==ip&&e.secret==hash).ok_or(REQUIRED)?;
        Ok((d.id.clone(),None))
    }
    fn consume(&mut self,user:&str,code:&str,ip:Option<IpAddr>,instant:Option<&str>)->Result<(String,Option<String>),Failure>{
            let name=cookie_name(user);
            let hash=digest(&code);
            let d=self.entries.iter_mut().find(|e|!e.paired&&e.user==user&&e.ip==ip&&e.secret==hash&&match instant{Some(id)=>e.instant&&e.id==id,None=>!e.instant}).ok_or(REQUIRED)?;
            let value=random(32);
            d.paired=true;
            d.created=Instant::now();
            d.secret=digest(&value);
            return Ok((d.id.clone(),Some(format!("{name}={value}; Path=/; HttpOnly; Secure; SameSite=Strict"))))
    }
}
fn instant_allowed(db:&Connection,user:&str)->Result<bool,Failure>{
    let viewer:bool=db.query_row("SELECT EXISTS(SELECT 1 FROM people WHERE user=?1 AND enabled=1 AND role='viewer')",[user],|r|r.get(0)).map_err(|_|INTERNAL)?;
    Ok(viewer&&!factor::enabled(db,user)?)
}
#[derive(Deserialize)]
pub struct Redeem{id:String,code:String}
pub async fn redeem(State(h):State<Shared>,headers:HeaderMap,Json(input):Json<Redeem>)->Result<(HeaderMap,Json<Session>),Failure>{
    if input.code.len()!=64||input.id.len()!=32{return Err(INACTIVE)}
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let mut net=h.network.lock().map_err(|_|INTERNAL)?;
    let n=net.as_mut().filter(|n|n.info.pairing&&!h.security.locked()&&!n.scope.remaining().is_zero()).ok_or(INACTIVE)?;
    let ip=internet::source_ip(&headers);
    if headers.get("x-hostia-lan").and_then(|v|v.to_str().ok())!=Some(&n.info.fingerprint)||
       (n.info.guest.is_some()&&!n.info.guests.iter().any(|g|Some(g.ip)==ip)){return Err(INACTIVE)}
    let d=n.registry.pending(&input.id)?;
    if !d.instant||d.ip!=ip||d.secret!=digest(&input.code)||!instant_allowed(&db,&d.user)?{return Err(INACTIVE)}
    let user=d.user.clone();
    let mut sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    let (id,cookie)=n.registry.consume(&user,&input.code,ip,Some(&input.id))?;
    let mut response=HeaderMap::new();
    response.insert(header::SET_COOKIE,cookie.ok_or(INTERNAL)?.parse().map_err(|_|INTERNAL)?);
    let token=random(32);
    sessions.retain(|_,p|p.live());
    sessions.insert(token.clone(),Principal{media_only:false,until:None,timer:timeouts::Timer::new(Default::default()),trusted:false,
        audio:None,playback:None,seen:Instant::now(),ip,user,role:"viewer".into(),created:Instant::now(),remote:true,browser:Some(id)});
    n.timer.touch();
    Ok((response,Json(Session{token,device:None})))
}

pub async fn issue(State(h):State<Shared>,headers:HeaderMap,Json(input):Json<Issue>)->Result<Json<Ticket>,Failure>{
    owner(&h,&headers)?;
    let label=input.label.trim();
    if label.is_empty()||label.chars().count()>40||label.chars().any(char::is_control){
        return Err((StatusCode::BAD_REQUEST,"Use a browser label of 1–40 characters."))
    }
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let valid:bool=db.query_row("SELECT EXISTS(SELECT 1 FROM people WHERE user=?1 AND enabled=1 AND role IN ('member','viewer'))",
        [&input.user],|r|r.get(0)).map_err(|_|INTERNAL)?;
    if !valid{return Err((StatusCode::BAD_REQUEST,"Select an enabled member or viewer."))}
    let mut net=h.network.lock().map_err(|_|INTERNAL)?;
    let n=net.as_mut().filter(|n|n.info.pairing).ok_or(GONE)?;
    if n.info.paused{return Err((StatusCode::CONFLICT,"Resume sharing before inviting another device."))}
    let remaining=n.scope.remaining().as_secs();
    if remaining==0{return Err(GONE)}
    let ip=match n.info.guests.as_slice(){
        []=>None,
        [single] if input.ip.is_none()=>Some(single.ip),
        guests=>Some(guests.iter().find(|g|Some(g.ip)==input.ip).ok_or(GONE)?.ip)
    };
    if n.info.tunnel.is_some()&&(input.instant||!tunnel::viewer(&db,Some(&input.user))?){
        return Err((StatusCode::BAD_REQUEST,"Use a Viewer with a password and a pairing code on temporary links."))
    }
    if input.instant&&!instant_allowed(&db,&input.user)?{
        return Err((StatusCode::BAD_REQUEST,"Instant access requires a Viewer without two-step login. Choose Password required."))
    }
    let mut ticket=n.registry.issue(input.user,label.into(),ip)?;
    if input.instant{
        ticket.code=random(32);
        ticket.seconds=TTL;
        let entry=n.registry.entries.last_mut().ok_or(INTERNAL)?;
        entry.instant=true;
        entry.secret=digest(&ticket.code);
    }
    ticket.seconds=ticket.seconds.min(remaining);
    Ok(Json(ticket))
}
pub async fn list(State(h):State<Shared>,headers:HeaderMap)->Result<Json<Vec<Record>>,Failure>{
    owner(&h,&headers)?;
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let saved=db.prepare("SELECT id FROM home_viewers WHERE until>unixepoch()").map_err(|_|INTERNAL)?
        .query_map([],|r|r.get::<_,String>(0)).map_err(|_|INTERNAL)?.collect::<Result<Vec<_>,_>>().map_err(|_|INTERNAL)?;
    let mut net=h.network.lock().map_err(|_|INTERNAL)?;
    let n=net.as_mut().filter(|n|n.info.pairing).ok_or(GONE)?;
    n.registry.prune();
    // Only live sessions for this browser approval. Never expose bearer tokens.
    let mut sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    sessions.retain(|_,p|p.live());
    let mut activity=HashMap::new();
    for (key,p) in sessions.iter(){
        if !p.remote||n.tv.pending_token(key){continue}
        if let Some(id)=p.browser.as_deref(){
            let row=activity.entry(id).or_insert((0usize,u64::MAX));
            row.0+=1;
            row.1=row.1.min(p.seen.elapsed().as_secs());
        }
    }
    Ok(Json(n.registry.entries.iter().rev().map(|e|Record{delegate:n.tv.delegated(&e.id,&sessions),remembered:saved.contains(&e.id),ip:e.ip,
        eligible:matches!(n.scope,internet::Scope::Lan(..))&&sessions.values().any(|p|p.browser.as_deref()==Some(&e.id)&&p.role=="viewer"&&p.ip.is_none()),
        trusted:sessions.values().any(|p|p.browser.as_deref()==Some(&e.id)&&p.trusted),
        sessions:activity.get(e.id.as_str()).map_or(0,|r|r.0),
        seen:activity.get(e.id.as_str()).map(|r|r.1),
        id:e.id.clone(),user:e.user.clone(),label:e.label.clone(),paired:e.paired,
        seconds:if e.paired{0}else{e.seconds().min(n.scope.remaining().as_secs())}
    }).collect()))
}
// Extend only a single, already authenticated LAN viewer. No automatic trust on later logins.
pub async fn trust_viewer(State(h):State<Shared>,headers:HeaderMap,Json(input):Json<Remove>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let net=h.network.lock().map_err(|_|INTERNAL)?;
    let n=net.as_ref().filter(|n|matches!(n.scope,internet::Scope::Lan(..))&&n.info.pairing).ok_or(GONE)?;
    if !n.registry.entries.iter().any(|e|e.id==input.id&&e.paired){return Err(GONE)}
    let mut sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    let mut matches=sessions.iter_mut().filter(|(_,p)|p.live()&&p.browser.as_ref()==Some(&input.id));
    let (bearer,p)=matches.next().ok_or(GONE)?;
    if matches.next().is_some()||!p.remote||p.role!="viewer"||p.ip.is_some(){return Err(FORBIDDEN)}
    if input.remember{
        let (cert,key)=n.identity.as_ref().ok_or(GONE)?;
        let e=n.registry.entries.iter().find(|e|e.id==input.id&&e.user==p.user&&e.paired).ok_or(GONE)?;
        if n.tv.pending_token(bearer){return Err(GONE)}
        let until=now()+MONTH;
        db.execute("INSERT OR REPLACE INTO home_viewers(id,user,label,cookie,session,until,address,cert,private)
            VALUES(?1,?2,?3,?4,?5,?6,?7,?8,?9)",params![e.id,e.user,e.label,e.secret,digest(bearer),i64::try_from(until).map_err(|_|INTERNAL)?,n.info.url.trim_start_matches("https://"),cert,key]).map_err(|_|INTERNAL)?;
        p.until=Some(until);
    }
    p.trusted=true;
    Ok(StatusCode::NO_CONTENT)
}
pub async fn end_sessions(State(h):State<Shared>,headers:HeaderMap,Json(input):Json<Remove>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let net=h.network.lock().map_err(|_|INTERNAL)?;
    let n=net.as_ref().ok_or(GONE)?;
    if !n.registry.entries.iter().any(|e|e.id==input.id&&e.paired){return Err(GONE)}
    db.execute("DELETE FROM home_viewers WHERE id=?1",[&input.id]).map_err(|_|INTERNAL)?;
    h.sessions.lock().map_err(|_|INTERNAL)?.retain(|_,p|p.browser.as_deref()!=Some(input.id.as_str()));
    Ok(StatusCode::NO_CONTENT)
}
pub async fn remove(State(h):State<Shared>,headers:HeaderMap,Json(input):Json<Remove>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let mut net=h.network.lock().map_err(|_|INTERNAL)?;
    let n=net.as_mut().ok_or(GONE)?;
    if input.unused_only&&n.registry.entries.iter().any(|e|e.id==input.id&&e.paired){return Ok(StatusCode::NO_CONTENT)}
    db.execute("DELETE FROM home_viewers WHERE id=?1",[&input.id]).map_err(|_|INTERNAL)?;
    n.registry.entries.retain(|e|e.id!=input.id);
    h.sessions.lock().map_err(|_|INTERNAL)?.retain(|_,p|p.browser.as_deref()!=Some(input.id.as_str()));
    Ok(StatusCode::NO_CONTENT)
}

#[test]
fn single_use_scoped_expiry(){
    let mut r=Registry::default();
    let mut headers=HeaderMap::new();
    let ticket=r.issue("alex".into(),"Phone".into(),None).unwrap();
    assert_eq!(r.pending(&ticket.id).unwrap().user,"alex");
    assert!(r.check_link(&ticket.id,"alex",Some("invalid")).is_err());
    assert!(r.check_link(&ticket.id,"alex",Some(&ticket.code)).is_ok());
    assert!(r.authorize("other",Some(&ticket.code),&headers).is_err());
    let (id,cookie)=r.authorize("alex",Some(&ticket.code),&headers).unwrap();
    assert_eq!(id,ticket.id);
    assert!(r.pending(&ticket.id).is_err());
    assert!(r.authorize("alex",Some(&ticket.code),&headers).is_err());
    headers.insert(header::COOKIE,cookie.unwrap().split(';').next().unwrap().parse().unwrap());
    assert_eq!(r.authorize("alex",None,&headers).unwrap().0,id);
    assert!(r.authorize("other",None,&headers).is_err());
    r.forget("alex");
    assert!(r.authorize("alex",None,&headers).is_err());
    let expired=r.issue("alex".into(),"Late".into(),None).unwrap();
    r.entries[0].issued-=Duration::from_secs(LAN_TTL+1);
    assert!(r.pending(&expired.id).is_err());
    let expired=r.issue("alex".into(),"Late".into(),None).unwrap();
    r.entries[0].created-=Duration::from_secs(LAN_TTL+1);
    assert!(r.authorize("alex",Some(&expired.code),&headers).is_err());
}
#[tokio::test(flavor="multi_thread",worker_threads=2)]
async fn remembered_viewer_restart(){
    use std::net::Ipv4Addr;
    let db=Connection::open_in_memory().unwrap();
    init(&db).unwrap();
    db.execute("INSERT INTO owner VALUES(1,'Test','owner','unused')",[]).unwrap();
    db.execute_batch("INSERT INTO people(user,role,hash) VALUES('tv','viewer','unused')").unwrap();
    let make=|db:Connection| Arc::new(Hub{parties:Mutex::default(),security:security::Guard::load(&db).unwrap(),key:None,network:Mutex::default(),started:Instant::now(),db:Mutex::new(db),sessions:Mutex::default(),attempts:Mutex::default(),busy:Arc::new(tokio::sync::Semaphore::new(1))});
    let mut h=make(db);
    let address=Ipv4Addr::LOCALHOST;
    let scope=internet::Scope::Lan(address,Ipv4Addr::BROADCAST);
    network::listen(h.clone(),address.into(),address.into(),scope,0,true,false).await.unwrap();
    let (id,pin,port)={
        let mut guard=h.network.lock().unwrap();
        let n=guard.as_mut().unwrap();
        let invitation=n.registry.issue("tv".into(),"Test TV".into(),None).unwrap();
        assert_eq!(invitation.seconds,1800);
        let (id,_)=n.registry.authorize("tv",Some(&invitation.code),&HeaderMap::new()).unwrap();
        (id,n.info.fingerprint.clone(),n.info.url.split(':').next_back().unwrap().parse::<u16>().unwrap())
    };
    let principal_for=|remote:bool|Principal{media_only:false,until:None,timer:timeouts::Timer::new(Default::default()),trusted:false,audio:None,playback:None,seen:Instant::now(),ip:None,created:Instant::now(),role:if remote{"viewer"}else{"owner"}.into(),user:if remote{"tv"}else{"owner"}.into(),remote,browser:remote.then(||id.clone())};
    let bearer=random(32);
    let mut owner_headers=HeaderMap::new();
    owner_headers.insert(header::AUTHORIZATION,"Bearer local".parse().unwrap());
    let mut tv=HeaderMap::new();
    tv.insert(header::AUTHORIZATION,format!("Bearer {bearer}").parse().unwrap());
    tv.insert("x-hostia-lan",pin.parse().unwrap());
    h.sessions.lock().unwrap().insert("local".into(),principal_for(false));
    h.sessions.lock().unwrap().insert(bearer.clone(),principal_for(true));
    let input=||Json(Remove{id:id.clone(),remember:true,unused_only:false});
    trust_viewer(State(h.clone()),owner_headers.clone(),input()).await.unwrap();
    let current=status(State(h.clone()),owner_headers.clone()).await.unwrap().0;
    assert!(current.sharing);
    assert_eq!(current.guest_activity.unwrap().recent_sessions,Some(1));
    // Quiet sessions stay approved. They never determine the sharing switch.
    h.sessions.lock().unwrap().get_mut(&bearer).unwrap().seen-=Duration::from_secs(16);
    let quiet=status(State(h.clone()),owner_headers.clone()).await.unwrap().0;
    assert!(quiet.sharing);
    assert_eq!(quiet.guest_activity.unwrap().recent_sessions,Some(0));
    let db=h.db.lock().unwrap();
    let saved:Vec<u8>=db.query_row("SELECT session FROM home_viewers",[],|r|r.get(0)).unwrap();
    assert_eq!(saved,digest(&bearer));
    drop(db);
    // Simulate process exit. Only the database moves to the next hub.
    network::shutdown(h.network.lock().unwrap().take().unwrap());
    let db=std::mem::replace(&mut *h.db.lock().unwrap(),Connection::open_in_memory().unwrap());
    h=make(db);
    h.sessions.lock().unwrap().insert("local".into(),principal_for(false));
    let off=status(State(h.clone()),owner_headers.clone()).await.unwrap().0;
    assert!(!off.sharing);
    let counts=off.guest_activity.unwrap();
    assert_eq!((counts.remembered_devices,counts.recent_sessions),(Some(1),Some(0)));
    h.sessions.lock().unwrap().clear();
    tokio::time::sleep(Duration::from_millis(150)).await;
    network::listen(h.clone(),address.into(),address.into(),scope,port,true,false).await.unwrap();
    assert_eq!(h.network.lock().unwrap().as_ref().unwrap().info.fingerprint,pin);
    let mut wrong=tv.clone();
    wrong.insert("x-hostia-lan","changed".parse().unwrap());
    resume(&h,&wrong).unwrap();
    assert!(h.sessions.lock().unwrap().is_empty());
    resume(&h,&tv).unwrap();
    assert_eq!(principal(&h,&tv).unwrap().role,"viewer");
    h.sessions.lock().unwrap().insert("local".into(),principal_for(false));
    end_sessions(State(h.clone()),owner_headers.clone(),input()).await.unwrap();
    resume(&h,&tv).unwrap();
    assert!(principal(&h,&tv).is_err());
    h.sessions.lock().unwrap().insert(bearer.clone(),principal_for(true));
    trust_viewer(State(h.clone()),owner_headers.clone(),input()).await.unwrap();
    remove(State(h.clone()),owner_headers,input()).await.unwrap();
    resume(&h,&tv).unwrap();
    assert!(principal(&h,&tv).is_err());
    assert!(identity(&h.db.lock().unwrap(),&format!("{address}:{port}")).unwrap().is_none());
    network::shutdown(h.network.lock().unwrap().take().unwrap());
}
