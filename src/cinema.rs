use super::*;
use axum::{body::Body, extract::Path, response::{IntoResponse, Response}};
use futures_util::stream::try_unfold;

#[derive(Clone,Deserialize,Serialize)]
#[serde(rename_all="lowercase")]
enum Source {Drive, Files, Disk}
// Keep legacy Files=0 and Drive=1 keys stable in existing databases.
impl Source {
    fn code(&self)->i64{match self{Self::Files=>0,Self::Drive=>1,Self::Disk=>2}}
    fn from_code(n:i64)->Result<Self,Failure>{match n{0=>Ok(Self::Files),1=>Ok(Self::Drive),2=>Ok(Self::Disk),_=>Err(INTERNAL)}}
    fn prefix(n:i64)->&'static str{match n{1=>"drive",2=>"disk",_=>"files"}}
}
#[derive(Clone,Deserialize,Serialize)]
pub struct Movie {source:Source,id:i64}
#[derive(Clone)]
pub struct Playback {compatible:bool,pub(super) key:String,movie:Movie}
pub(super) fn party_movie(db:&Connection,p:&Principal,v:&Playback)->Result<(i64,i64),Failure>{
    if !metadata(db,p,&v.movie)?.0.starts_with("video/"){return Err(MISSING)}
    Ok((v.movie.source.code(),v.movie.id))
}
// Room codes do not confer file access or mint a playback key.
pub(super) fn resolve_party_movie(db:&Connection,p:&Principal,(source,id):(i64,i64))->Result<Movie,Failure>{
    let movie=Movie{source:Source::from_code(source)?,id};
    if !metadata(db,p,&movie)?.0.starts_with("video/"){return Err(MISSING)}
    Ok(movie)
}

const MISSING:Failure=(StatusCode::NOT_FOUND,"Video unavailable. Refresh Cinema.");
fn metadata(db:&Connection,p:&Principal,m:&Movie)->Result<(&'static str,i64),Failure>{
    if p.cinema_only()&&!matches!(m.source,Source::Disk){return Err(FORBIDDEN)}
    let (name,size)=match m.source{
        Source::Disk=>media::video(p,m.id)?,
        Source::Drive=>drive::video(db,p,m.id)?,
        Source::Files=>db.query_row("SELECT name,length(data) FROM files WHERE id=?1",[m.id],
            |r|Ok((r.get(0)?,r.get(1)?))).optional().map_err(|_|INTERNAL)?.ok_or(MISSING)?
    };
    if size<=0{return Err(MISSING)}
    Ok((mime(&name)?,size))
}
pub fn audio(name:&str)->bool{mime(name).is_ok_and(|m|m.starts_with("audio/"))}
fn mime(name:&str)->Result<&'static str,Failure>{
    let mime=match name.rsplit_once('.').ok_or(MISSING)?.1.to_ascii_lowercase().as_str(){
        "mp4"|"m4v"=>"video/mp4","mov"=>"video/quicktime","webm"=>"video/webm",
        "mpg"|"mpeg"=>"video/mpeg","ts"|"m2ts"=>"video/mp2t",
        "wmv"=>"video/x-ms-wmv","3gp"=>"video/3gpp","flv"=>"video/x-flv",
        "ogv"=>"video/ogg","mkv"=>"video/x-matroska","avi"=>"video/x-msvideo",
        "mp3"=>"audio/mpeg","m4a"=>"audio/mp4","aac"=>"audio/aac",
        "flac"=>"audio/flac","ogg"|"opus"=>"audio/ogg","wav"=>"audio/wav",
        _=>return Err(MISSING)
    };
    Ok(mime)
}

#[derive(Deserialize)]
pub struct Update { key:String,seconds:f64,length:f64 }
#[derive(Serialize)]
pub struct Position { key:String,seconds:f64,length:f64 }

