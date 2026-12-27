//! One-use TV requests. Owner approval stays local. Delegation is per viewer session.
use super::*;
use rand::Rng;

const INVALID:Failure=(StatusCode::GONE,"TV request expired or cancelled. Open a new QR code on the TV.");
const TTL:Duration=Duration::from_secs(600);
const UNAVAILABLE:Failure=(StatusCode::FORBIDDEN,"Phone sign-in requires local network sharing.");
#[derive(Default)]
pub struct Requests(HashMap<String,Pending>,HashMap<String,[u8;32]>);
struct Pending{
    direct:bool,ip:Option<std::net::IpAddr>,
    started:Instant,wall:std::time::SystemTime,secret:String,digits:String,tries:u8,
    cookie:Option<axum::http::HeaderValue>,approving:bool,grant:Option<Grant>
}
impl Pending{
    fn live(&self)->bool{
        self.started.elapsed()<TTL&&self.wall.elapsed().is_ok_and(|age|age<TTL)
    }
}
struct Grant{user:String,token:String,cookie:Option<axum::http::HeaderValue>}
#[derive(Serialize)]
pub struct Ticket{id:String,secret:String,digits:String,seconds:u64}
impl Requests{
    pub fn cancel_pending(&mut self,sessions:&mut HashMap<String,Principal>){
        for (_,p) in self.0.drain(){
            if let Some(g)=p.grant{sessions.remove(&g.token);}
        }
    }
    pub fn forget_user(&mut self,user:&str,sessions:&HashMap<String,Principal>){
        self.0.retain(|_,p|!p.grant.as_ref().is_some_and(|g|g.user==user));
        self.1.retain(|id,_|!sessions.values().any(|p|p.user==user&&p.browser.as_ref()==Some(id)));
    }
    pub fn pending_token(&self,token:&str)->bool{
        self.0.values().any(|p|p.grant.as_ref().is_some_and(|g|g.token==token))
    }
}
#[derive(Deserialize)]
pub struct Approval{id:String,digits:String,credentials:Credentials}
#[derive(Deserialize)]
pub struct Proof{id:String,secret:String}
#[derive(Serialize)]
pub struct Answer{user:String,token:String}
fn access<T>(h:&Hub,headers:&HeaderMap,f:impl FnOnce(&mut Requests)->Result<T,Failure>)->Result<T,Failure>{
    let mut guard=h.network.lock().map_err(|_|INTERNAL)?;
    let n=guard.as_mut().ok_or(UNAVAILABLE)?;
    if n.info.paused||h.security.locked()||
        headers.get("x-hostia-lan").and_then(|v|v.to_str().ok())!=Some(n.info.fingerprint.as_str()){
        return Err(UNAVAILABLE)
    }
    // A TV that disappears before polling must not leave a usable session.
    n.tv.0.retain(|_,r|{
        if r.live(){return true}
        if let Some(g)=r.grant.take(){if let Ok(mut sessions)=h.sessions.lock(){sessions.remove(&g.token);}}
        false
    });
    f(&mut n.tv)
}
pub async fn start(State(h):State<Shared>,headers:HeaderMap)->Result<Json<Ticket>,Failure>{
    if internet::source_ip(&headers).is_some(){return Err(UNAVAILABLE)}
    begin(h,headers,false)
}
pub async fn request(State(h):State<Shared>,headers:HeaderMap)->Result<Json<Ticket>,Failure>{
    begin(h,headers,true)
}
fn begin(h:Shared,headers:HeaderMap,direct:bool)->Result<Json<Ticket>,Failure>{
    let ip=internet::source_ip(&headers);
    let cookie=headers.get(header::COOKIE).filter(|v|v.len()<=160).cloned();
    let ticket=access(&h,&headers,|requests|{
        if requests.0.len()>=32{return Err(LIMIT)}
        let id=pairing::random(16);
        let secret=pairing::random(32);
        let digits=format!("{:06}",OsRng.gen_range(0..1_000_000u32));
        if requests.0.values().any(|p|p.digits==digits){return Err(LIMIT)}
        requests.0.insert(id.clone(),Pending{direct,ip,
            started:Instant::now(),wall:std::time::SystemTime::now(),secret:secret.clone(),
            digits:digits.clone(),cookie,tries:0,approving:false,grant:None
        });
        Ok(Ticket{id,secret,digits,seconds:TTL.as_secs()})
    })?;
    let weak=Arc::downgrade(&h);
    let id=ticket.id.clone();
    tokio::spawn(async move{
        tokio::time::sleep(TTL).await;
        if let Some(h)=weak.upgrade(){
            if let Ok(mut guard)=h.network.lock(){
                if let Some(n)=guard.as_mut(){
                    if let Some(g)=n.tv.0.remove(&id).and_then(|p|p.grant){
                        if let Ok(mut sessions)=h.sessions.lock(){sessions.remove(&g.token);}
                    }
                }
            }
        }
    });
    Ok(Json(ticket))
}
pub async fn approve(State(h):State<Shared>,mut headers:HeaderMap,Json(input):Json<Approval>)->Result<StatusCode,Failure>{
    if internet::source_ip(&headers).is_some(){return Err(UNAVAILABLE)}
    let Approval{id,digits,credentials}=input;
    let user=credentials.user.trim().to_owned();
    let (cookie,direct)=access(&h,&headers,|requests|{
        let p=requests.0.get_mut(&id).ok_or(INVALID)?;
        if p.ip.is_some()||p.approving||p.grant.is_some()||p.tries>=4{return Err(INVALID)}
        p.tries+=1;
        if digits!=p.digits{return Err((StatusCode::BAD_REQUEST,"Check the six digits shown on the TV."))}
        p.approving=true;
        Ok((p.cookie.clone(),p.direct))
    })?;
    // Never pair the phone or borrow its existing browser approval.
    if direct{headers.insert("x-hostia-tv","1".parse().unwrap());}
    headers.remove(header::COOKIE);
    headers.remove(header::AUTHORIZATION);
    if let Some(value)=cookie{headers.insert(header::COOKIE,value);}
    let result=authenticate(h.clone(),credentials,false,headers.clone()).await;
    if let Err(error)=result{
        let _=access(&h,&headers,|requests|{
            if let Some(p)=requests.0.get_mut(&id){p.approving=false;}
            Ok(())
        });
        return Err(error)
    }
    let (out,Json(session))=result?;
    let token=session.token;
    let accepted=access(&h,&headers,|requests|{
        let p=requests.0.get_mut(&id).ok_or(INVALID)?;
        p.grant=Some(Grant{user,token:token.clone(),cookie:out.get(header::SET_COOKIE).cloned()});
        p.cookie=None;
        Ok(StatusCode::NO_CONTENT)
    });
    if accepted.is_err(){h.sessions.lock().map_err(|_|INTERNAL)?.remove(&token);}
    accepted
}
impl Requests{
    fn lookup(&mut self,proof:&Proof)->Result<&mut Pending,Failure>{
        self.0.get_mut(&proof.id).filter(|p|p.secret==proof.secret).ok_or(INVALID)
    }
}
pub async fn poll(State(h):State<Shared>,headers:HeaderMap,Json(proof):Json<Proof>)->Result<(HeaderMap,Json<Option<Answer>>),Failure>{
    access(&h,&headers,|requests|{
        let p=requests.lookup(&proof)?;
        if p.ip!=internet::source_ip(&headers){return Err(INVALID)}
        let mut out=HeaderMap::new();
        let Some(g)=p.grant.take() else{
            if p.tries>=4&&!p.approving{return Err(INVALID)}
            return Ok((out,Json(None)))
        };
        requests.0.remove(&proof.id);
        let sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
        if !sessions.get(&g.token).is_some_and(|s|s.remote&&s.user==g.user&&s.created.elapsed()<Duration::from_secs(3600)){return Err(INVALID)}
        if let Some(cookie)=g.cookie{out.insert(header::SET_COOKIE,cookie);}
        Ok((out,Json(Some(Answer{token:g.token,user:g.user}))))
    })
}
pub async fn cancel(State(h):State<Shared>,headers:HeaderMap,Json(proof):Json<Proof>)->Result<StatusCode,Failure>{
    access(&h,&headers,|requests|{
        let p=requests.lookup(&proof)?;
        if p.ip!=internet::source_ip(&headers){return Err(INVALID)}
        if let Some(g)=p.grant.take(){
            h.sessions.lock().map_err(|_|INTERNAL)?.remove(&g.token);
        }
        requests.0.remove(&proof.id);
        Ok(StatusCode::NO_CONTENT)
    })
}

