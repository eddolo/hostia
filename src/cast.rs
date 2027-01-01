//! One latest image per receiver, never persisted.
use super::*;
pub mod browser;
use axum::{body::Bytes,extract::Path,response::{IntoResponse,Response}};
use rand::Rng;

#[derive(Default)]
pub struct Rooms(HashMap<String,Room>);
struct TabGrant { owner:String,issued:Instant,ticket:Option<String>,key:Option<String> }
struct Room {
    tab:Option<TabGrant>,
    interactive:bool,label:String,control:Option<browser::Control>,
    tv:String, sender:Option<String>, opened:Instant, seen:Instant,
    remote:Option<MirrorRemote>,
    audio:Vec<u8>,frame:Option<(Instant,Bytes)>
}
const GONE:Failure=(StatusCode::GONE,"Cast ended. Open Cast on the TV and use the new code.");
fn access<T>(h:&Hub,headers:&HeaderMap,tv:bool,f:impl FnOnce(&mut Rooms)->Result<T,Failure>)->Result<T,Failure>{
    if tv {
        if !principal(h,headers)?.remote{return Err(FORBIDDEN)}
    }else{owner(h,headers)?;}
    let mut network=h.network.lock().map_err(|_|INTERNAL)?;
    let n=network.as_mut().ok_or(GONE)?;
    if n.info.paused||h.security.locked()||!matches!(n.scope,internet::Scope::Lan(..))||
       (tv&&headers.get("x-hostia-lan").and_then(|v|v.to_str().ok())!=Some(n.info.fingerprint.as_str())){
        return Err(FORBIDDEN)
    }
    {
        let sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
        n.cast.0.retain(|_,r|r.seen.elapsed().as_secs()<10&&sessions.get(&r.tv).is_some_and(|p|p.live())&&
            match &r.frame{
                Some((at,_))=>at.elapsed().as_secs()<8&&r.sender.as_ref().is_some_and(|s|sessions.get(s).is_some_and(|p|p.live())),
                None=>r.opened.elapsed().as_secs()<if r.interactive{600}else{120}
            });
    }
    f(&mut n.cast)
}
pub async fn open(State(h):State<Shared>,headers:HeaderMap)->Result<Json<String>,Failure>{
    create(h,headers,false)
}
pub async fn ready(State(h):State<Shared>,headers:HeaderMap)->Result<Json<String>,Failure>{
    create(h,headers,true)
}
pub async fn receivers(State(h):State<Shared>,headers:HeaderMap)->Result<Json<serde_json::Value>,Failure>{
    access(&h,&headers,false,|rooms|{
        let mut list=rooms.0.iter().filter(|(_,r)|r.interactive&&r.sender.is_none())
            .map(|(id,r)|serde_json::json!({"id":id,"name":r.label})).collect::<Vec<_>>();
        list.sort_by_key(|v|v["name"].as_str().unwrap_or_default().to_owned());
        Ok(Json(serde_json::json!({"devices":list,"browser":browser::available()})))
    })
}
fn create(h:Shared,headers:HeaderMap,interactive:bool)->Result<Json<String>,Failure>{
    let label=if interactive{
        let p=principal(&h,&headers)?;
        let net=h.network.lock().map_err(|_|INTERNAL)?;
        let n=net.as_ref().filter(|n|n.info.pairing).ok_or(FORBIDDEN)?;
        let id=p.browser.as_deref().ok_or(FORBIDDEN)?;
        format!("{} · {} · {}",n.registry.label(id).ok_or(FORBIDDEN)?,p.user,&id[..4.min(id.len())])
    }else{String::new()};
    let code=access(&h,&headers,true,|rooms|{
        let tv=token(&headers);
        rooms.0.retain(|_,r|r.tv!=tv);
        if rooms.0.len()>=16{return Err(LIMIT)}
        let code=if interactive{pairing::random(16)}else{format!("{:08}",OsRng.gen_range(0..100000000u32))};
        if rooms.0.contains_key(&code){return Err(LIMIT)}
        rooms.0.insert(code.clone(),Room{tab:None,interactive,label,remote:None,control:None,tv:tv.into(),sender:None,opened:Instant::now(),seen:Instant::now(),audio:Vec::new(),frame:None});
        Ok(code)
    })?;
    let weak=Arc::downgrade(&h);
    let key=code.clone();
    tokio::spawn(async move{
        loop{
            tokio::time::sleep(Duration::from_secs(5)).await;
            let Some(h)=weak.upgrade() else{break};
            let Ok(mut network)=h.network.lock() else{break};
            let Some(n)=network.as_mut() else{break};
            let Some(room)=n.cast.0.get(&key) else{break};
            if room.seen.elapsed().as_secs()>=10||room.frame.as_ref().is_some_and(|(at,_)|at.elapsed().as_secs()>=8){
                n.cast.0.remove(&key);break
            }
        }
    });
    Ok(Json(code))
}
// Only the authenticated Windows dashboard may open the fixed loopback page.
pub async fn launch(State(h):State<Shared>,headers:HeaderMap,Path((code,engine)):Path<(String,String)>)->Result<StatusCode,Failure>{
    if headers.get(header::ORIGIN).and_then(|v|v.to_str().ok())!=Some(DESKTOP)||!cfg!(windows){return Err(FORBIDDEN)}
    owner(&h,&headers)?;
    let file=match engine.as_str(){
        "chrome"=>"Google/Chrome/Application/chrome.exe",
        "edge"=>"Microsoft/Edge/Application/msedge.exe",
        _=>return Err(FORBIDDEN)
    };
    let exe=["ProgramW6432","ProgramFiles","ProgramFiles(x86)","LOCALAPPDATA"].iter()
        .filter_map(std::env::var_os).map(|p|std::path::PathBuf::from(p).join(file))
        .find(|p|p.is_file()).ok_or((StatusCode::NOT_FOUND,"Browser unavailable"))?;
    let ticket=pairing::random(32);
    access(&h,&headers,false,|rooms|{
        let room=rooms.0.get_mut(&code).ok_or(GONE)?;
        if room.sender.is_some()||room.control.is_some()||room.tab.as_ref().is_some_and(|t|t.owner!=token(&headers)&&t.issued.elapsed().as_secs()<120){return Err(FORBIDDEN)}
        std::process::Command::new(exe).arg(format!("{LOCAL}/#cast={ticket}")).spawn().map_err(|_|INTERNAL)?;
        room.tab=Some(TabGrant{owner:token(&headers).into(),issued:Instant::now(),ticket:Some(ticket),key:None});
        Ok(StatusCode::NO_CONTENT)
    })
}
pub async fn claim(State(h):State<Shared>,headers:HeaderMap)->Result<Json<serde_json::Value>,Failure>{
    if headers.get(header::ORIGIN).and_then(|v|v.to_str().ok())!=Some(LOCAL){return Err(FORBIDDEN)}
    let mut net=h.network.lock().map_err(|_|INTERNAL)?;
    let n=net.as_mut().filter(|n|!n.info.paused&&!h.security.locked()).ok_or(GONE)?;
    for (id,r) in &mut n.cast.0{
        if let Some(t)=r.tab.as_mut(){
            if t.ticket.as_deref()==Some(token(&headers))&&t.issued.elapsed().as_secs()<120&&r.sender.is_none(){
                t.ticket=None;
                let key=pairing::random(32);
                t.key=Some(key.clone());
                return Ok(Json(serde_json::json!({"id":id,"name":r.label,"key":key})))
            }
        }
    }
    Err(GONE)
}
pub async fn send(State(h):State<Shared>,headers:HeaderMap,Path(code):Path<String>,body:Bytes)->Result<Response,Failure>{
    // Resolve a scoped sender only here. Recheck the key under the room lock
    // after normal owner/session verification, including on every frame.
    let mut auth=headers.clone();
    let scoped=headers.get(header::AUTHORIZATION).and_then(|v|v.to_str().ok()).and_then(|v|v.strip_prefix("Cast "));
    if let Some(key)=scoped{
        if headers.get(header::ORIGIN).and_then(|v|v.to_str().ok())!=Some(LOCAL){return Err(FORBIDDEN)}
        let net=h.network.lock().map_err(|_|INTERNAL)?;
        let t=net.as_ref().and_then(|n|n.cast.0.get(&code)).and_then(|r|r.tab.as_ref()).filter(|t|t.key.as_deref()==Some(key)).ok_or(GONE)?;
        auth.insert(header::AUTHORIZATION,format!("Bearer {}",t.owner).parse().map_err(|_|INTERNAL)?);
    }
    access(&h,&auth,false,|rooms|{
        let room=rooms.0.get_mut(&code).ok_or(GONE)?;
        if let Some(key)=scoped{
            if !room.tab.as_ref().is_some_and(|t|t.key.as_deref()==Some(key)&&t.owner==token(&auth)&&(room.frame.is_some()||t.issued.elapsed().as_secs()<120)){return Err(GONE)}
        }else if !body.is_empty()&&room.sender.is_none(){room.tab=None}
        if room.sender.as_deref().is_some_and(|s|s!=token(&auth)){return Err(FORBIDDEN)}
        if body.is_empty(){rooms.0.remove(&code);}
        else{
            if room.control.is_some(){return Err(FORBIDDEN)}
            // Optional HTA1 envelope: big-endian byte length, 24 kHz mono PCM16LE, JPEG.
            let (pcm,body)=if body.starts_with(b"HTA1"){
                let invalid=(StatusCode::BAD_REQUEST,"Invalid tab audio.");
                if body.len()<8{return Err(invalid)}
                let n=u32::from_be_bytes(body[4..8].try_into().unwrap()) as usize;
                if n>24000||n%2!=0||body.len()<8+n{return Err(invalid)}
                (Some(body.slice(8..8+n)),body.slice(8+n..))
            }else{(None,body)};
            if !body.starts_with(&[255,216,255]){return Err((StatusCode::BAD_REQUEST,"Expected a JPEG frame."))}
            if let Some(pcm)=pcm{
                if room.audio.len()+pcm.len()>24000{room.audio.clear()}
                room.audio.extend_from_slice(&pcm);
            }else{room.audio.clear()}
            if room.interactive && headers.get("content-type").is_some_and(|v|v=="application/x-hostia-controls"){
                if room.remote.is_none(){
                    room.remote=Some(MirrorRemote{pointer:false,key:None,last:Instant::now(),queue:Default::default()});
                }
            }else{room.remote=None}
            room.sender=Some(token(&auth).into());
            room.frame=Some((Instant::now(),body));
        }
        let state=rooms.0.get(&code).and_then(|r|r.remote.as_ref()).map_or("off",MirrorRemote::status);
        Ok((StatusCode::NO_CONTENT,[("x-hostia-remote",state)]).into_response())
    })
}
pub async fn receive(State(h):State<Shared>,headers:HeaderMap,Path(code):Path<String>,method:Method)->Result<Response,Failure>{
    let mut remote=None;
    let mut response=access(&h,&headers,true,|rooms|{
        let room=rooms.0.get_mut(&code).ok_or(GONE)?;
        if room.tv!=token(&headers){return Err(FORBIDDEN)}
        if method==Method::POST{rooms.0.remove(&code);return Ok(StatusCode::NO_CONTENT.into_response())}
        room.seen=Instant::now();
        if room.control.is_none(){remote=Some(room.remote.as_ref().map_or("off",MirrorRemote::status));}
        Ok(match room.frame.take(){
            None=>StatusCode::NO_CONTENT.into_response(),
            Some((at,data))=>{
                room.frame=Some((at,Bytes::new()));
                if data.is_empty(){return Ok(StatusCode::NO_CONTENT.into_response())}
                if room.control.is_some(){
                    let mut frame=b"HTB1".to_vec();frame.extend_from_slice(&data);
                    return Ok(([(header::CONTENT_TYPE,"application/octet-stream"),(header::CACHE_CONTROL,"no-store")],frame).into_response())
                }
                let pcm=std::mem::take(&mut room.audio);
                let pointer=headers.get("x-hostia-pointer").is_some_and(|v|v=="1")&&room.remote.as_ref().is_some_and(|r|r.status()=="pointer");
                if pointer||!pcm.is_empty()&&headers.get("x-hostia-audio").is_some_and(|v|v=="1"){
                    let mut packet=Vec::with_capacity(data.len()+8+pcm.len());
                    packet.extend_from_slice(if pointer{b"HTP1"}else{b"HTA1"});
                    packet.extend_from_slice(&(pcm.len() as u32).to_be_bytes());
                    packet.extend_from_slice(&pcm);
                    packet.extend_from_slice(&data);
                    return Ok(([(header::CONTENT_TYPE,"application/octet-stream"),(header::CACHE_CONTROL,"no-store")],packet).into_response())
                }
                ([(header::CONTENT_TYPE,"image/jpeg"),(header::CACHE_CONTROL,"no-store")],data).into_response()
            }
        })
    })?;
    if let Some(status)=remote{
        response.headers_mut().insert("x-hostia-remote",axum::http::HeaderValue::from_static(status));
    }
    Ok(response)
}