#[derive(Deserialize)]
pub struct SaveTitle { source:Source,id:i64,saved:bool }
pub async fn save_title(State(h):State<Shared>,headers:HeaderMap,Json(c):Json<SaveTitle>)->Result<StatusCode,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let p=principal(&h,&headers)?;
    if p.cinema_only()&&!matches!(c.source,Source::Disk){return Err(FORBIDDEN)}
    let drive=c.source.code();
    let sql=if c.saved{
        metadata(&db,&p,&Movie{source:c.source,id:c.id})?;
        "INSERT OR IGNORE INTO watchlist(user,drive,video) VALUES(?1,?2,?3)"
    }else{"DELETE FROM watchlist WHERE user=?1 AND drive=?2 AND video=?3"};
    db.execute(sql,params![p.user,drive,c.id]).map_err(|_|INTERNAL)?;
    Ok(StatusCode::NO_CONTENT)
}
pub async fn autoplay(State(h):State<Shared>,headers:HeaderMap)->Result<Json<bool>,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let user=principal(&h,&headers)?.user;
    let enabled=db.query_row("SELECT autoplay FROM cinema_settings WHERE user=?1",[user],|r|r.get(0))
        .optional().map_err(|_|INTERNAL)?.unwrap_or(false);
    Ok(Json(enabled))
}
pub async fn set_autoplay(State(h):State<Shared>,headers:HeaderMap,Json(enabled):Json<bool>)->Result<StatusCode,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let user=principal(&h,&headers)?.user;
    db.execute("INSERT OR REPLACE INTO cinema_settings(user,autoplay) VALUES(?1,?2)",params![user,enabled]).map_err(|_|INTERNAL)?;
    Ok(StatusCode::NO_CONTENT)
}
#[derive(Deserialize)]
pub struct Note{description:String}
pub async fn describe(State(h):State<Shared>,headers:HeaderMap,Path(m):Path<Movie>,Json(note):Json<Note>)->Result<StatusCode,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let p=principal(&h,&headers)?;
    metadata(&db,&p,&m)?;
    let drive=m.source.code();
    if p.role=="viewer"||(drive!=1&&p.role!="owner"){return Err(FORBIDDEN)}
    if drive==1{
        let creator:String=db.query_row("SELECT creator FROM folders JOIN documents ON documents.folder=folders.id WHERE documents.id=?1",
            [m.id],|r|r.get(0)).map_err(|_|INTERNAL)?;
        if creator!=p.user{return Err(FORBIDDEN)}
    }
    let text=note.description.trim();
    if text.chars().count()>500||text.chars().any(|c|c.is_control()&&c!='\n'&&c!='\r'){
        return Err((StatusCode::BAD_REQUEST,"Use plain text up to 500 characters."))
    }
    if text.is_empty(){
        db.execute("DELETE FROM cinema_notes WHERE drive=?1 AND video=?2",params![drive,m.id]).map_err(|_|INTERNAL)?;
    }else{
        db.execute("INSERT OR REPLACE INTO cinema_notes VALUES(?1,?2,?3)",params![drive,m.id,text]).map_err(|_|INTERNAL)?;
    }
    Ok(StatusCode::NO_CONTENT)
}

pub async fn watchlist(State(h):State<Shared>,headers:HeaderMap)->Result<Json<Vec<String>>,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let p=principal(&h,&headers)?;
    let mut stmt=db.prepare("SELECT drive,video FROM watchlist WHERE user=?1 ORDER BY rowid DESC").map_err(|_|INTERNAL)?;
    let rows=stmt.query_map([p.user.as_str()],|r|Ok((r.get::<_,i64>(0)?,r.get::<_,i64>(1)?))).map_err(|_|INTERNAL)?;
    let mut result=Vec::new();
    for row in rows{
        let (drive,id)=row.map_err(|_|INTERNAL)?;
        let source=Source::from_code(drive)?;
        if metadata(&db,&p,&Movie{source,id}).is_ok(){
            result.push(format!("{}{id}",Source::prefix(drive)));
        }
    }
    Ok(Json(result))
}

