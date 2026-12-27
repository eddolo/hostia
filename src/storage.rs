use super::*;
use axum::{body::Bytes,extract::{Query,Path},response::{IntoResponse,Response}};

pub const MAX_FILE:usize=8*1024*1024;
pub const SCHEMA:&str="
CREATE TABLE IF NOT EXISTS people(user TEXT PRIMARY KEY,hash TEXT NOT NULL,role TEXT NOT NULL,enabled INTEGER NOT NULL DEFAULT 1);
CREATE TABLE IF NOT EXISTS home_viewers(id TEXT PRIMARY KEY,user TEXT NOT NULL,label TEXT NOT NULL,cookie BLOB NOT NULL,
    session BLOB UNIQUE NOT NULL,until INTEGER NOT NULL,address TEXT NOT NULL,cert BLOB NOT NULL,private BLOB NOT NULL);
CREATE TRIGGER IF NOT EXISTS forget_home_viewer AFTER UPDATE OF enabled,role,hash ON people BEGIN
    DELETE FROM home_viewers WHERE user=OLD.user;
END;
CREATE TRIGGER IF NOT EXISTS drop_home_viewer AFTER DELETE ON people BEGIN
    DELETE FROM home_viewers WHERE user=OLD.user;
END;
CREATE TABLE IF NOT EXISTS files(id INTEGER PRIMARY KEY AUTOINCREMENT,name TEXT NOT NULL,author TEXT NOT NULL,data BLOB NOT NULL);
CREATE TABLE IF NOT EXISTS timeouts(id INTEGER PRIMARY KEY CHECK(id=1),data TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS settings(id INTEGER PRIMARY KEY,quota INTEGER NOT NULL);
INSERT OR IGNORE INTO settings VALUES(1,128);
CREATE TABLE IF NOT EXISTS folders(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL COLLATE NOCASE, creator TEXT NOT NULL, cap INTEGER NOT NULL DEFAULT 0, UNIQUE(creator,name));
CREATE TABLE IF NOT EXISTS folder_links(child INTEGER PRIMARY KEY,parent INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS photo_hashes(doc INTEGER PRIMARY KEY,digest TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS grants(folder INTEGER NOT NULL,user TEXT NOT NULL,contribute INTEGER NOT NULL, PRIMARY KEY(folder,user));
CREATE TABLE IF NOT EXISTS documents(id INTEGER PRIMARY KEY AUTOINCREMENT,folder INTEGER NOT NULL,name TEXT NOT NULL,author TEXT NOT NULL,size INTEGER NOT NULL,received INTEGER NOT NULL DEFAULT 0,trash INTEGER NOT NULL DEFAULT 0);
CREATE TABLE IF NOT EXISTS cinema_settings(user TEXT PRIMARY KEY,autoplay INTEGER NOT NULL DEFAULT 0);
CREATE TABLE IF NOT EXISTS cinema_notes(drive INTEGER NOT NULL,video INTEGER NOT NULL,description TEXT NOT NULL,PRIMARY KEY(drive,video));
CREATE TRIGGER IF NOT EXISTS drop_drive_note AFTER DELETE ON documents BEGIN DELETE FROM cinema_notes WHERE drive=1 AND video=old.id; END;
CREATE TRIGGER IF NOT EXISTS drop_file_note AFTER DELETE ON files BEGIN DELETE FROM cinema_notes WHERE drive=0 AND video=old.id; END;
CREATE TABLE IF NOT EXISTS transfers(id INTEGER PRIMARY KEY AUTOINCREMENT,doc INTEGER NOT NULL,sender TEXT NOT NULL,recipient TEXT NOT NULL,started INTEGER NOT NULL,until INTEGER NOT NULL,UNIQUE(doc,recipient));
CREATE INDEX IF NOT EXISTS transfers_recipient ON transfers(recipient);
CREATE INDEX IF NOT EXISTS transfers_sender ON transfers(sender);
CREATE TRIGGER IF NOT EXISTS cancel_on_bin AFTER UPDATE OF trash ON documents WHEN NEW.trash=1 BEGIN DELETE FROM transfers WHERE doc=NEW.id; END;
CREATE TRIGGER IF NOT EXISTS cancel_on_delete AFTER DELETE ON documents BEGIN DELETE FROM transfers WHERE doc=OLD.id; END;
CREATE TRIGGER IF NOT EXISTS cancel_account_transfers AFTER UPDATE OF enabled,role,hash ON people BEGIN DELETE FROM transfers WHERE sender=OLD.user OR recipient=OLD.user; END;
CREATE TRIGGER IF NOT EXISTS cancel_removed_transfers AFTER DELETE ON people BEGIN DELETE FROM transfers WHERE sender=OLD.user OR recipient=OLD.user; END;
CREATE TABLE IF NOT EXISTS playlists(id INTEGER PRIMARY KEY AUTOINCREMENT,user TEXT NOT NULL,name TEXT NOT NULL,revision INTEGER NOT NULL DEFAULT 1,tracks TEXT NOT NULL);
CREATE INDEX IF NOT EXISTS playlists_user ON playlists(user);
CREATE TRIGGER IF NOT EXISTS forget_playlists AFTER DELETE ON people BEGIN DELETE FROM playlists WHERE user=old.user; END;
CREATE TABLE IF NOT EXISTS watchlist(user TEXT NOT NULL,drive INTEGER NOT NULL,video INTEGER NOT NULL,PRIMARY KEY(user,drive,video));
CREATE TRIGGER IF NOT EXISTS unsave_doc AFTER DELETE ON documents BEGIN DELETE FROM watchlist WHERE drive=1 AND video=old.id; END;
CREATE TRIGGER IF NOT EXISTS unsave_file AFTER DELETE ON files BEGIN DELETE FROM watchlist WHERE drive=0 AND video=old.id; END;
CREATE TRIGGER IF NOT EXISTS unsave_revoked AFTER DELETE ON grants BEGIN DELETE FROM watchlist WHERE user=old.user AND drive=1 AND video IN (SELECT id FROM documents WHERE folder=old.folder); END;
CREATE TABLE IF NOT EXISTS cinema_progress(user TEXT NOT NULL,drive INTEGER NOT NULL,video INTEGER NOT NULL,seconds REAL NOT NULL,duration REAL NOT NULL,UNIQUE(user,drive,video));
CREATE TRIGGER IF NOT EXISTS drop_drive_progress AFTER DELETE ON documents BEGIN DELETE FROM cinema_progress WHERE drive=1 AND video=old.id; END;
CREATE TRIGGER IF NOT EXISTS drop_file_progress AFTER DELETE ON files BEGIN DELETE FROM cinema_progress WHERE drive=0 AND video=old.id; END;
CREATE TRIGGER IF NOT EXISTS drop_revoked_progress AFTER DELETE ON grants BEGIN DELETE FROM cinema_progress WHERE user=old.user AND drive=1 AND video IN (SELECT id FROM documents WHERE folder=old.folder); END;
CREATE TABLE IF NOT EXISTS cinema_covers(drive INTEGER NOT NULL,video INTEGER NOT NULL,image BLOB NOT NULL,PRIMARY KEY(drive,video));
CREATE TRIGGER IF NOT EXISTS remove_drive_cover AFTER DELETE ON documents BEGIN DELETE FROM cinema_covers WHERE drive=1 AND video=old.id; END;
CREATE TRIGGER IF NOT EXISTS remove_file_cover AFTER DELETE ON files BEGIN DELETE FROM cinema_covers WHERE drive=0 AND video=old.id; END;
CREATE INDEX IF NOT EXISTS by_folder ON documents(folder);
CREATE TABLE IF NOT EXISTS parts(doc INTEGER NOT NULL,part INTEGER NOT NULL,bytes BLOB NOT NULL,PRIMARY KEY(doc,part));";

#[derive(Serialize)]
pub struct Account {user:String,role:String,enabled:bool}
#[derive(Serialize)]
pub struct Item {description:Option<String>,cover:bool,id:i64,name:String,author:String,size:i64}
#[derive(Serialize)]
pub struct Library {
    incoming:i64,locked:bool,users:Vec<Account>,files:Vec<Item>,quota:i64,used:i64,
    adapters:Vec<String>,network:Option<network::Info>
}
#[derive(Deserialize)]
pub struct Change {user:String,role:String,enabled:bool,password:Option<String>}
#[derive(Deserialize)]
pub struct Quota {quota:i64}
#[derive(Deserialize)]
pub struct Filename {name:String}
const BAD:Failure=(StatusCode::BAD_REQUEST,"Check the username, role and password length.");
pub fn used(db:&Connection)->Result<i64,Failure>{
    db.query_row("SELECT (SELECT COALESCE(SUM(length(image)),0) FROM cinema_covers)+(SELECT COALESCE(SUM(length(data)),0) FROM files)+(SELECT COALESCE(SUM(size),0) FROM documents)+(SELECT COALESCE(SUM(COALESCE(length(draft),0)+COALESCE(length(live),0)),0) FROM sites)",[],|r|r.get(0)).map_err(|_|INTERNAL)
}
pub fn quota(db:&Connection)->Result<i64,Failure>{
    db.query_row("SELECT quota FROM settings WHERE id=1",[],|r|r.get(0)).map_err(|_|INTERNAL)
}
pub async fn library(State(h):State<Shared>,headers:HeaderMap)->Result<Json<Library>,Failure>{
    let me=principal(&h,&headers)?;
    let owner=me.role=="owner";
    let mut users=vec![];
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    if owner {
        let mut q=db.prepare("SELECT user,role,enabled FROM people ORDER BY user").map_err(|_|INTERNAL)?;
        users=q.query_map([],|r|Ok(Account{user:r.get(0)?,role:r.get(1)?,enabled:r.get(2)?}))
            .map_err(|_|INTERNAL)?.collect::<Result<_,_>>().map_err(|_|INTERNAL)?;
    }
    let mut q=db.prepare("SELECT id,name,author,length(data),EXISTS(SELECT 1 FROM cinema_covers WHERE drive=0 AND video=files.id),(SELECT description FROM cinema_notes WHERE drive=0 AND video=files.id) FROM files ORDER BY id DESC").map_err(|_|INTERNAL)?;
    let files=q.query_map([],|r|Ok(Item{description:r.get(5)?,cover:r.get(4)?,id:r.get(0)?,name:r.get(1)?,author:r.get(2)?,size:r.get(3)?}))
        .map_err(|_|INTERNAL)?.collect::<Result<_,_>>().map_err(|_|INTERNAL)?;
    let adapters=if owner{network::adapters().into_iter().map(|a|a.ip.to_string()).collect()}else{vec![]};
    let network=if owner{h.network.lock().map_err(|_|INTERNAL)?.as_ref().map(|n|{let mut info=n.info.clone();info.forwarding=n.lease.as_ref().map(pcp::Forwarding::status);info.remaining=info.guest.filter(|_|!info.persistent).map(|_|n.scope.remaining().as_secs());info})}else{None};
    let incoming=db.query_row("SELECT count(*) FROM transfers WHERE recipient=?1 AND started<=?2 AND until>?2",
        params![me.user,pairing::now() as i64],|r|r.get(0)).map_err(|_|INTERNAL)?;
    Ok(Json(Library{incoming,locked:owner&&h.security.locked(),users,files,quota:quota(&db)?,used:used(&db)?,adapters,network}))
}
pub async fn account(State(h):State<Shared>,headers:HeaderMap,Json(c):Json<Change>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    let permit=h.busy.clone().try_acquire_owned().map_err(|_|LIMIT)?;
    tokio::task::spawn_blocking(move||{
        let _permit=permit;
        let user=c.user.trim();
        if user.is_empty()||user.chars().count()>32||user.chars().any(char::is_control)||!matches!(c.role.as_str(),"member"|"viewer"){return Err(BAD)}
        let hash=if let Some(p)=c.password{
            if !(12..=128).contains(&p.chars().count()){return Err(BAD)}
            Some(Argon2::default().hash_password(p.as_bytes(),&SaltString::generate(&mut OsRng)).map_err(|_|INTERNAL)?.to_string())
        }else{None};
        let db=h.db.lock().map_err(|_|INTERNAL)?;
        let admin:String=db.query_row("SELECT user FROM owner",[],|r|r.get(0)).map_err(|_|INTERNAL)?;
        if admin.eq_ignore_ascii_case(user){return Err(FORBIDDEN)}
        if let Some(hash)=hash{
            let n=db.execute("INSERT OR IGNORE INTO people(user,hash,role) VALUES(?1,?2,?3)",params![user,hash,c.role]).map_err(|_|INTERNAL)?;
            if n==0{return Err((StatusCode::CONFLICT,"Username already exists."))}
        }else{
            if db.execute("UPDATE people SET enabled=?1,role=?2 WHERE user=?3",params![c.enabled,c.role,user]).map_err(|_|INTERNAL)?==0{return Err(BAD)}
            if let Some(net)=h.network.lock().map_err(|_|INTERNAL)?.as_mut(){net.registry.forget(user)}
            h.sessions.lock().map_err(|_|INTERNAL)?.retain(|_,p|p.user!=user);
        }
        Ok(StatusCode::NO_CONTENT)
    }).await.map_err(|_|INTERNAL)?
}
pub async fn set_quota(State(h):State<Shared>,headers:HeaderMap,Json(c):Json<Quota>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    if !(1..=1048576).contains(&c.quota)||c.quota*1048576<used(&db)?{
        return Err((StatusCode::BAD_REQUEST,"Use 1–1048576 MiB, at least as much as current usage."))
    }
    db.execute("UPDATE settings SET quota=?1 WHERE id=1",[c.quota]).map_err(|_|INTERNAL)?;
    Ok(StatusCode::NO_CONTENT)
}
pub async fn upload(State(h):State<Shared>,headers:HeaderMap,Query(file):Query<Filename>,body:Bytes)->Result<StatusCode,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let me=principal(&h,&headers)?;
    if me.role=="viewer"{return Err(FORBIDDEN)}
    let name=file.name.trim();
    if name.is_empty()||name.len()>200||name.chars().any(|c|c.is_control()||"/\\:".contains(c))||body.is_empty()||body.len()>MAX_FILE{
        return Err((StatusCode::BAD_REQUEST,"Select a nonempty file up to 8 MiB with a short filename."))
    }
    let count:i64=db.query_row("SELECT count(*) FROM files",[],|r|r.get(0)).map_err(|_|INTERNAL)?;
    if count>=500||used(&db)?+body.len() as i64>quota(&db)?*1048576{return Err((StatusCode::CONFLICT,"Shared storage is full. Check the quota and 500-file limit."))}
    db.execute("INSERT INTO files(name,author,data) VALUES(?1,?2,?3)",params![name,me.user,body.as_ref()]).map_err(|_|INTERNAL)?;
    Ok(StatusCode::CREATED)
}
pub async fn download(State(h):State<Shared>,headers:HeaderMap,Path(id):Path<i64>)->Result<Response,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    principal(&h,&headers)?;
    let data:Vec<u8>=db.query_row("SELECT data FROM files WHERE id=?1",[id],|r|r.get(0)).optional().map_err(|_|INTERNAL)?.ok_or((StatusCode::NOT_FOUND,"File missing."))?;
    Ok(([(header::CONTENT_TYPE,"application/octet-stream"),(header::CONTENT_DISPOSITION,"attachment")],data).into_response())
}
pub async fn remove(State(h):State<Shared>,headers:HeaderMap,Path(id):Path<i64>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    h.db.lock().map_err(|_|INTERNAL)?.execute("DELETE FROM files WHERE id=?1",[id]).map_err(|_|INTERNAL)?;
    Ok(StatusCode::NO_CONTENT)
}
