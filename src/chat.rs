use super::*;
use axum::extract::Query;

// Sessions supply the sender. Direct threads are always scoped to that account.
pub const SCHEMA:&str="
CREATE TABLE IF NOT EXISTS rooms(
    id INTEGER PRIMARY KEY, name TEXT UNIQUE COLLATE NOCASE NOT NULL
);
INSERT OR IGNORE INTO rooms(id,name) VALUES(1,'General');
CREATE TABLE IF NOT EXISTS messages(
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    room INTEGER REFERENCES rooms(id), peer TEXT, sender TEXT NOT NULL,
    body TEXT NOT NULL, sent INTEGER NOT NULL DEFAULT (unixepoch()),
    nonce TEXT NOT NULL, UNIQUE(sender,nonce),
    CHECK ((room IS NULL) != (peer IS NULL))
);
CREATE INDEX IF NOT EXISTS room_history ON messages(room,id);
CREATE INDEX IF NOT EXISTS direct_history ON messages(sender,peer,id);
CREATE INDEX IF NOT EXISTS recent_posts ON messages(sender,sent);";

#[derive(Deserialize)]
pub struct NewRoom {name:String}
#[derive(Deserialize)]
pub struct Thread {room:Option<i64>,peer:Option<String>,before:Option<i64>,after:Option<i64>}
#[derive(Deserialize)]
pub struct Post {room:Option<i64>,peer:Option<String>,body:String,nonce:String}
#[derive(Serialize)]
pub struct Room {id:i64,name:String,latest:i64}
#[derive(Serialize)]
pub struct Contact {name:String,latest:i64}
#[derive(Serialize)]
pub struct Message {id:i64,sender:String,body:String,sent:i64}
#[derive(Serialize)]
pub struct Page {rooms:Vec<Room>,contacts:Vec<Contact>,messages:Vec<Message>,more:bool}

const BAD:Failure=(StatusCode::BAD_REQUEST,"Choose one room or one active contact.");
const MISSING:Failure=(StatusCode::NOT_FOUND,"Conversation unavailable. Return to General.");

fn validate(db:&Connection,me:&Principal,room:Option<i64>,peer:Option<&str>)->Result<(),Failure>{
    let exists:bool=match (room,peer){
        (Some(id),None)=>db.query_row("SELECT EXISTS(SELECT 1 FROM rooms WHERE id=?1)",[id],|r|r.get(0)),
        (None,Some(name)) if name!=me.user && me.role!="viewer" =>
            db.query_row("SELECT EXISTS(SELECT 1 FROM owner WHERE user=?1 UNION ALL
               SELECT 1 FROM people WHERE user=?1 AND role='member' AND enabled=1)",[name],|r|r.get(0)),
        (None,Some(_))=>return Err(FORBIDDEN),
        _=>return Err(BAD)
    }.map_err(|_|INTERNAL)?;
    if !exists{return Err(MISSING)}
    Ok(())
}

pub async fn create(State(h):State<Shared>,headers:HeaderMap,Json(input):Json<NewRoom>)->Result<Json<i64>,Failure>{
    owner(&h,&headers)?;
    let name=input.name.trim();
    if name.is_empty()||name.chars().count()>40||name.chars().any(char::is_control){
        return Err((StatusCode::BAD_REQUEST,"Use a room name of 1–40 characters."))
    }
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let n=db.execute("INSERT OR IGNORE INTO rooms(name) VALUES(?1)",[name]).map_err(|_|INTERNAL)?;
    if n==0{return Err((StatusCode::CONFLICT,"That room already exists."))}
    Ok(Json(db.last_insert_rowid()))
}