pub async fn history(State(h):State<Shared>,headers:HeaderMap)->Result<Json<Vec<Position>>,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let p=principal(&h,&headers)?;
    // Read only this account's entries and apply the current visibility rules.
    let mut stmt=db.prepare("SELECT drive,video,seconds,duration FROM cinema_progress
        WHERE user=?1 ORDER BY rowid").map_err(|_|INTERNAL)?;
    let entries=stmt.query_map([&p.user],|r|Ok((r.get::<_,i64>(0)?,r.get(1)?,r.get(2)?,r.get(3)?))).map_err(|_|INTERNAL)?;
    let mut result=Vec::new();
    for entry in entries {
        let (drive,id,seconds,length)=entry.map_err(|_|INTERNAL)?;
        let source=Source::from_code(drive)?;
        if metadata(&db,&p,&Movie{source,id}).is_ok(){
            let prefix=Source::prefix(drive);
            result.push(Position{key:format!("{prefix}{id}"),seconds,length});
        }
    }
    Ok(Json(result))
}

pub async fn remember(State(h):State<Shared>,headers:HeaderMap,Json(c):Json<Update>)->Result<StatusCode,Failure>{
    let mut db=h.db.lock().map_err(|_|INTERNAL)?;
    let p=principal(&h,&headers)?;
    let play=p.playback.as_ref().filter(|v|v.key==c.key).ok_or(FORBIDDEN)?;
    let m=&play.movie;
    metadata(&db,&p,m)?;
    if !c.length.is_finite()||!c.seconds.is_finite()||c.length<=0.0||c.length>31_536_000.0||c.seconds<0.0||c.seconds>c.length{
        return Err((StatusCode::BAD_REQUEST,"Invalid playback position."))
    }
    let drive=m.source.code();
    let tx=db.transaction().map_err(|_|INTERNAL)?;
    tx.execute("DELETE FROM cinema_progress WHERE user=?1 AND drive=?2 AND video=?3",
        params![p.user,drive,m.id]).map_err(|_|INTERNAL)?;
    if c.seconds>1.0&&c.seconds<c.length-1.0{
        tx.execute("INSERT INTO cinema_progress(user,drive,video,seconds,duration) VALUES(?1,?2,?3,?4,?5)",
            params![p.user,drive,m.id,c.seconds,c.length]).map_err(|_|INTERNAL)?;
        tx.execute("DELETE FROM cinema_progress WHERE rowid IN
            (SELECT rowid FROM cinema_progress WHERE user=?1 ORDER BY rowid DESC LIMIT -1 OFFSET 100)",
            [&p.user]).map_err(|_|INTERNAL)?;
    }
    tx.commit().map_err(|_|INTERNAL)?;
    Ok(StatusCode::NO_CONTENT)
}
pub async fn clear(State(h):State<Shared>,headers:HeaderMap)->Result<StatusCode,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let p=principal(&h,&headers)?;
    db.execute("DELETE FROM cinema_progress WHERE user=?1 AND (?2=0 OR drive=2)",params![p.user,p.cinema_only()]).map_err(|_|INTERNAL)?;
    Ok(StatusCode::NO_CONTENT)
}

