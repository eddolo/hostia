//! Only registered on the loopback router. The client keeps a non-exportable
//! signing key. The database has public keys, never reusable owner tokens.
use super::*;
use data_encoding::HEXLOWER;
use ring::signature::{UnparsedPublicKey,ECDSA_P256_SHA256_FIXED};

pub const SCHEMA:&str="
CREATE TABLE IF NOT EXISTS local_devices(id TEXT PRIMARY KEY, origin TEXT NOT NULL, public BLOB NOT NULL);
CREATE TEMP TABLE IF NOT EXISTS local_challenges(nonce TEXT PRIMARY KEY, device TEXT NOT NULL, created INTEGER NOT NULL);
CREATE TRIGGER IF NOT EXISTS reset_local_devices AFTER UPDATE OF user,hash ON owner BEGIN DELETE FROM local_devices; END;
CREATE TRIGGER IF NOT EXISTS remove_local_devices AFTER DELETE ON owner BEGIN DELETE FROM local_devices; END;";
fn origin(headers:&HeaderMap)->Result<&str,Failure>{
    if headers.contains_key("x-hostia-lan"){return Err(FORBIDDEN)}
    headers.get(header::ORIGIN).and_then(|v|v.to_str().ok()).filter(|o|matches!(*o,LOCAL|DESKTOP)).ok_or(FORBIDDEN)
}
fn allowed(db:&Connection,h:&Hub)->Result<timeouts::Limit,Failure>{
    let limit=timeouts::load(db)?.owner;
    if h.security.locked()||!limit.never(){return Err(FORBIDDEN)}
    Ok(limit)
}
pub fn enroll(db:&Connection,h:&Hub,headers:&HeaderMap,key:&str)->Result<String,Failure>{
    allowed(db,h)?;
    let origin=origin(headers)?;
    if key.len()!=130||!key.starts_with("04"){return Err(FORBIDDEN)}
    let public=HEXLOWER.decode(key.as_bytes()).map_err(|_|FORBIDDEN)?;
    let id=pairing::random(24);
    db.execute("DELETE FROM local_devices WHERE id IN (SELECT id FROM local_devices ORDER BY rowid DESC LIMIT -1 OFFSET 15)",[]).map_err(|_|INTERNAL)?;
    db.execute("INSERT INTO local_devices VALUES(?1,?2,?3)",params![id,origin,public]).map_err(|_|INTERNAL)?;
    Ok(id)
}
#[derive(Deserialize)]
pub struct Proof {id:String,nonce:Option<String>,signature:Option<String>}
pub async fn restore(State(h):State<Shared>,headers:HeaderMap,Json(req):Json<Proof>)->Result<Json<serde_json::Value>,Failure>{
    let origin=origin(&headers)?;
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let limit=allowed(&db,&h)?;
    profiles::expire(&db)?;
    let (key,user,until):(Vec<u8>,String,Option<i64>)=db.query_row(
        "SELECT public,user,expires FROM local_devices JOIN owner_profiles ON device=local_devices.id CROSS JOIN owner WHERE local_devices.id=?1 AND origin=?2",
        params![req.id,origin],|r|Ok((r.get(0)?,r.get(1)?,r.get(2)?))).optional().map_err(|_|INTERNAL)?.ok_or(FORBIDDEN)?;
    let now=i64::try_from(h.started.elapsed().as_secs()).map_err(|_|INTERNAL)?;
    if let (Some(nonce),Some(signature))=(req.nonce,req.signature){
        if nonce.len()!=64||signature.len()!=128{return Err(FORBIDDEN)}
        if db.execute("DELETE FROM local_challenges WHERE nonce=?1 AND device=?2 AND created+30>?3",params![nonce,req.id,now]).map_err(|_|INTERNAL)?!=1{return Err(FORBIDDEN)}
        let payload=format!("Hostia owner v1\n{origin}\n{}\n{nonce}",req.id);
        let sig=HEXLOWER.decode(signature.as_bytes()).map_err(|_|FORBIDDEN)?;
        UnparsedPublicKey::new(&ECDSA_P256_SHA256_FIXED,key).verify(payload.as_bytes(),&sig).map_err(|_|FORBIDDEN)?;
        db.execute("UPDATE owner_profiles SET used=?1 WHERE device=?2",params![pairing::now() as i64,req.id]).map_err(|_|INTERNAL)?;
        let mut sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
        sessions.retain(|_,p|p.live());
        if let Some((value,_))=sessions.iter().find(|(_,p)|!p.remote&&p.role=="owner"&&p.browser.as_ref()==Some(&req.id)){
            return Ok(Json(serde_json::json!({"token":value})))
        }
        let value=pairing::random(32);
        sessions.insert(value.clone(),Principal{media_only:false,until:until.map(|t|t as u64),timer:timeouts::Timer::new(limit),trusted:false,audio:None,playback:None,
            seen:Instant::now(),ip:None,created:Instant::now(),role:"owner".into(),user,remote:false,browser:Some(req.id)});
        return Ok(Json(serde_json::json!({"token":value})))
    }
    db.execute("DELETE FROM local_challenges WHERE created+30<=?1 OR nonce IN (SELECT nonce FROM local_challenges WHERE device=?2 ORDER BY rowid DESC LIMIT -1 OFFSET 7)",params![now,req.id]).map_err(|_|INTERNAL)?;
    let nonce=pairing::random(32);
    db.execute("INSERT INTO local_challenges VALUES(?1,?2,?3)",params![nonce,req.id,now]).map_err(|_|INTERNAL)?;
    Ok(Json(serde_json::json!({"nonce":nonce})))
}
pub async fn forget(State(h):State<Shared>,headers:HeaderMap)->Result<StatusCode,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    owner(&h,&headers)?;
    db.execute("DELETE FROM local_devices",[]).map_err(|_|INTERNAL)?;
    h.sessions.lock().map_err(|_|INTERNAL)?.retain(|k,p|p.remote||p.role!="owner"||k==token(&headers));
    Ok(StatusCode::NO_CONTENT)
}

