//! Short-lived phone sign-in for a TV on the same LAN. No third-party service.
use super::*;
use rand::Rng;

const INVALID:Failure=(StatusCode::GONE,"TV request expired or cancelled. Open a new QR code on the TV.");
const TTL:Duration=Duration::from_secs(600);
const UNAVAILABLE:Failure=(StatusCode::FORBIDDEN,"Phone sign-in requires local network sharing.");
#[derive(Default)]
pub struct Requests(HashMap<String,Pending>);
struct Pending{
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
    if h.security.locked()||!matches!(n.scope,internet::Scope::Lan(..))||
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
    let cookie=headers.get(header::COOKIE).filter(|v|v.len()<=160).cloned();
    let ticket=access(&h,&headers,|requests|{
        if requests.0.len()>=32{return Err(LIMIT)}
        let id=pairing::random(16);
        let secret=pairing::random(32);
        let digits=format!("{:06}",OsRng.gen_range(0..1_000_000u32));
        requests.0.insert(id.clone(),Pending{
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
    let Approval{id,digits,credentials}=input;
    let user=credentials.user.trim().to_owned();
    let cookie=access(&h,&headers,|requests|{
        let p=requests.0.get_mut(&id).ok_or(INVALID)?;
        if p.approving||p.grant.is_some()||p.tries>=4{return Err(INVALID)}
        p.tries+=1;
        if digits!=p.digits{return Err((StatusCode::BAD_REQUEST,"Check the six digits shown on the TV."))}
        p.approving=true;
        Ok(p.cookie.clone())
    })?;
    // Never pair the phone or borrow its existing browser approval.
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
        if let Some(g)=requests.lookup(&proof)?.grant.take(){
            h.sessions.lock().map_err(|_|INTERNAL)?.remove(&g.token);
        }
        requests.0.remove(&proof.id);
        Ok(StatusCode::NO_CONTENT)
    })
}

#[test]
fn tv_request_deadline(){
    let mut request=Pending{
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