// A player gets one random, read-only media URL. Never put a login token in a URL.
pub async fn open(State(h):State<Shared>,headers:HeaderMap,Json(movie):Json<Movie>)->Result<Json<String>,Failure>{
    let audio={
        let db=h.db.lock().map_err(|_|INTERNAL)?;
        metadata(&db,&principal(&h,&headers)?,&movie)?.0.starts_with("audio/")
    };
    if matches!(movie.source,Source::Disk){
        let p=principal(&h,&headers)?;
        let id=movie.id;
        tokio::task::spawn_blocking(move||media::read(&p,id,0,1,false)).await.map_err(|_|INTERNAL)??;
    }
    let key=pairing::random(32);
    let mut sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    // Browsing TV posters may open a video key while the music queue is playing.
    let p=sessions.get_mut(token(&headers)).ok_or(FORBIDDEN)?;
    let slot=if audio{&mut p.audio}else{&mut p.playback};
    *slot=Some(Playback{compatible:false,key:key.clone(),movie});
    Ok(Json(key))
}
#[derive(Serialize)]
pub struct Prepared {
    size:i64,key:String,waiting:bool,percent:Option<u8>,
    #[serde(rename="cancelToken",skip_serializing_if="Option::is_none")]
    cancel_token:Option<String>,
}
#[derive(Deserialize)]
pub struct Prepare {
    #[serde(flatten)] movie:Movie,
    #[serde(default)] start:bool,
}
#[derive(Deserialize)]
pub struct Cancel {
    #[serde(flatten)] movie:Movie,
    #[serde(rename="cancelToken")] cancel_token:String,
}
pub async fn cancel_compatible(State(h):State<Shared>,headers:HeaderMap,Json(request):Json<Cancel>)->Result<StatusCode,Failure>{
    let p=principal(&h,&headers)?;
    if !matches!(request.movie.source,Source::Disk){return Err(MISSING)}
    let session=pairing::digest(token(&headers));
    tokio::task::spawn_blocking(move||media::compat::cancel(&p,request.movie.id,session,&request.cancel_token)).await.map_err(|_|INTERNAL)??;
    Ok(StatusCode::NO_CONTENT)
}
pub async fn compatible(State(h):State<Shared>,headers:HeaderMap,Json(request):Json<Prepare>)->Result<Json<Prepared>,Failure>{
    let Prepare{movie,start}=request;
    if !matches!(movie.source,Source::Disk){return Err(MISSING)}
    let p=principal(&h,&headers)?;
    let id=movie.id;
    let session=pairing::digest(token(&headers));
    let state=tokio::task::spawn_blocking(move||media::compat::prepare(p,id,session,start)).await.map_err(|_|INTERNAL)??;
    let size=match state{
        media::compat::Preparation::Ready(bytes)=>bytes,
        media::compat::Preparation::Pending{waiting,percent,cancel_token}=>{
            return Ok(Json(Prepared{size:0,key:String::new(),waiting,percent,cancel_token}))
        }
    };
    let p=principal(&h,&headers)?;
    media::video(&p,id)?;
    let key=pairing::random(32);
    let mut sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    sessions.get_mut(token(&headers)).ok_or(FORBIDDEN)?.playback=Some(Playback{compatible:true,key:key.clone(),movie});
    Ok(Json(Prepared{size,key,waiting:false,percent:Some(100),cancel_token:None}))
}
#[test]
fn compatible_cancellation_contract(){
    use serde_json::{from_value,json,to_value};
    let legacy=json!({"source":"disk","id":42});
    assert!(!from_value::<Prepare>(legacy.clone()).unwrap().start);
    assert!(from_value::<Cancel>(legacy).is_err());
    let first=json!({"source":"disk","id":42,"start":true});
    assert_eq!(from_value::<Movie>(first.clone()).unwrap().id,42);
    assert!(from_value::<Prepare>(first).unwrap().start);
    let mut reply=Prepared{size:0,key:String::new(),waiting:true,percent:None,cancel_token:None};
    assert!(to_value(&reply).unwrap().get("cancelToken").is_none());
    let t=pairing::random(32);
    reply.waiting=false;reply.cancel_token=Some(t.clone());
    let body=json!({"source":"disk","id":42,"cancelToken":to_value(&reply).unwrap()["cancelToken"]});
    assert_eq!(from_value::<Cancel>(body).unwrap().cancel_token,t);
}
pub async fn stop(State(h):State<Shared>,headers:HeaderMap,Path(key):Path<String>)->Result<StatusCode,Failure>{
    principal(&h,&headers)?;
    let mut sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    let p=sessions.get_mut(token(&headers)).ok_or(FORBIDDEN)?;
    if p.audio.as_ref().is_some_and(|v|v.key==key){p.audio=None;}
    if p.playback.as_ref().is_some_and(|v|v.key==key){p.playback=None;}
    Ok(StatusCode::NO_CONTENT)
}
pub async fn cover(State(h):State<Shared>,headers:HeaderMap,Path(m):Path<Movie>)->Result<Response,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    metadata(&db,&principal(&h,&headers)?,&m)?;
    let data:Vec<u8>=db.query_row("SELECT image FROM cinema_covers WHERE drive=?1 AND video=?2",
        params![m.source.code(),m.id],|r|r.get(0)).optional().map_err(|_|INTERNAL)?.ok_or(MISSING)?;
    Ok(([(header::CONTENT_TYPE,"image/jpeg"),(header::X_CONTENT_TYPE_OPTIONS,"nosniff")],data).into_response())
}

