use super::*;
use data_encoding::BASE32_NOPAD;
use ring::hmac;
use subtle::ConstantTimeEq;
use std::time::{SystemTime,UNIX_EPOCH};

pub const SCHEMA:&str="CREATE TABLE IF NOT EXISTS factors(
 user TEXT PRIMARY KEY, secret BLOB NOT NULL, recovery TEXT NOT NULL,
 enabled INTEGER NOT NULL DEFAULT 0, expires INTEGER NOT NULL,
 last INTEGER NOT NULL DEFAULT -1, failures INTEGER NOT NULL DEFAULT 0,
 window INTEGER NOT NULL DEFAULT 0);";
const BAD:Failure=(StatusCode::UNAUTHORIZED,"Enter a fresh authenticator code or an unused recovery code. Check the clocks on both devices.");
const STALE:Failure=(StatusCode::CONFLICT,"Setup expired or changed. Reopen Security and start again.");
fn now()->Result<i64,Failure>{
    Ok(SystemTime::now().duration_since(UNIX_EPOCH).map_err(|_|INTERNAL)?.as_secs() as i64)
}

// RFC 6238 with the default authenticator settings, six digits per 30 seconds.
fn digits(secret:&[u8],counter:i64)->String{
    let key=hmac::Key::new(hmac::HMAC_SHA1_FOR_LEGACY_USE_ONLY,secret);
    let tag=hmac::sign(&key,&counter.to_be_bytes());
    let bytes=tag.as_ref();
    let offset=(bytes[19]&15) as usize;
    let value=u32::from_be_bytes(bytes[offset..offset+4].try_into().unwrap())&0x7fff_ffff;
    format!("{:06}",value%1_000_000)
}
fn digest(code:&str)->String{
    use sha2::{Digest,Sha256};
    format!("{:x}",Sha256::digest(code.as_bytes()))
}
pub fn enabled(db:&Connection,user:&str)->Result<bool,Failure>{
    db.query_row("SELECT EXISTS(SELECT 1 FROM factors WHERE user=?1 AND enabled=1)",[user],|r|r.get(0)).map_err(|_|INTERNAL)
}

// Called under the hub database lock. All changes and sign-ins also share the sign-in permit.
fn verify(db:&Connection,user:&str,code:&str,enrolling:bool)->Result<(),Failure>{
    let t=now()?;
    let (secret,saved,last,active,expires,failures,start):(Vec<u8>,String,i64,bool,i64,i64,i64)=db.query_row(
        "SELECT secret,recovery,last,enabled,expires,failures,window FROM factors WHERE user=?1",
        [user],|r|Ok((r.get(0)?,r.get(1)?,r.get(2)?,r.get(3)?,r.get(4)?,r.get(5)?,r.get(6)?))
    ).optional().map_err(|_|INTERNAL)?.ok_or(STALE)?;
    if active==enrolling || (!active && t>=expires){return Err(STALE)}
    let recent=t>=start && t-start<60;
    if recent && failures>=5{return Err(LIMIT)}
    let value=code.trim().to_ascii_uppercase().replace('-', "");
    let mut matched=None;
    for step in t/30-1..=t/30+1{
        if bool::from(digits(&secret,step).as_bytes().ct_eq(value.as_bytes())) && step>last {
            matched=Some(step);
        }
    }
    let mut codes:Vec<_>=saved.split_whitespace().collect();
    let count=codes.len();
    if active && value.len()==20 {
        let hash=digest(&value);
        codes.retain(|x|!bool::from(x.as_bytes().ct_eq(hash.as_bytes())));
    }
    if matched.is_none() && count==codes.len(){
        let (n,window)=if recent{(failures+1,start)}else{(1,t)};
        db.execute("UPDATE factors SET failures=?2,window=?3 WHERE user=?1",params![user,n,window]).map_err(|_|INTERNAL)?;
        return Err(BAD)
    }
    db.execute("UPDATE factors SET enabled=1,last=?2,recovery=?3,failures=0 WHERE user=?1",
        params![user,matched.unwrap_or(last),codes.join(" ")]).map_err(|_|INTERNAL)?;
    Ok(())
}
pub fn login(db:&Connection,user:&str,code:&str)->Result<(),Failure>{
    if enabled(db,user)?{verify(db,user,code,false)?}
    Ok(())
}

