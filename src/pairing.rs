use rand::RngCore;
use std::net::IpAddr;
use super::*;
use sha2::{Digest,Sha256};

const TTL:u64=300;
const GONE:Failure=(StatusCode::CONFLICT,"Sharing changed. Refresh Network and try again.");
const REQUIRED:Failure=(StatusCode::UNAUTHORIZED,"Pair this browser with a new code from the hub owner. Check the account and code.");
pub fn random(size:usize)->String{
    let mut buf=vec![0u8;size];
    OsRng.fill_bytes(&mut buf);
    buf.iter().map(|b|format!("{b:02x}")).collect()
}
fn digest(text:&str)->[u8;32]{Sha256::digest(text.as_bytes()).into()}
fn cookie_name(user:&str)->String{
    let suffix:String=digest(user)[..12].iter().map(|b|format!("{b:02x}")).collect();
    format!("__Host-hostia-{suffix}")
}
#[derive(Default)]
pub struct Registry {entries:Vec<Entry>}
struct Entry {ip:Option<IpAddr>,
    id:String,user:String,label:String,created:Instant,issued:std::time::SystemTime,
    secret:[u8;32],paired:bool
}
#[derive(Serialize)]
pub struct Record {trusted:bool,eligible:bool,sessions:usize,seen:Option<u64>,ip:Option<IpAddr>,id:String,user:String,label:String,paired:bool,seconds:u64}
#[derive(Deserialize)]
pub struct Issue {ip:Option<IpAddr>,user:String,label:String}
#[derive(Serialize)]
pub struct Ticket {id:String,code:String,seconds:u64}
#[derive(Deserialize)]
pub struct Remove {id:String}

impl Entry {
    fn seconds(&self)->u64{
        let elapsed=self.created.elapsed().max(self.issued.elapsed().unwrap_or(Duration::from_secs(TTL)));
        TTL.saturating_sub(elapsed.as_secs())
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
    if d.ip!=internet::source_ip(&headers){return Err(INACTIVE)}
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
        if user!=d.user||d.secret!=digest(code.ok_or(INACTIVE)?){return Err(INACTIVE)}
        Ok(())
    }
    pub fn forget_ip(&mut self,ip:IpAddr){self.entries.retain(|d|d.ip!=Some(ip))}
    pub fn forget(&mut self,user:&str){self.entries.retain(|d|d.user!=user)}
    fn prune(&mut self){self.entries.retain(|d|d.paired||d.seconds()>0)}
    fn issue(&mut self,user:String,label:String,ip:Option<IpAddr>)->Result<Ticket,Failure>{
        self.prune();
        if self.entries.len()>=256{return Err((StatusCode::CONFLICT,"Remove unused browsers or invitations first."))}
        let code=random(10);
        let id=random(16);
        self.entries.push(Entry{ip,id:id.clone(),user,label,secret:digest(&code),created:Instant::now(),issued:std::time::SystemTime::now(),paired:false});
        Ok(Ticket{id,code,seconds:TTL})
    }
    pub fn authorize(&mut self,user:&str,code:Option<&str>,headers:&HeaderMap)->Result<(String,Option<String>),Failure>{
        self.prune();
        let ip=internet::source_ip(headers);
        let name=cookie_name(user);
        let code=code.unwrap_or("").trim().replace([' ','-'],"").to_ascii_lowercase();
        if !code.is_empty(){
            let hash=digest(&code);
            let d=self.entries.iter_mut().find(|e|!e.paired&&e.user==user&&e.ip==ip&&e.secret==hash).ok_or(REQUIRED)?;
            let value=random(32);
            d.paired=true;
            d.created=Instant::now();
            d.secret=digest(&value);
            return Ok((d.id.clone(),Some(format!("{name}={value}; Path=/; HttpOnly; Secure; SameSite=Strict"))))
        }
        let value=headers.get_all(header::COOKIE).iter().filter_map(|s|s.to_str().ok())
            .flat_map(|s|s.split(';')).filter_map(|s|s.trim().split_once('='))
            .find(|(k,_)|*k==name).map(|(_,v)|v).ok_or(REQUIRED)?;
        let hash=digest(value);
        let d=self.entries.iter().find(|e|e.paired&&e.user==user&&e.ip==ip&&e.secret==hash).ok_or(REQUIRED)?;
        Ok((d.id.clone(),None))
    }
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
    let remaining=n.scope.remaining().as_secs();
    if remaining==0{return Err(GONE)}
    let ip=match n.info.guests.as_slice(){
        []=>None,
        [single] if input.ip.is_none()=>Some(single.ip),
        guests=>Some(guests.iter().find(|g|Some(g.ip)==input.ip).ok_or(GONE)?.ip)
    };
    let mut ticket=n.registry.issue(input.user,label.into(),ip)?;
    ticket.seconds=ticket.seconds.min(remaining);
    Ok(Json(ticket))
}
pub async fn list(State(h):State<Shared>,headers:HeaderMap)->Result<Json<Vec<Record>>,Failure>{
    owner(&h,&headers)?;
    let mut net=h.network.lock().map_err(|_|INTERNAL)?;
    let n=net.as_mut().filter(|n|n.info.pairing).ok_or(GONE)?;
    n.registry.prune();
    // Only live sessions for this browser approval. Never expose bearer tokens.
    let mut sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    sessions.retain(|_,p|p.live());
    let mut activity=HashMap::new();
    for p in sessions.values(){
        if let Some(id)=p.browser.as_deref(){
            let row=activity.entry(id).or_insert((0usize,u64::MAX));
            row.0+=1;
            row.1=row.1.min(p.seen.elapsed().as_secs());
        }
    }
    Ok(Json(n.registry.entries.iter().rev().map(|e|Record{ip:e.ip,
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
    let net=h.network.lock().map_err(|_|INTERNAL)?;
    let n=net.as_ref().filter(|n|matches!(n.scope,internet::Scope::Lan(..))&&n.info.pairing).ok_or(GONE)?;
    if !n.registry.entries.iter().any(|e|e.id==input.id&&e.paired){return Err(GONE)}
    let mut sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    let mut matches=sessions.values_mut().filter(|p|p.live()&&p.browser.as_ref()==Some(&input.id));
    let p=matches.next().ok_or(GONE)?;
    if matches.next().is_some()||!p.remote||p.role!="viewer"||p.ip.is_some(){return Err(FORBIDDEN)}
    p.trusted=true;
    Ok(StatusCode::NO_CONTENT)
}
pub async fn end_sessions(State(h):State<Shared>,headers:HeaderMap,Json(input):Json<Remove>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    let net=h.network.lock().map_err(|_|INTERNAL)?;
    let n=net.as_ref().ok_or(GONE)?;
    if !n.registry.entries.iter().any(|e|e.id==input.id&&e.paired){return Err(GONE)}
    h.sessions.lock().map_err(|_|INTERNAL)?.retain(|_,p|p.browser.as_deref()!=Some(input.id.as_str()));
    Ok(StatusCode::NO_CONTENT)
}
pub async fn remove(State(h):State<Shared>,headers:HeaderMap,Json(input):Json<Remove>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    let mut net=h.network.lock().map_err(|_|INTERNAL)?;
    let n=net.as_mut().ok_or(GONE)?;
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
    r.entries[0].issued-=Duration::from_secs(TTL+1);
    assert!(r.pending(&expired.id).is_err());
    let expired=r.issue("alex".into(),"Late".into(),None).unwrap();
    r.entries[0].created-=Duration::from_secs(TTL+1);
    assert!(r.authorize("alex",Some(&expired.code),&headers).is_err());
}
