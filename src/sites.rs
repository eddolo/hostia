//! Self-contained pages for signed-in hub users. Never serve uploaded bytes as hub HTML.
use super::*;
use axum::{body::Bytes,extract::{Path,Query},response::IntoResponse};

pub const LIMIT_BYTES:usize=2*1024*1024;
const SCHEMA:&str="
CREATE TABLE IF NOT EXISTS sites(
 id INTEGER PRIMARY KEY AUTOINCREMENT,
 title TEXT NOT NULL UNIQUE COLLATE NOCASE,
 revision INTEGER NOT NULL DEFAULT 1,
 draft BLOB, live BLOB, published INTEGER NOT NULL DEFAULT 0
);";

pub const SCRIPTS:header::HeaderName=header::HeaderName::from_static("x-hostia-scripts");

pub fn init(db:&Connection)->rusqlite::Result<()> {
    db.execute_batch(SCHEMA)?;
    for column in ["draft_scripts","live_scripts"] {
        let exists:bool=db.query_row("SELECT EXISTS(SELECT 1 FROM pragma_table_info('sites') WHERE name=?1)",[column],|r|r.get(0))?;
        if !exists {
            db.execute(&format!("ALTER TABLE sites ADD COLUMN {column} INTEGER NOT NULL DEFAULT 0"),[])?;
        }
    }
    Ok(())
}

const STALE:Failure=(StatusCode::CONFLICT,"This site changed. Refresh Sites and review the current version.");
const MISSING:Failure=(StatusCode::NOT_FOUND,"Site unavailable. Refresh Sites.");

#[derive(Serialize)]
pub struct Site {
    id:i64,title:String,revision:i64,published:bool,draft:Option<i64>,live:Option<i64>,draft_scripts:bool,live_scripts:bool
}