pub async fn save(State(h):State<Shared>,headers:HeaderMap,Path(m):Path<Movie>,body:axum::body::Bytes)->Result<StatusCode,Failure>{
    let mut db=h.db.lock().map_err(|_|INTERNAL)?;
    let p=principal(&h,&headers)?;
    let tx=db.transaction().map_err(|_|INTERNAL)?;
    metadata(&tx,&p,&m)?;
    let drive=m.source.code();
    if p.role=="viewer" || (drive!=1 && p.role!="owner"){return Err(FORBIDDEN)}
    let folder=if drive==1{
        let (creator,folder,cap):(String,i64,i64)=tx.query_row(
            "SELECT creator,folders.id,cap FROM folders JOIN documents ON documents.folder=folders.id WHERE documents.id=?1",
            [m.id],|r|Ok((r.get(0)?,r.get(1)?,r.get(2)?))).map_err(|_|INTERNAL)?;
        if creator!=p.user{return Err(FORBIDDEN)}
        Some((folder,cap))
    }else{None};
    tx.execute("DELETE FROM cinema_covers WHERE drive=?1 AND video=?2",params![drive,m.id]).map_err(|_|INTERNAL)?;
    if !body.is_empty(){
        if !body.starts_with(&[255,216,255])||!body.ends_with(&[255,217]){
            return Err((StatusCode::BAD_REQUEST,"Choose a valid cover image."))
        }
        let full=(StatusCode::CONFLICT,"Not enough space for this cover. Check the folder and hub limits.");
        let bytes=body.len() as i64;
        if storage::used(&tx)?+bytes>storage::quota(&tx)?*1048576{return Err(full)}
        if let Some((id,cap))=folder.filter(|(_,cap)|*cap>0){
            let used:i64=tx.query_row("SELECT coalesce(sum(size+coalesce(length(image),0)),0) FROM documents LEFT JOIN cinema_covers ON drive=1 AND video=documents.id WHERE folder=?1",[id],|r|r.get(0)).map_err(|_|INTERNAL)?;
            if used+bytes>cap*1048576{return Err(full)}
        }
        tx.execute("INSERT INTO cinema_covers(drive,video,image) VALUES(?1,?2,?3)",params![drive,m.id,&body[..]]).map_err(|_|INTERNAL)?;
    }
    tx.commit().map_err(|_|INTERNAL)?;
    Ok(StatusCode::NO_CONTENT)
}