#[test]
fn tv_request_deadline(){
    let mut request=Pending{direct:false,ip:None,
        started:Instant::now(),wall:std::time::SystemTime::now(),secret:pairing::random(32),
        digits:"012345".to_owned(),cookie:None,tries:0,approving:false,grant:None
    };
    assert!(request.live());
    request.started-=TTL;
    assert!(!request.live());
    request.started=Instant::now();
    request.wall-=TTL;
    assert!(!request.live());
}

#[derive(Serialize)]
pub struct Row{id:String,digits:String,ip:Option<std::net::IpAddr>}
#[derive(Serialize)]
pub struct Queue{rows:Vec<Row>,viewers:Vec<String>}
#[derive(Deserialize)]
pub struct Choice{id:String,action:String,user:Option<String>,digits:Option<String>,hour:Option<bool>}
#[derive(Deserialize)]
pub struct Permission{id:String,allow:bool}

impl Requests{
    pub fn delegated(&self,id:&str,sessions:&HashMap<String,Principal>)->bool{
        self.1.get(id).is_some_and(|hash|sessions.iter().any(|(key,p)|
            p.browser.as_deref()==Some(id)&&p.remote&&p.live()&&p.role=="viewer"&&pairing::digest(key)==*hash))
    }
    pub fn forget_ip(&mut self,ip:std::net::IpAddr){self.0.retain(|_,p|p.ip!=Some(ip));}
}
fn viewer(db:&Connection,user:&str)->Result<(),Failure>{
    let valid:bool=db.query_row("SELECT EXISTS(SELECT 1 FROM people WHERE enabled=1 AND role='viewer' AND user=?1)",[user],|r|r.get(0)).map_err(|_|INTERNAL)?;
    if !valid||factor::enabled(db,user)?{return Err((StatusCode::FORBIDDEN,"Use a dedicated enabled Viewer without two-step login, or sign in manually."))}
    Ok(())
}
pub async fn delegate(State(h):State<Shared>,headers:HeaderMap,Json(input):Json<Permission>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let mut net=h.network.lock().map_err(|_|INTERNAL)?;
    let n=net.as_mut().filter(|n|n.info.pairing&&!h.security.locked()).ok_or(FORBIDDEN)?;
    let sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    n.tv.1.retain(|id,_|sessions.values().any(|p|p.live()&&p.browser.as_ref()==Some(id)));
    if input.allow{
        let mut found=sessions.iter().filter(|(_,p)|p.live()&&p.remote&&p.browser.as_ref()==Some(&input.id));
        let (key,p)=found.next().ok_or(FORBIDDEN)?;
        if p.cinema_only()||found.next().is_some()||p.role!="viewer"||n.tv.pending_token(key){return Err(FORBIDDEN)}
        viewer(&db,&p.user)?;
        n.tv.1.insert(input.id,pairing::digest(key));
    }else{n.tv.1.remove(&input.id);}
    Ok(StatusCode::NO_CONTENT)
}
pub async fn queue(State(h):State<Shared>,headers:HeaderMap)->Result<Json<Queue>,Failure>{
    owner(&h,&headers)?;
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let net=h.network.lock().map_err(|_|INTERNAL)?;
    let mut rows=Vec::new();
    if let Some(n)=net.as_ref().filter(|n|n.info.pairing&&!h.security.locked()){
        for (id,p) in &n.tv.0{
            if p.direct&&p.live()&&!p.approving&&p.grant.is_none()&&p.tries<4{
                rows.push(Row{id:id.clone(),digits:p.digits.clone(),ip:p.ip});
            }
        }
    }
    let mut viewers=Vec::new();
    if !rows.is_empty(){
        let mut q=db.prepare("SELECT user FROM people WHERE enabled=1 AND role='viewer' AND user NOT IN (SELECT user FROM factors WHERE enabled=1) ORDER BY user").map_err(|_|INTERNAL)?;
        viewers=q.query_map([],|r|r.get(0)).map_err(|_|INTERNAL)?.collect::<Result<_,_>>().map_err(|_|INTERNAL)?;
        rows.sort_by(|a,b|a.id.cmp(&b.id));
    }
    Ok(Json(Queue{rows,viewers}))
}
#[derive(Serialize)]
pub struct Review{user:String,digits:String}
pub async fn decide(State(h):State<Shared>,headers:HeaderMap,Json(c):Json<Choice>)->Result<Json<Review>,Failure>{
    owner(&h,&headers)?;
    resolve(&h,&headers,c,false)
}
pub async fn phone(State(h):State<Shared>,headers:HeaderMap,Json(c):Json<Choice>)->Result<Json<Review>,Failure>{
    resolve(&h,&headers,c,true)
}
fn resolve(h:&Hub,headers:&HeaderMap,c:Choice,phone:bool)->Result<Json<Review>,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let mut net=h.network.lock().map_err(|_|INTERNAL)?;
    let n=net.as_mut().filter(|n|n.info.pairing&&!h.security.locked()&&!n.scope.remaining().is_zero()).ok_or(FORBIDDEN)?;
    let pending=n.tv.0.get(&c.id).filter(|p|p.direct&&p.live()&&!p.approving&&p.grant.is_none()&&p.tries<4).ok_or(INVALID)?;
    let ip=pending.ip;
    if ip.is_some()&&!n.info.guests.iter().any(|g|Some(g.ip)==ip){return Err(FORBIDDEN)}
    let digits=pending.digits.clone();
    let mut sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    sessions.retain(|_,p|p.live());
    let mut until=None;
    let user=if phone{
        if ip!=internet::source_ip(headers)||headers.get("x-hostia-lan").and_then(|v|v.to_str().ok())!=Some(&n.info.fingerprint){return Err(FORBIDDEN)}
        // Require both the paired HttpOnly browser cookie and an owner-selected live session.
        let mut allowed=sessions.iter().filter(|(key,p)|p.ip==ip&&p.remote&&p.role=="viewer"&&
            p.browser.as_ref().is_some_and(|id|n.tv.1.get(id)==Some(&pairing::digest(key))&&
                n.registry.authorize(&p.user,None,headers).is_ok_and(|(got,_)|got==*id)));
        let (_,p)=allowed.next().ok_or(FORBIDDEN)?;
        if allowed.next().is_some(){return Err(FORBIDDEN)}
        if !p.trusted{until=Some(pairing::now()+3600u64.saturating_sub(p.created.elapsed().as_secs()))}else{until=p.until}
        if c.action!="review"&&c.user.as_ref()!=Some(&p.user){return Err(FORBIDDEN)}
        p.user.clone()
    }else{c.user.unwrap_or_default()};
    let review=Review{digits,user};
    if c.action=="review"&&phone{return Ok(Json(review))}
    if c.digits.as_ref()!=Some(&review.digits){return Err(INVALID)}
    if c.action=="deny"{n.tv.0.remove(&c.id);return Ok(Json(review))}
    if c.action!="approve"{return Err(FORBIDDEN)}
    viewer(&db,&review.user)?;
    let id=n.registry.approve_tv(review.user.clone(),format!("TV {}",review.digits),ip)?;
    let token=format!("tv-{}",pairing::random(32));
    let trusted=ip.is_none()&&!c.hour.unwrap_or(false);
    sessions.insert(token.clone(),Principal{media_only:true,until,timer:timeouts::Timer::new(Default::default()),trusted,audio:None,playback:None,seen:Instant::now(),ip,created:Instant::now(),role:"viewer".into(),user:review.user.clone(),remote:true,browser:Some(id)});
    n.tv.0.get_mut(&c.id).ok_or(INVALID)?.grant=Some(Grant{user:review.user.clone(),token,cookie:None});
    n.timer.touch();
    Ok(Json(review))
}
