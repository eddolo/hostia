//! Account recovery on an unlocked hub. Storage keys are never changed here.
use super::*;
use subtle::ConstantTimeEq;

pub const SCHEMA:&str="CREATE TABLE IF NOT EXISTS owner_recovery(
 id INTEGER PRIMARY KEY CHECK(id=1), digest BLOB NOT NULL CHECK(length(digest)=32));";
const BAD:Failure=(StatusCode::BAD_REQUEST,"Check the account and use a new password of 12–128 characters.");
const INVALID:Failure=(StatusCode::UNAUTHORIZED,"Check the recovery key for this hub. It may have been replaced or already used.");

#[derive(Deserialize)]
pub struct Input {
 action:String,
 #[serde(default)] password:String,
 #[serde(default)] next:String,
 #[serde(default)] factor:String,
 #[serde(default)] key:String,
 target:Option<String>,
}
#[derive(Serialize)]
pub struct Info { active:bool, key:Option<String>, #[serde(skip_serializing_if="Option::is_none")] impact:Option<Impact> }
#[derive(Serialize)]
struct Impact {sessions:usize, devices:Vec<String>}
#[derive(Deserialize)]
pub struct Preview {target:Option<String>}
fn active(db:&Connection)->Result<bool,Failure>{
 db.query_row("SELECT EXISTS(SELECT 1 FROM owner_recovery)",[],|r|r.get(0)).map_err(|_|INTERNAL)
}
pub async fn status(State(h):State<Shared>,headers:HeaderMap, axum::extract::Query(q):axum::extract::Query<Preview>)->Result<Json<Info>,Failure>{
 owner(&h,&headers)?;
 let db=h.db.lock().map_err(|_|INTERNAL)?;
 let impact=if let Some(target)=q.target{
     let mut net=h.network.lock().map_err(|_|INTERNAL)?;
     let mut devices=net.as_mut().map(|n|n.registry.affected(&target)).unwrap_or_default();
     let mut stmt=db.prepare("SELECT id,label FROM home_viewers WHERE user=?1 AND until>unixepoch()").map_err(|_|INTERNAL)?;
     for row in stmt.query_map([&target],|r|Ok((r.get::<_,String>(0)?,r.get::<_,String>(1)?))).map_err(|_|INTERNAL)?{
         let (id,label)=row.map_err(|_|INTERNAL)?;
         devices.insert(id,label);
     }
     let sessions=h.sessions.lock().map_err(|_|INTERNAL)?.values().filter(|p|p.user==target&&p.live()).count();
     let mut devices:Vec<_>=devices.into_values().collect();
     devices.sort();
     Some(Impact{sessions,devices})
 }else{None};
 Ok(Json(Info{active:active(&db)?,key:None,impact}))
}

pub async fn update(State(h):State<Shared>,headers:HeaderMap,Json(input):Json<Input>)->Result<Json<Info>,Failure>{
 let remote=headers.contains_key("x-hostia-lan");
 if remote && input.action!="change"{return Err(FORBIDDEN)}
 let permit=sign_in_permit(&h,remote)?;
 tokio::task::spawn_blocking(move||{
    let _permit=permit;
    let recovering=input.action=="recover";
    let (actor,admin)=if recovering{
        let db=h.db.lock().map_err(|_|INTERNAL)?;
        let user:String=db.query_row("SELECT user FROM owner",[],|r|r.get(0)).map_err(|_|INVALID)?;
        let saved:Vec<u8>=db.query_row("SELECT digest FROM owner_recovery WHERE id=1",[],|r|r.get(0)).map_err(|_|INVALID)?;
        let key=input.key.trim().replace('-', "").to_ascii_lowercase();
        if !bool::from(saved.as_slice().ct_eq(&pairing::digest(&key))){return Err(INVALID)}
        (user,true)
    }else{
        let me=principal(&h,&headers)?;
        let admin=me.role=="owner";
        if input.action!="change" && (!admin||me.remote){return Err(FORBIDDEN)}
        let sql=if admin{"SELECT hash FROM owner WHERE user=?1"}else{"SELECT hash FROM people WHERE user=?1 AND enabled=1"};
        let hash:String=h.db.lock().map_err(|_|INTERNAL)?.query_row(sql,[&me.user],|r|r.get(0)).map_err(|_|FORBIDDEN)?;
        let parsed=PasswordHash::new(&hash).map_err(|_|INTERNAL)?;
        Argon2::default().verify_password(input.password.as_bytes(),&parsed).map_err(|_|(StatusCode::UNAUTHORIZED,"Check your current password."))?;
        (me.user,admin)
    };
    let target=match input.action.as_str(){
        "change"|"recover"|"create"|"retire"=>actor.as_str(),
        "reset"=>input.target.as_deref().filter(|t|!t.is_empty()&&*t!=actor).ok_or(BAD)?,
        _=>return Err(BAD)
    };
    let kit=matches!(input.action.as_str(),"create"|"retire");
    let hash=if kit{None}else{
        if !(12..=128).contains(&input.next.chars().count()) || input.next==input.password{return Err(BAD)}
        Some(Argon2::default().hash_password(input.next.as_bytes(),&SaltString::generate(&mut OsRng)).map_err(|_|INTERNAL)?.to_string())
    };
    let mut db=h.db.lock().map_err(|_|INTERNAL)?;
    if !recovering && principal(&h,&headers)?.user!=actor{return Err(FORBIDDEN)}
    // Keep failed attempts, but never spend a spare code on an interrupted reset.
    let tx=db.transaction().map_err(|_|INTERNAL)?;
    if let Err(error)=factor::login(&tx,&actor,&input.factor){
        tx.commit().map_err(|_|INTERNAL)?;
        return Err(error)
    }
    h.attempts.lock().map_err(|_|INTERNAL)?.retain(|e|e.1!=remote);
    if kit {
        let key=if input.action=="create"{
            let secret=pairing::random(32);
            tx.execute("INSERT OR REPLACE INTO owner_recovery(id,digest) VALUES(1,?1)",[pairing::digest(&secret).as_slice()]).map_err(|_|INTERNAL)?;
            Some(secret)
        }else{
            tx.execute("DELETE FROM owner_recovery",[]).map_err(|_|INTERNAL)?;
            None
        };
        tx.commit().map_err(|_|INTERNAL)?;
        return Ok(Json(Info{active:key.is_some(),key,impact:None}))
    }
    let mut net=h.network.lock().map_err(|_|INTERNAL)?;
    let mut sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    if admin && target==actor{
        if tx.execute("UPDATE owner SET hash=?1 WHERE user=?2",params![hash,target]).map_err(|_|INTERNAL)?!=1{return Err(BAD)}
        tx.execute_batch("DELETE FROM owner_recovery; DELETE FROM local_devices;").map_err(|_|INTERNAL)?;
    }else if tx.execute("UPDATE people SET hash=?1 WHERE user=?2",params![hash,target]).map_err(|_|INTERNAL)?!=1{return Err(BAD)}
    tx.execute("DELETE FROM home_viewers WHERE user=?1",[target]).map_err(|_|INTERNAL)?;
    tx.execute("DELETE FROM factors WHERE user=?1 AND enabled=0",[target]).map_err(|_|INTERNAL)?;
    tx.commit().map_err(|_|INTERNAL)?;
    if let Some(n)=net.as_mut(){
        n.registry.forget(target);
        n.tv.forget_user(target,&sessions);
    }
    sessions.retain(|_,p|p.user!=target);
    Ok(Json(Info{active:false,key:None,impact:None}))
 }).await.map_err(|_|INTERNAL)?
}
