//! Account-bound downloads. A transfer never grants access to its parent folder.
use super::*;
use axum::{extract::Path,response::IntoResponse};

const MISSING:Failure=(StatusCode::NOT_FOUND,"Transfer unavailable. Refresh Drive or ask the sender to send it again.");
const BAD:Failure=(StatusCode::BAD_REQUEST,"Choose an enabled recipient and an expiry time.");

#[derive(Serialize)]
pub struct Transfer{id:i64,name:String,size:i64,sender:String,recipient:String,until:i64}
pub fn list(db:&Connection,p:&Principal)->Result<Vec<Transfer>,Failure>{
    let now=pairing::now() as i64;
    let mut stmt=db.prepare("SELECT t.id,d.name,d.size,t.sender,t.recipient,t.until
        FROM transfers t JOIN documents d ON d.id=t.doc
        WHERE (t.sender=?1 OR t.recipient=?1) AND t.started<=?2 AND t.until>?2
        AND d.trash=0 AND d.received=d.size ORDER BY t.until,t.id").map_err(|_|INTERNAL)?;
    let rows=stmt.query_map(params![p.user,now],|r|Ok(Transfer{id:r.get(0)?,name:r.get(1)?,size:r.get(2)?,
        sender:r.get(3)?,recipient:r.get(4)?,until:r.get(5)?})).map_err(|_|INTERNAL)?;
    rows.collect::<rusqlite::Result<_>>().map_err(|_|INTERNAL)
}
pub fn send(db:&Connection,p:&Principal,folder:i64,id:i64,target:&str,seconds:i64)->Result<i64,Failure>{
    let now=pairing::now() as i64;
    if now<=0||!matches!(seconds,900|3600|86400|604800)||target==p.user||target.is_empty(){return Err(BAD)}
    if !db.query_row("SELECT EXISTS(SELECT 1 FROM people WHERE user=?1 AND enabled=1 UNION ALL SELECT 1 FROM owner WHERE user=?1)",
        [target],|r|r.get::<_,bool>(0)).map_err(|_|INTERNAL)?{return Err(BAD)}
    if !db.query_row("SELECT EXISTS(SELECT 1 FROM documents d JOIN folders f ON f.id=d.folder
        WHERE d.id=?1 AND d.folder=?2 AND f.creator=?3 AND d.trash=0 AND d.received=d.size)",
        params![id,folder,p.user],|r|r.get::<_,bool>(0)).map_err(|_|INTERNAL)?{return Err(MISSING)}
    db.execute("DELETE FROM transfers WHERE until<=?1 OR started>?1", [now]).map_err(|_|INTERNAL)?;
    if db.query_row("SELECT count(*) FROM transfers WHERE sender=?1",[&p.user],|r|r.get::<_,i64>(0)).map_err(|_|INTERNAL)?>=100{
        return Err((StatusCode::CONFLICT,"Cancel an active transfer first. Limit 100 per sender."))
    }
    if db.execute("INSERT OR IGNORE INTO transfers(doc,sender,recipient,started,until) VALUES(?1,?2,?3,?4,?5)",
        params![id,p.user,target,now,now+seconds]).map_err(|_|INTERNAL)?==0{
        return Err((StatusCode::CONFLICT,"Already sent. Cancel the current transfer before sending again."))
    }
    Ok(db.last_insert_rowid())
}
pub fn cancel(db:&Connection,p:&Principal,id:i64)->Result<(),Failure>{
    if db.execute("DELETE FROM transfers WHERE id=?1 AND (sender=?2 OR recipient=?2)",params![id,p.user]).map_err(|_|INTERNAL)?==0{
        return Err(MISSING)
    }
    Ok(())
}
fn chunk(db:&Connection,user:&str,id:i64,part:i64,now:i64)->Result<Vec<u8>,Failure>{
    db.query_row("SELECT b.bytes FROM transfers t JOIN documents d ON d.id=t.doc JOIN parts b ON b.doc=d.id
        WHERE t.id=?1 AND t.recipient=?2 AND t.started<=?3 AND t.until>?3 AND d.trash=0 AND d.received=d.size AND b.part=?4",
        params![id,user,now,part],|r|r.get(0)).optional().map_err(|_|INTERNAL)?.ok_or(MISSING)
}
pub async fn read(State(h):State<Shared>,headers:HeaderMap,Path((id,part)):Path<(i64,i64)>)->Result<impl IntoResponse,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let p=principal(&h,&headers)?;
    let data=chunk(&db,&p.user,id,part,pairing::now() as i64)?;
    Ok(([(header::CONTENT_TYPE,"application/octet-stream"),(header::CONTENT_DISPOSITION,"attachment"),(header::CACHE_CONTROL,"no-store")],data))
}

#[test]
fn transfer_deadline(){
    let db=Connection::open_in_memory().unwrap();
    crate::init(&db).unwrap();
    db.execute_batch("INSERT INTO documents(id,folder,name,author,size,received) VALUES(1,1,'demo','sender',1,1);
        INSERT INTO parts(doc,part,bytes) VALUES(1,0,x'61');
        INSERT INTO transfers(doc,sender,recipient,started,until) VALUES(1,'sender','guest',100,1000);").unwrap();
    assert_eq!(chunk(&db,"guest",1,0,999).unwrap(),b"a");
    for t in [0,99,1000,1001]{assert_eq!(chunk(&db,"guest",1,0,t),Err(MISSING))}
    db.execute("UPDATE documents SET trash=1",[]).unwrap();
    db.execute("UPDATE documents SET trash=0",[]).unwrap();
    assert_eq!(chunk(&db,"guest",1,0,500),Err(MISSING));
}
