use super::*;
use axum::{body::Bytes,extract::Path,response::IntoResponse};

pub const CHUNK:usize=1024*1024;
const BAD:Failure=(StatusCode::BAD_REQUEST,"Check the folder, account, filename or size.");
const STALE:Failure=(StatusCode::CONFLICT,"Drive changed. Refresh and try again.");
const FULL:Failure=(StatusCode::CONFLICT,"Not enough quota. Check the folder limit, unfinished uploads and recycle bin.");
const MISSING:Failure=(StatusCode::NOT_FOUND,"Item unavailable. Refresh Drive.");
const LIMITS:Failure=(StatusCode::CONFLICT,"Drive supports 256 folders and 4096 files per hub.");
fn sql<T>(r:rusqlite::Result<T>)->Result<T,Failure>{r.map_err(|_|INTERNAL)}

#[derive(Serialize)]
struct Grant{user:String,contribute:bool}
#[derive(Serialize)]
struct File{description:Option<String>,cover:bool,id:i64,digest:Option<String>,name:String,author:String,size:i64,received:i64,trash:bool}
#[derive(Serialize)]
struct Folder{id:i64,parent:Option<i64>,name:String,creator:String,cap:i64,manage:bool,upload:bool,grants:Vec<Grant>,files:Vec<File>}
#[derive(Serialize)]
pub struct Drive{transfers:Vec<transfers::Transfer>,folders:Vec<Folder>,used:i64,quota:i64}

struct Access{manage:bool,upload:bool}
fn access(db:&Connection,p:&Principal,id:i64)->Result<Access,Failure>{
    let (creator,write):(String,Option<bool>)=sql(db.query_row(
        "SELECT creator,(SELECT contribute FROM grants WHERE folder=?1 AND user=?2) FROM folders WHERE id=?1",
        params![id,p.user],|r|Ok((r.get(0)?,r.get(1)?))).optional())?.ok_or(MISSING)?;
    let creator=creator==p.user;
    if !creator && write.is_none(){return Err(MISSING)}
    Ok(Access{manage:creator && p.role!="viewer",upload:p.role!="viewer"&&(creator||write==Some(true))})
}

pub async fn list(State(h):State<Shared>,headers:HeaderMap)->Result<Json<Drive>,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let p=principal(&h,&headers)?;
    let mut folders=Vec::new();
    let mut q=sql(db.prepare("SELECT id,name,creator,cap,(SELECT parent FROM folder_links WHERE child=folders.id) FROM folders WHERE creator=?1 OR id IN (SELECT folder FROM grants WHERE user=?1) ORDER BY name,id"))?;
    let mut rows=sql(q.query([&p.user]))?;
    while let Some(row)=sql(rows.next())?{
        let id=sql(row.get(0))?;
        let a=access(&db,&p,id)?;
        let mut grants=vec![];
        if a.manage{
            let mut stmt=sql(db.prepare("SELECT user,contribute FROM grants WHERE folder=?1 ORDER BY user"))?;
            grants=sql(sql(stmt.query_map([id],|r|Ok(Grant{user:r.get(0)?,contribute:r.get(1)?})))?.collect())?;
        }
        let mut stmt=sql(db.prepare("SELECT id,name,author,size,received,trash,(SELECT digest FROM photo_hashes WHERE doc=documents.id),EXISTS(SELECT 1 FROM cinema_covers WHERE drive=1 AND video=documents.id),(SELECT description FROM cinema_notes WHERE drive=1 AND video=documents.id) FROM documents WHERE folder=?1 AND (?2 OR (trash=0 AND (received=size OR author=?3))) ORDER BY id DESC"))?;
        let files=sql(sql(stmt.query_map(params![id,a.manage,p.user],|r|Ok(File{description:r.get(8)?,cover:r.get(7)?,id:r.get(0)?,name:r.get(1)?,author:r.get(2)?,size:r.get(3)?,received:r.get(4)?,trash:r.get(5)?,digest:r.get(6)?})))?.collect())?;
        folders.push(Folder{id,parent:sql(row.get(4))?,name:sql(row.get(1))?,creator:sql(row.get(2))?,cap:sql(row.get(3))?,manage:a.manage,upload:a.upload,grants,files});
    }
    let visible:std::collections::HashSet<_>=folders.iter().map(|f|f.id).collect();
    for folder in &mut folders {folder.parent=folder.parent.filter(|id|visible.contains(id));}
    Ok(Json(Drive{transfers:transfers::list(&db,&p)?,folders,used:storage::used(&db)?,quota:storage::quota(&db)?}))
}