// Local companion only receives a short allowlist of player commands. It has
// no hub account, receiver identifiers, media data or browser credentials.
struct MirrorRemote {
    pointer:bool,key:Option<String>,last:Instant,queue:std::collections::VecDeque<(Instant,String)>
}
impl MirrorRemote {
    fn status(&self)->&'static str{
        match self.key {
            Some(_) if self.last.elapsed().as_secs()<4=>if self.pointer{"pointer"}else{"connected"},
            Some(_)=>"disconnected",
            None if self.last.elapsed().as_secs()>=90=>"expired",
            None=>"waiting"
        }
    }
    fn push(&mut self,action:String,x:u16,y:u16,text:String)->Result<(),Failure>{
        if self.key.is_none()||self.last.elapsed().as_secs()>=4{return Err(GONE)}
        let action=match action.as_str(){
            "play"|"previous10"|"next10"|"up"|"down"|"mute"=>action,
            "move"|"click" if self.pointer=>format!("{action}:{x}:{y}"),
            "search" if self.pointer&&text.len()<=500=>format!("search:{text}"),
            "hide" if self.pointer=>action,
            _=>return Err(FORBIDDEN)
        };
        if action.starts_with("move:")&&self.queue.back().is_some_and(|(_,a)|a.starts_with("move:")){self.queue.pop_back();}
        if self.queue.len()>=6{return Err(LIMIT)}
        self.queue.push_back((Instant::now(),action));Ok(())
    }
}
pub async fn companion(State(h):State<Shared>,headers:HeaderMap)->Result<Json<Vec<String>>,Failure>{
    let key=headers.get("x-hostia-companion").and_then(|v|v.to_str().ok())
        .filter(|v|v.len()==64&&v.bytes().all(|b|b.is_ascii_hexdigit())).ok_or(FORBIDDEN)?;
    let join=headers.get("x-hostia-join").is_some_and(|v|v=="1");
    let mut network=h.network.lock().map_err(|_|INTERNAL)?;
    let n=network.as_mut().filter(|n|!n.info.paused&&n.info.pairing&&matches!(n.scope,internet::Scope::Lan(..))).ok_or(GONE)?;
    if h.security.locked(){return Err(FORBIDDEN)}
    let sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    let mut available=n.cast.0.values_mut().filter(|r|r.seen.elapsed().as_secs()<4&&
        r.frame.as_ref().is_some_and(|(at,_)|at.elapsed().as_secs()<3)&&
        sessions.get(&r.tv).is_some_and(|s|s.live())&&
        r.sender.as_ref().is_some_and(|s|sessions.get(s).is_some_and(|p|p.live())))
        .filter_map(|r|r.remote.as_mut());
    if join{
        let remote=available.next().ok_or(GONE)?;
        if available.next().is_some()||remote.last.elapsed().as_secs()>=90||remote.key.is_some(){return Err(FORBIDDEN)}
        remote.pointer=headers.get("x-hostia-pointer").is_some_and(|v|v=="1");
        remote.key=Some(key.to_string());
        remote.last=Instant::now();
        return Ok(Json(Vec::new()))
    }
    let remote=available.find(|r|r.key.as_deref()==Some(key)&&r.last.elapsed().as_secs()<4).ok_or(GONE)?;
    remote.last=Instant::now();
    Ok(Json(remote.queue.drain(..).filter(|(at,_)|at.elapsed().as_millis()<900).map(|(_,s)|s).collect()))
}