// Small, authenticated prefixes for optional client-side frame decoding.
pub async fn preview(State(h):State<Shared>,headers:HeaderMap,Json(m):Json<Movie>)->Result<Response,Failure>{
    let p=principal(&h,&headers)?;
    let (mime,size)={
        let db=h.db.lock().map_err(|_|INTERNAL)?;
        metadata(&db,&p,&m)?
    };
    if matches!(m.source,Source::Disk){
        let data=tokio::task::spawn_blocking(move||media::read(&p,m.id,0,size.min(524288) as usize,false)).await.map_err(|_|INTERNAL)??;
        return Ok(([(header::CONTENT_TYPE,mime),(header::CONTENT_DISPOSITION,"attachment"),(header::X_CONTENT_TYPE_OPTIONS,"nosniff")],data).into_response())
    }
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let data:Vec<u8>=db.query_row(match m.source{
        Source::Disk=>return Err(MISSING),
        Source::Drive=>"SELECT substr(bytes,1,524288) FROM parts WHERE doc=?1 AND part=0",
        Source::Files=>"SELECT substr(data,1,524288) FROM files WHERE id=?1"
    },[m.id],|r|r.get(0)).map_err(|_|MISSING)?;
    Ok(([(header::CONTENT_TYPE,mime), (header::CONTENT_DISPOSITION,"attachment"), (header::X_CONTENT_TYPE_OPTIONS,"nosniff")],data).into_response())
}

struct Reader {hub:Shared,key:String,remote:bool,ip:Option<std::net::IpAddr>}
impl Reader {
    fn current(&self)->Result<(Principal,Movie,bool),Failure>{
        let sessions=self.hub.sessions.lock().map_err(|_|INTERNAL)?;
        sessions.values().find_map(|p|{
            let v=p.playback.iter().chain(&p.audio).find(|v|v.key==self.key)?;
            (p.ip==self.ip&&p.remote==self.remote&&p.live())
                .then(||(p.clone(),v.movie.clone(),v.compatible))
        }).ok_or(MISSING)
    }
    fn read(&self,pos:i64,end:i64)->Result<Vec<u8>,Failure>{
        // Re-check the session and folder grants for every chunk, including an open stream.
        let db=self.hub.db.lock().map_err(|_|INTERNAL)?;
        let (p,m,compatible)=self.current()?;
        if compatible{drop(db);return media::compat::read(&p,m.id,pos,(end-pos).min(drive::CHUNK as i64) as usize)}
        metadata(&db,&p,&m)?;
        let chunk=drive::CHUNK as i64;
        let offset=pos%chunk;
        let n=(end-pos).min(chunk-offset);
        let data:Vec<u8>=match m.source{
            Source::Disk=>{drop(db);return media::read(&p,m.id,pos,n as usize,false)},
            Source::Drive=>db.query_row("SELECT substr(bytes,?1,?2) FROM parts WHERE doc=?3 AND part=?4",
                params![offset+1,n,m.id,pos/chunk],|r|r.get(0)),
            Source::Files=>db.query_row("SELECT substr(data,?1,?2) FROM files WHERE id=?3",
                params![pos+1,n,m.id],|r|r.get(0)),
        }.map_err(|_|INTERNAL)?;
        if data.len()!=n as usize{return Err(INTERNAL)}
        Ok(data)
    }
}