#[cfg(test)]
mod tests{
    use super::*;
    use ring::signature::{KeyPair,EcdsaKeyPair,ECDSA_P256_SHA256_FIXED_SIGNING};
    #[tokio::test]
    async fn saved_owner_is_local_and_revocable(){
        let db=Connection::open_in_memory().unwrap();
        init(&db).unwrap();
        db.execute("INSERT INTO owner VALUES(1,'test','owner','test')",[]).unwrap();
        let h=Arc::new(Hub{parties:Mutex::default(),security:security::Guard::load(&db).unwrap(),key:None,
            network:Mutex::default(),started:Instant::now(),db:Mutex::new(db),sessions:Mutex::default(),
            attempts:Mutex::default(),busy:Arc::new(tokio::sync::Semaphore::new(1))});
        let mut headers=HeaderMap::new();
        headers.insert(header::ORIGIN,DESKTOP.parse().unwrap());
        let rng=ring::rand::SystemRandom::new();
        let alg=&ECDSA_P256_SHA256_FIXED_SIGNING;
        let bytes=EcdsaKeyPair::generate_pkcs8(alg,&rng).unwrap();
        let key=EcdsaKeyPair::from_pkcs8(alg,bytes.as_ref(),&rng).unwrap();
        let id=enroll(&h.db.lock().unwrap(),&h,&headers,&HEXLOWER.encode(key.public_key().as_ref())).unwrap();
        let challenge=||Json(Proof{id:id.clone(),nonce:None,signature:None});
        let mut other=headers.clone();
        other.insert(header::ORIGIN,LOCAL.parse().unwrap());
        assert!(restore(State(h.clone()),other,challenge()).await.is_err());
        let mut remote=headers.clone();
        remote.insert("x-hostia-lan","test".parse().unwrap());
        assert!(restore(State(h.clone()),remote,challenge()).await.is_err());
        let Json(v)=restore(State(h.clone()),headers.clone(),challenge()).await.unwrap();
        let nonce=v["nonce"].as_str().unwrap();
        let sig=key.sign(&rng,format!("Hostia owner v1\n{DESKTOP}\n{id}\n{nonce}").as_bytes()).unwrap();
        let proof=||Json(Proof{id:id.clone(),nonce:Some(nonce.into()),signature:Some(HEXLOWER.encode(sig.as_ref()))});
        let Json(v)=restore(State(h.clone()),headers.clone(),proof()).await.unwrap();
        assert!(restore(State(h.clone()),headers.clone(),proof()).await.is_err());
        headers.insert(header::AUTHORIZATION,format!("Bearer {}",v["token"].as_str().unwrap()).parse().unwrap());
        owner(&h,&headers).unwrap();
        let Json(rows)=profiles::list(State(h.clone()),headers.clone()).await.unwrap();
        let rows=serde_json::to_value(rows).unwrap();
        assert_eq!(rows[0]["current"],true);
        assert!(!rows.to_string().contains(&id));
        let reference=rows[0]["reference"].as_str().unwrap().to_owned();
        let limit=|hours|Json(profiles::Change::Limit{reference:reference.clone(),hours});
        assert!(profiles::change(State(h.clone()),headers.clone(),limit(2)).await.is_err());
        profiles::change(State(h.clone()),headers.clone(),limit(24)).await.unwrap();
        assert!(principal(&h,&headers).unwrap().until.unwrap()>pairing::now()+86000);
        profiles::change(State(h.clone()),headers.clone(),limit(0)).await.unwrap();
        assert!(principal(&h,&headers).unwrap().until.is_none());
        let second=enroll(&h.db.lock().unwrap(),&h,&headers,&HEXLOWER.encode(key.public_key().as_ref())).unwrap();
        h.db.lock().unwrap().execute("UPDATE owner_profiles SET expires=1 WHERE device=?1",[&second]).unwrap();
        assert!(restore(State(h.clone()),headers.clone(),Json(Proof{id:second,nonce:None,signature:None})).await.is_err());
        assert_eq!(h.db.lock().unwrap().query_row("SELECT count(*) FROM owner_profiles",[],|r|r.get::<_,i64>(0)).unwrap(),1);
        logout(State(h.clone()),headers.clone()).await.unwrap();
        assert!(restore(State(h.clone()),headers,challenge()).await.is_err());
    }
}
