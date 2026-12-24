//! One latest image per receiver, never persisted.
use super::*;
pub mod browser;
use axum::{body::Bytes,extract::Path,response::{IntoResponse,Response}};
use rand::Rng;

#[derive(Default)]
pub struct Rooms(HashMap<String,Room>);
struct Room {
    interactive:bool,label:String,control:Option<browser::Control>,
    tv:String, sender:Option<String>, opened:Instant, seen:Instant,
    audio:Vec<u8>,frame:Option<(Instant,Bytes)>
}
const GONE:Failure=(StatusCode::GONE,"Cast ended. Open Cast on the TV and use the new code.");
fn access<T>(h:&Hub,headers:&HeaderMap,tv:bool,f:impl FnOnce(&mut Rooms)->Result<T,Failure>)->Result<T,Failure>{
    if tv {
        if !principal(h,headers)?.remote{return Err(FORBIDDEN)}
    }else{owner(h,headers)?;}
    let mut network=h.network.lock().map_err(|_|INTERNAL)?;
    let n=network.as_mut().ok_or(GONE)?;
    if h.security.locked()||!matches!(n.scope,internet::Scope::Lan(..))||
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
        rooms.0.insert(code.clone(),Room{interactive,label,control:None,tv:tv.into(),sender:None,opened:Instant::now(),seen:Instant::now(),audio:Vec::new(),frame:None});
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
pub async fn send(State(h):State<Shared>,headers:HeaderMap,Path(code):Path<String>,body:Bytes)->Result<StatusCode,Failure>{
    access(&h,&headers,false,|rooms|{
        let room=rooms.0.get_mut(&code).ok_or(GONE)?;
        if room.sender.as_deref().is_some_and(|s|s!=token(&headers)){return Err(FORBIDDEN)}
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
            room.sender=Some(token(&headers).into());
            room.frame=Some((Instant::now(),body));
        }
        Ok(StatusCode::NO_CONTENT)
    })
}
pub async fn receive(State(h):State<Shared>,headers:HeaderMap,Path(code):Path<String>,method:Method)->Result<Response,Failure>{
    access(&h,&headers,true,|rooms|{
        let room=rooms.0.get_mut(&code).ok_or(GONE)?;
        if room.tv!=token(&headers){return Err(FORBIDDEN)}
        if method==Method::POST{rooms.0.remove(&code);return Ok(StatusCode::NO_CONTENT.into_response())}
        room.seen=Instant::now();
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
                if !pcm.is_empty()&&headers.get("x-hostia-audio").is_some_and(|v|v=="1"){
                    let mut packet=Vec::with_capacity(data.len()+8+pcm.len());
                    packet.extend_from_slice(b"HTA1");
                    packet.extend_from_slice(&(pcm.len() as u32).to_be_bytes());
                    packet.extend_from_slice(&pcm);
                    packet.extend_from_slice(&data);
                    return Ok(([(header::CONTENT_TYPE,"application/octet-stream"),(header::CACHE_CONTROL,"no-store")],packet).into_response())
                }
                ([(header::CONTENT_TYPE,"image/jpeg"),(header::CACHE_CONTROL,"no-store")],data).into_response()
            }
        })
    })
}