// One HTTP byte range, with an exclusive end internally.
fn bounds(value:&str,size:i64)->Option<(i64,i64)>{
    let (lo,hi)=value.strip_prefix("bytes=")?.split_once('-')?;
    let number=|s:&str|s.bytes().all(|c|c.is_ascii_digit()).then(||s.parse::<i64>().ok()).flatten();
    let (start,end)=if lo.is_empty(){((size-number(hi)?).max(0),size)}
        else{(number(lo)?,if hi.is_empty(){size}else{number(hi)?.saturating_add(1).min(size)})};
    (start<end).then_some((start,end))
}
pub async fn stream(State(hub):State<Shared>,headers:HeaderMap,Path(key):Path<String>)->Result<Response,Failure>{
    let reader=Reader{hub,key,remote:headers.contains_key("x-hostia-lan"),ip:internet::source_ip(&headers)};
    let (mime,size)={
        let db=reader.hub.db.lock().map_err(|_|INTERNAL)?;
        let (p,m,compatible)=reader.current()?;
        if compatible{("video/mp4",media::compat::size(&p,m.id)?)}else{metadata(&db,&p,&m)?}
    };
    let dest=if mime.starts_with("audio/"){"audio"}else{"video"};
    if headers.get("sec-fetch-dest").is_some_and(|v|v!=dest){return Err(FORBIDDEN)}
    let mut response=Response::builder().header(header::ACCEPT_RANGES,"bytes")
        .header(header::CONTENT_TYPE,mime).header("x-content-type-options","nosniff")
        .header("content-security-policy","default-src 'none'; frame-ancestors 'none'; sandbox");
    let (start,end)=if let Some(v)=headers.get(header::RANGE){
        let Some((a,b))=v.to_str().ok().and_then(|s|bounds(s,size)) else {
            return Ok((StatusCode::RANGE_NOT_SATISFIABLE,[(header::CONTENT_RANGE,format!("bytes */{size}"))]).into_response())
        };
        response=response.status(StatusCode::PARTIAL_CONTENT).header(header::CONTENT_RANGE,format!("bytes {a}-{}/{size}",b-1));
        (a,b)
    }else{(0,size)};
    // The response owns the counter guard. Disconnects and errors drop it too.
    let transfer=resources::begin(dest=="audio");
    let stream=try_unfold((reader,start,transfer),move |(reader,pos,transfer)|async move{
        if pos>=end{return Ok::<_,std::io::Error>(None)}
        let (reader,result)=tokio::task::spawn_blocking(move||{
            let r=reader.read(pos,end);
            (reader,r)
        }).await.map_err(|_|std::io::Error::other("Read interrupted"))?;
        let data=result.map_err(|_|std::io::Error::other("Playback interrupted"))?;
        let next=pos+data.len() as i64;
        transfer.record(data.len());
        Ok(Some((data,(reader,next,transfer))))
    });
    response.header(header::CONTENT_LENGTH,end-start).body(Body::from_stream(stream)).map_err(|_|INTERNAL)
}

// Local terminal only. Never let remote requests launch a decoder or choose server paths.
#[cfg(not(target_os="android"))]
pub fn convert()->Result<(),Box<dyn std::error::Error>>{
    use std::{path::PathBuf, process::Command};
    let paths:Vec<_>=std::env::args_os().skip(2).map(PathBuf::from).collect();
    let [input,output]=paths.as_slice() else{return Err("Use --convert INPUT OUTPUT.webm".into())};
    let input=input.canonicalize()?;
    if !input.is_file()||output.extension().is_none_or(|v|!v.eq_ignore_ascii_case("webm")){
        return Err("Choose a local video and a new .webm output file.".into())
    }
    let output=std::env::current_dir()?.join(output);
    if output.try_exists()?{return Err("Output already exists. Choose a new name.".into())}
    let result=Command::new("ffmpeg").args(["-nostdin","-hide_banner","-n","-protocol_whitelist","file",
        "-format_whitelist","mov,matroska,webm,avi,mpeg,mpegts,ogg,flv,asf,mov,mp4,m4a,3gp,3g2,mj2","-i"])
        .arg(input).args(["-map","0:v:0","-map","0:a:0?","-map_metadata","-1","-c:v","libvpx-vp9",
            "-threads","2","-row-mt","1","-cpu-used","4","-crf","32","-b:v","0","-pix_fmt","yuv420p",
            "-c:a","libopus","-b:a","128k","-f","webm"]).arg(output).status()
        .map_err(|_|"Could not start FFmpeg. Install it locally and check PATH.")?;
    if !result.success(){return Err("Conversion failed. Check codecs and disk space before retrying with a new name.".into())}
    println!("WebM copy ready. Check playback before uploading it to Drive.");
    Ok(())
}

#[test]
fn ranges(){
    for (q,expected) in [("0-0",(0,1)),("4-",(4,10)),("-3",(7,10)),("-22",(0,10)),("1-12",(1,10))]{
        assert_eq!(bounds(&format!("bytes={q}"),10),Some(expected))
    }
    for q in ["","bytes=1-0","bytes=10-","bytes=-0","bytes=0-2,4-8","bytes=+2-","bytes=--2"]{
        assert_eq!(bounds(q,10),None)
    }
}