#[derive(Serialize)]
pub struct Info{enabled:bool,remaining:usize,secret:Option<String>,codes:Vec<String>}
fn info(db:&Connection,user:&str)->Result<Json<Info>,Failure>{
    let saved:Option<String>=db.query_row("SELECT recovery FROM factors WHERE user=?1 AND enabled=1",[user],|r|r.get(0)).optional().map_err(|_|INTERNAL)?;
    Ok(Json(Info{enabled:saved.is_some(),remaining:saved.as_deref().unwrap_or("").split_whitespace().count(),secret:None,codes:vec![]}))
}
pub async fn status(State(h):State<Shared>,headers:HeaderMap)->Result<Json<Info>,Failure>{
    let me=principal(&h,&headers)?;
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    info(&db,&me.user)
}
#[derive(Deserialize)]
pub struct Input{action:String,password:String,code:Option<String>}
pub async fn change(State(h):State<Shared>,headers:HeaderMap,Json(input):Json<Input>)->Result<Json<Info>,Failure>{
    let me=principal(&h,&headers)?;
    let permit=sign_in_permit(&h,me.remote)?;
    tokio::task::spawn_blocking(move||{
        let _permit=permit;
        let user=&me.user;
        let sql=if me.role=="owner"{"SELECT hash FROM owner WHERE user=?1"}else{"SELECT hash FROM people WHERE user=?1 AND enabled=1"};
        let hash:String=h.db.lock().map_err(|_|INTERNAL)?.query_row(sql,[user],|r|r.get(0)).map_err(|_|FORBIDDEN)?;
        let parsed=PasswordHash::new(&hash).map_err(|_|INTERNAL)?;
        Argon2::default().verify_password(input.password.as_bytes(),&parsed).map_err(|_|(StatusCode::UNAUTHORIZED,"Check your current account password."))?;
        principal(&h,&headers)?;
        let db=h.db.lock().map_err(|_|INTERNAL)?;
        let code=input.code.as_deref().unwrap_or("");
        if matches!(input.action.as_str(),"enable"|"disable"){
            db.execute("DELETE FROM home_viewers WHERE user=?1",[user]).map_err(|_|INTERNAL)?;
        }
        match input.action.as_str(){
            "begin" if !enabled(&db,user)?=>{
                let secret=ring::rand::generate::<[u8;20]>(&ring::rand::SystemRandom::new()).map_err(|_|INTERNAL)?.expose();
                let codes:Vec<String>=(0..8).map(|_|pairing::random(10).to_ascii_uppercase()).collect();
                let hashes=codes.iter().map(|c|digest(c)).collect::<Vec<_>>().join(" ");
                db.execute("INSERT OR REPLACE INTO factors(user,secret,recovery,expires) VALUES(?1,?2,?3,?4)",
                    params![user,secret.as_slice(),hashes,now()?+600]).map_err(|_|INTERNAL)?;
                return Ok(Json(Info{enabled:false,remaining:0,secret:Some(BASE32_NOPAD.encode(&secret)),codes}))
            }
            "enable"=>verify(&db,user,code,true)?,
            "disable"=>{
                verify(&db,user,code,false)?;
                db.execute("DELETE FROM factors WHERE user=?1",[user]).map_err(|_|INTERNAL)?;
            }
            _=>return Err(STALE)
        }
        if me.role=="owner"{db.execute("DELETE FROM local_devices",[]).map_err(|_|INTERNAL)?;}
        h.sessions.lock().map_err(|_|INTERNAL)?.retain(|id,p|p.user!=*user || id==token(&headers));
        info(&db,user)
    }).await.map_err(|_|INTERNAL)?
}

#[test]
fn authenticator_vectors_and_recovery(){
    let secret=b"12345678901234567890";
    assert_eq!(digits(secret,59/30),"287082");
    assert_eq!(digits(secret,1111111109/30),"081804");
    let db=Connection::open_in_memory().unwrap();
    db.execute_batch(SCHEMA).unwrap();
    let recovery="0123456789ABCDEF1234";
    db.execute("INSERT INTO factors(user,secret,recovery,expires) VALUES('test',?1,?2,?3)",
        params![secret.as_slice(),digest(recovery),now().unwrap()+600]).unwrap();
    assert!(verify(&db,"test",recovery,true).is_err());
    let code=digits(secret,now().unwrap()/30);
    verify(&db,"test",&code,true).unwrap();
    assert!(login(&db,"test",&code).is_err());
    login(&db,"test",recovery).unwrap();
    assert!(login(&db,"test",recovery).is_err());
    assert!(login(&db,"other","").is_ok());
}