pub async fn list(State(h):State<Shared>,headers:HeaderMap)->Result<Json<Vec<Site>>,Failure>{
    let me=principal(&h,&headers)?;
    let admin=me.role=="owner" && !me.remote;
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let mut q=db.prepare("SELECT id,title,revision,published,length(draft),length(live),draft_scripts,live_scripts
        FROM sites WHERE published=1 OR ?1 ORDER BY title COLLATE NOCASE").map_err(|_|INTERNAL)?;
    let rows=q.query_map([admin],|r| Ok(Site{
        id:r.get(0)?, title:r.get(1)?, revision:if admin{r.get(2)?}else{0},
        published:r.get(3)?,draft:if admin{r.get(4)?}else{None},live:r.get(5)?,draft_scripts:admin && r.get(6)?,live_scripts:r.get(7)?
    })).map_err(|_|INTERNAL)?;
    Ok(Json(rows.collect::<Result<_,_>>().map_err(|_|INTERNAL)?))
}

#[derive(Deserialize)]
pub struct Upload {title:Option<String>,id:Option<i64>,revision:Option<i64>,#[serde(default)] scripts:bool}

pub async fn upload(State(h):State<Shared>,headers:HeaderMap,Query(input):Query<Upload>,data:Bytes)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    if data.len()>LIMIT_BYTES || std::str::from_utf8(&data).map_or(true,|s|s.trim().is_empty()||s.contains('\0')){
        return Err((StatusCode::BAD_REQUEST,"Choose a nonempty UTF-8 HTML document up to 2 MiB."))
    }
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let old=if let (Some(id),Some(rev))=(input.id,input.revision){
        db.query_row("SELECT coalesce(length(draft),0) FROM sites WHERE id=?1 AND revision=?2",
            params![id,rev],|r|r.get::<_,i64>(0)).optional().map_err(|_|INTERNAL)?.ok_or(STALE)?
    }else{0};
    if storage::used(&db)?-old+data.len() as i64>storage::quota(&db)?*1048576{
        return Err((StatusCode::CONFLICT,"Shared storage is full. Check the quota in Files."))
    }
    match (input.id,input.revision,input.title){
        (Some(id),Some(rev),None)=>{
            if db.execute("UPDATE sites SET draft=?1,draft_scripts=?4,revision=revision+1 WHERE id=?2 AND revision=?3",
                params![data.as_ref(),id,rev,input.scripts]).map_err(|_|INTERNAL)?!=1{return Err(STALE)}
        }
        (None,None,Some(name))=>{
            let title=name.trim();
            if title.is_empty()||title.chars().count()>60||title.chars().any(char::is_control){
                return Err((StatusCode::BAD_REQUEST,"Use a title of 1–60 characters."))
            }
            let count:i64=db.query_row("SELECT count(*) FROM sites",[],|r|r.get(0)).map_err(|_|INTERNAL)?;
            if count>=32{return Err((StatusCode::CONFLICT,"The hub already has 32 sites."))}
            if db.execute("INSERT OR IGNORE INTO sites(title,draft,draft_scripts) VALUES(?1,?2,?3)",params![title,data.as_ref(),input.scripts]).map_err(|_|INTERNAL)?==0{
                return Err((StatusCode::CONFLICT,"That site name is already in use."))
            }
        }
        _=>return Err(STALE)
    }
    Ok(StatusCode::CREATED)
}

#[derive(Deserialize)]
pub struct Edit {id:i64,revision:i64,action:String}

pub async fn edit(State(h):State<Shared>,headers:HeaderMap,Json(input):Json<Edit>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    let sql=match input.action.as_str(){
        "publish"=>"UPDATE sites SET live=draft,live_scripts=draft_scripts,draft=NULL,draft_scripts=0,published=1,revision=revision+1 WHERE id=?1 AND revision=?2 AND draft IS NOT NULL",
        "disable"=>"UPDATE sites SET live_scripts=0,revision=revision+1 WHERE id=?1 AND revision=?2 AND live_scripts=1",
        "hide"=>"UPDATE sites SET published=0,revision=revision+1 WHERE id=?1 AND revision=?2 AND published=1",
        "restore"=>"UPDATE sites SET published=1,revision=revision+1 WHERE id=?1 AND revision=?2 AND published=0 AND live IS NOT NULL",
        "delete"=>"DELETE FROM sites WHERE id=?1 AND revision=?2",
        _=>return Err(STALE)
    };
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    if db.execute(sql,params![input.id,input.revision]).map_err(|_|INTERNAL)?!=1{return Err(STALE)}
    Ok(StatusCode::NO_CONTENT)
}

pub async fn read(State(h):State<Shared>,headers:HeaderMap,Path((id,version)):Path<(i64,String)>)->Result<impl IntoResponse,Failure>{
    let me=principal(&h,&headers)?;
    let admin=me.role=="owner"&&!me.remote;
    let sql=match version.as_str(){
        "draft" if admin=>"SELECT draft,draft_scripts FROM sites WHERE id=?1 AND draft IS NOT NULL",
        "live" if admin=>"SELECT live,live_scripts FROM sites WHERE id=?1 AND live IS NOT NULL",
        "live"=>"SELECT live,live_scripts FROM sites WHERE id=?1 AND published=1",
        _=>return Err(MISSING)
    };
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let (data,scripts):(Vec<u8>,bool)=db.query_row(sql,[id],|r|Ok((r.get(0)?,r.get(1)?))).optional().map_err(|_|INTERNAL)?.ok_or(MISSING)?;
    Ok(([(SCRIPTS,if scripts{"allowed"}else{"off"}),(header::CONTENT_TYPE,"text/plain; charset=utf-8"),(header::X_CONTENT_TYPE_OPTIONS,"nosniff")],data))
}

// Only this static shell gets inline script permission. The parent transfers a
// document via a private MessagePort, never its authorization headers.
const SHELL:&str=r#"<!doctype html><meta charset="utf-8"><script nonce="NONCE">
if(parent!==window){
 const channel=new MessageChannel();
 channel.port1.onmessage=e=>{
   channel.port1.close();
   if(typeof e.data==="string"){document.open();document.write(e.data);document.close()}
 };
 parent.postMessage("hostia-frame-ready","*",[channel.port2]);
}
</script>"#;
const POLICY:&str="sandbox allow-scripts; default-src 'none'; connect-src 'none'; worker-src 'none'; style-src 'unsafe-inline'; img-src data:; media-src data:; font-src data:; base-uri 'none'; form-action 'none'; frame-ancestors 'self' http://tauri.localhost; object-src 'none'";

#[derive(Deserialize)]
pub struct Frame { mode:Option<String> }

pub async fn shell(Query(frame):Query<Frame>)->impl IntoResponse {
    let nonce=pairing::random(24);
    let source=if frame.mode.as_deref()==Some("interactive") {
        "'unsafe-inline'".to_owned()
    }else{
        format!("'nonce-{nonce}'")
    };
    let policy=format!("{POLICY}; script-src {source}");
    ([("content-security-policy",policy.as_str()),
      ("permissions-policy","camera=(), microphone=(), geolocation=(), display-capture=(), usb=(), clipboard-read=(), clipboard-write=(), fullscreen=()")],
     Html(SHELL.replace("NONCE",&nonce))).into_response()
}

#[test]
fn legacy_sites_open_without_scripts() {
    let db=Connection::open_in_memory().unwrap();
    db.execute_batch(SCHEMA).unwrap();
    db.execute("INSERT INTO sites(title,live,draft) VALUES('legacy',X'41',X'42')",[]).unwrap();
    init(&db).unwrap();
    init(&db).unwrap();
    assert_eq!(db.query_row("SELECT live_scripts+draft_scripts,length(live)+length(draft) FROM sites",[],|r|Ok((r.get::<_,i64>(0)?,r.get::<_,i64>(1)?))).unwrap(),(0,2));
}