#[derive(Deserialize)]
pub struct Change{seconds:Option<i64>,action:String,folder:Option<i64>,id:Option<i64>,name:Option<String>,size:Option<i64>,user:Option<String>}
#[derive(Serialize)]
pub struct Changed{id:i64}
pub(crate) fn valid(name:&str)->bool{
    !name.is_empty() && name.len()<=200 && name!="." && name!=".." &&
    !name.chars().any(|c|c.is_control()||"/\\:".contains(c))
}
pub async fn change(State(h):State<Shared>,headers:HeaderMap,Json(c):Json<Change>)->Result<Json<Changed>,Failure>{
    let mut db=h.db.lock().map_err(|_|INTERNAL)?;
    let p=principal(&h,&headers)?;
    if c.action=="cancel-transfer"{
        let id=c.id.unwrap_or(0);
        transfers::cancel(&db,&p,id)?;
        return Ok(Json(Changed{id}))
    }
    if p.role=="viewer"{return Err(FORBIDDEN)}
    let tx=sql(db.transaction())?;
    let name=c.name.as_deref().unwrap_or("").trim();
    let target=c.user.as_deref().unwrap_or("").trim();
    let f=c.folder.unwrap_or(0);
    let id=c.id.unwrap_or(0);
    let size=c.size.unwrap_or(-1);
    let action=c.action.as_str();
    let mut result=f;
    if action=="create"{
        if !valid(name){return Err(BAD)}
        if sql(tx.query_row("SELECT count(*) FROM folders",[],|r|r.get::<_,i64>(0)))?>=256{return Err(LIMITS)}
        if sql(tx.execute("INSERT OR IGNORE INTO folders(name,creator) VALUES(?1,?2)",params![name,p.user]))?==0{
            return Err((StatusCode::CONFLICT,"Choose a different folder name."))
        }
        result=tx.last_insert_rowid();
        if f!=0 {
            if !access(&tx,&p,f)?.manage{return Err(FORBIDDEN)}
            sql(tx.execute("INSERT INTO folder_links VALUES(?1,?2)",params![result,f]))?;
        }
    }else{
        let a=access(&tx,&p,f)?;
        if !a.manage && !matches!(action,"upload"|"discard"){return Err(FORBIDDEN)}
        let reserved:i64=sql(tx.query_row("SELECT coalesce(sum(size+coalesce(length(image),0)),0) FROM documents LEFT JOIN cinema_covers ON drive=1 AND video=documents.id WHERE folder=?1",[f],|r|r.get(0)))?;
        match action{
            "send"=>{result=transfers::send(&tx,&p,f,id,target,c.seconds.unwrap_or(0))?;}
            "read"|"contribute"=>{
                if target.is_empty()||target==p.user||!sql(tx.query_row("SELECT EXISTS(SELECT 1 FROM people WHERE user=?1 AND enabled=1 UNION ALL SELECT 1 FROM owner WHERE user=?1)",[target],|r|r.get::<_,bool>(0)))?{
                    return Err((StatusCode::BAD_REQUEST,"Enter another enabled account’s exact username."))
                }
                if sql(tx.query_row("SELECT EXISTS(SELECT 1 FROM documents WHERE folder=?1 AND received<size)",[f],|r|r.get::<_,bool>(0)))?{
                    return Err((StatusCode::CONFLICT,"Finish or discard pending uploads before changing access."))
                }
                sql(tx.execute("INSERT OR REPLACE INTO grants VALUES(?1,?2,?3)",params![f,target,action=="contribute"]))?;
            }
            "revoke"=>{sql(tx.execute("DELETE FROM grants WHERE folder=?1 AND user=?2",params![f,target]))?;}
            "limit"=>{
                if !(0..=1048576).contains(&size)||size!=0 && size*1048576<reserved{return Err(BAD)}
                sql(tx.execute("UPDATE folders SET cap=?2 WHERE id=?1",params![f,size]))?;
            }
            "remove"=>{
                if sql(tx.query_row("SELECT EXISTS(SELECT 1 FROM folder_links WHERE parent=?1)",[f],|r|r.get::<_,bool>(0)))?{
                    return Err((StatusCode::CONFLICT,"Remove subfolders first."))
                }
                sql(tx.execute("DELETE FROM folder_links WHERE child=?1",[f]))?;
                if reserved!=0{return Err((StatusCode::CONFLICT,"Empty the folder and its recycle bin first."))}
                sql(tx.execute("DELETE FROM grants WHERE folder=?1",[f]))?;
                sql(tx.execute("DELETE FROM folders WHERE id=?1",[f]))?;
            }
            "upload"|"photo-backup"|"sync-upload"=>{
                if action=="sync-upload"{
                    if !a.manage||sql(tx.query_row("SELECT EXISTS(SELECT 1 FROM grants WHERE folder=?1)",[f],|r|r.get::<_,bool>(0)))?{
                        return Err(FORBIDDEN)
                    }
                    if sql(tx.query_row("SELECT EXISTS(SELECT 1 FROM documents WHERE folder=?1 AND name=?2 COLLATE NOCASE)",
                        params![f,name],|r|r.get::<_,bool>(0)))?{return Err(STALE)}
                }
                if action=="photo-backup" && (!a.manage || size>32*1048576 ||
                   sql(tx.query_row("SELECT EXISTS(SELECT 1 FROM grants WHERE folder=?1)",[f],|r|r.get::<_,bool>(0)))?){
                    return Err((StatusCode::FORBIDDEN,"Photo backup requires a private folder you own."))
                }
                if !a.upload{return Err(FORBIDDEN)}
                if c.name.as_deref()!=Some(name)||!valid(name)||!(1..=8589934592i64).contains(&size){return Err(BAD)}
                let cap:i64=sql(tx.query_row("SELECT cap FROM folders WHERE id=?1",[f],|r|r.get(0)))?;
                if cap>0 && reserved+size>cap*1048576 || storage::used(&tx)?+size>storage::quota(&tx)?*1048576{return Err(FULL)}
                if sql(tx.query_row("SELECT count(*) FROM documents",[],|r|r.get::<_,i64>(0)))?>=4096{return Err(LIMITS)}
                sql(tx.execute("INSERT INTO documents(folder,name,author,size) VALUES(?1,?2,?3,?4)",params![f,name,p.user,size]))?;
                result=tx.last_insert_rowid();
            }
            "trash"|"restore"=>{
                if sql(tx.execute("UPDATE documents SET trash=?3 WHERE folder=?1 AND id=?2 AND received=size AND trash!=?3",params![f,id,action=="trash"]))?!=1{return Err(STALE)}
            }
            "purge"|"discard"=>{
                if sql(tx.execute("DELETE FROM documents WHERE folder=?1 AND id=?2 AND ((?3 AND trash=1) OR (NOT ?3 AND received<size AND (?4 OR author=?5)))",params![f,id,action=="purge",a.manage,p.user]))?!=1{return Err(STALE)}
                sql(tx.execute("DELETE FROM photo_hashes WHERE doc=?1",[id]))?;
                sql(tx.execute("DELETE FROM parts WHERE doc=?1",[id]))?;
            }
            _=>return Err(BAD)
        }
    }
    sql(tx.commit())?;
    Ok(Json(Changed{id:result}))
}