pub async fn read(State(h):State<Shared>,headers:HeaderMap,Query(q):Query<Thread>)->Result<Json<Page>,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let me=principal(&h,&headers)?;
    validate(&db,&me,q.room,q.peer.as_deref())?;
    if q.before.is_some()&&q.after.is_some(){return Err(BAD)}
    let mut rooms_q=db.prepare("SELECT id,name,coalesce((SELECT max(id) FROM messages WHERE room=rooms.id),0)
        FROM rooms ORDER BY id").map_err(|_|INTERNAL)?;
    let rooms=rooms_q.query_map([],|r|Ok(Room{id:r.get(0)?,name:r.get(1)?,latest:r.get(2)?}))
        .map_err(|_|INTERNAL)?.collect::<Result<Vec<_>,_>>().map_err(|_|INTERNAL)?;
    let mut contacts=vec![];
    if me.role!="viewer"{
        let mut users=db.prepare("WITH enabled(name) AS (
            SELECT user FROM owner UNION ALL SELECT user FROM people WHERE enabled=1 AND role='member')
            SELECT name,max(
                coalesce((SELECT max(id) FROM messages WHERE sender=?1 AND peer=enabled.name),0),
                coalesce((SELECT max(id) FROM messages WHERE sender=enabled.name AND peer=?1),0))
            FROM enabled WHERE name!=?1 ORDER BY name COLLATE NOCASE").map_err(|_|INTERNAL)?;
        contacts=users.query_map([&me.user],|r|Ok(Contact{name:r.get(0)?,latest:r.get(1)?}))
            .map_err(|_|INTERNAL)?.collect::<Result<Vec<_>,_>>().map_err(|_|INTERNAL)?;
    }
    let filter=if q.room.is_some(){"room=?1"}else{"((sender=?2 AND peer=?1) OR (sender=?1 AND peer=?2))"};
    let order=if q.after.is_some(){"ASC"}else{"DESC"};
    let sql=format!("SELECT id,sender,body,sent FROM messages WHERE {filter} AND id>?3 AND id<?4 ORDER BY id {order} LIMIT 51");
    let mut stmt=db.prepare(&sql).map_err(|_|INTERNAL)?;
    let target:&dyn rusqlite::ToSql=if let Some(ref room)=q.room{room}else{&q.peer};
    let mut messages=stmt.query_map(params![target,me.user,q.after.unwrap_or(0),q.before.unwrap_or(i64::MAX)],
        |r|Ok(Message{id:r.get(0)?,sender:r.get(1)?,body:r.get(2)?,sent:r.get(3)?}))
        .map_err(|_|INTERNAL)?.collect::<Result<Vec<_>,_>>().map_err(|_|INTERNAL)?;
    let more=messages.len()>50;
    messages.truncate(50);
    if q.after.is_none(){messages.reverse()}
    Ok(Json(Page{rooms,contacts,messages,more}))
}

pub async fn send(State(h):State<Shared>,headers:HeaderMap,Json(p):Json<Post>)->Result<Json<i64>,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let me=principal(&h,&headers)?;
    if me.role=="viewer"{return Err(FORBIDDEN)}
    validate(&db,&me,p.room,p.peer.as_deref())?;
    let text=p.body.trim();
    if text.is_empty()||text.chars().count()>1000||text.contains('\0')||p.nonce.len()!=32||!p.nonce.bytes().all(|b|b.is_ascii_hexdigit()){
        return Err((StatusCode::BAD_REQUEST,"Enter a message of 1–1,000 characters."))
    }
    let prior=db.query_row("SELECT id,room IS ?3 AND peer IS ?4 AND body=?5 FROM messages WHERE sender=?1 AND nonce=?2",
        params![me.user,p.nonce,p.room,p.peer,text],|r|Ok((r.get::<_,i64>(0)?,r.get::<_,bool>(1)?))).optional().map_err(|_|INTERNAL)?;
    if let Some((id,same))=prior{
        return if same{Ok(Json(id))}else{Err((StatusCode::CONFLICT,"Message already submitted with different contents."))}
    }
    let recent:i64=db.query_row("SELECT count(*) FROM messages WHERE sender=?1 AND sent>unixepoch()-10",[&me.user],|r|r.get(0)).map_err(|_|INTERNAL)?;
    if recent>=20{return Err((StatusCode::TOO_MANY_REQUESTS,"Wait ten seconds before sending more messages."))}
    db.execute("INSERT INTO messages(room,peer,sender,body,nonce) VALUES(?1,?2,?3,?4,?5)",
        params![p.room,p.peer,me.user,text,p.nonce]).map_err(|_|INTERNAL)?;
    Ok(Json(db.last_insert_rowid()))
}