pub(super) fn video(db:&Connection,p:&Principal,id:i64)->Result<(String,i64),Failure>{
    let (folder,_,size,received)=document(db,id)?;
    access(db,p,folder)?;
    if received!=size{return Err(MISSING)}
    let name=sql(db.query_row("SELECT name FROM documents WHERE id=?1",[id],|r|r.get(0)))?;
    Ok((name,size))
}
fn document(db:&Connection,id:i64)->Result<(i64,String,i64,i64),Failure>{
    sql(db.query_row("SELECT folder,author,size,received FROM documents WHERE id=?1 AND trash=0",[id],
        |r|Ok((r.get(0)?,r.get(1)?,r.get(2)?,r.get(3)?))).optional())?.ok_or(MISSING)
}
pub async fn write(State(h):State<Shared>,headers:HeaderMap,Path((id,part)):Path<(i64,i64)>,body:Bytes)->Result<StatusCode,Failure>{
    let mut db=h.db.lock().map_err(|_|INTERNAL)?;
    let p=principal(&h,&headers)?;
    let tx=sql(db.transaction())?;
    let (folder,author,size,received)=document(&tx,id)?;
    if !access(&tx,&p,folder)?.upload || author!=p.user{return Err(FORBIDDEN)}
    if received>=size||part!=received/CHUNK as i64||body.len()!=(size-received).min(CHUNK as i64) as usize{return Err(STALE)}
    sql(tx.execute("INSERT INTO parts VALUES(?1,?2,?3)",params![id,part,body.as_ref()]))?;
    sql(tx.execute("UPDATE documents SET received=received+?2 WHERE id=?1",params![id,body.len() as i64]))?;
    if received+body.len() as i64==size && size<=32*1048576 {
        let name:String=sql(tx.query_row("SELECT name FROM documents WHERE id=?1",[id],|r|r.get(0)))?;
        if matches!(name.to_ascii_lowercase().rsplit('.').next(),Some("jpg"|"jpeg"|"png"|"webp")){
            use sha2::{Digest,Sha256};
            let mut hash=Sha256::new();
            let mut stmt=sql(tx.prepare("SELECT bytes FROM parts WHERE doc=?1 ORDER BY part"))?;
            let mut rows=sql(stmt.query([id]))?;
            while let Some(row)=sql(rows.next())?{
                hash.update(sql(row.get::<_,Vec<u8>>(0))?);
            }
            sql(tx.execute("INSERT INTO photo_hashes VALUES(?1,?2)",params![id,format!("{:x}",hash.finalize())]))?;
        }
    }
    sql(tx.commit())?;
    Ok(StatusCode::NO_CONTENT)
}
pub async fn read(State(h):State<Shared>,headers:HeaderMap,Path((id,part)):Path<(i64,i64)>)->Result<impl IntoResponse,Failure>{
    read_chunk(&h,&headers,id,part,false)
}

pub async fn sync_read(State(h):State<Shared>,headers:HeaderMap,Path((id,part)):Path<(i64,i64)>)->Result<impl IntoResponse,Failure>{
    read_chunk(&h,&headers,id,part,true)
}

fn read_chunk(h:&Hub,headers:&HeaderMap,id:i64,part:i64,private:bool)->Result<axum::response::Response,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let p=principal(&h,&headers)?;
    let (folder,author,size,received)=document(&db,id)?;
    let a=access(&db,&p,folder)?;
    if private&&(!a.manage||author!=p.user||sql(db.query_row("SELECT EXISTS(SELECT 1 FROM grants WHERE folder=?1)",[folder],|r|r.get::<_,bool>(0)))?){
        return Err(FORBIDDEN)
    }
    if received<size && (author!=p.user||!a.upload){return Err(MISSING)}
    let data:Vec<u8>=sql(db.query_row("SELECT bytes FROM parts WHERE doc=?1 AND part=?2",params![id,part],|r|r.get(0)).optional())?.ok_or(MISSING)?;
    Ok(([(header::CONTENT_TYPE,"application/octet-stream"),(header::CONTENT_DISPOSITION,"attachment")],data).into_response())
}
