//! Local owner sign-in records. The UI gets an opaque reference, never a login key.
use super::*;

pub const SCHEMA: &str = "
CREATE TABLE IF NOT EXISTS owner_profiles(
 device TEXT PRIMARY KEY, label TEXT NOT NULL DEFAULT '', saved INTEGER, used INTEGER, expires INTEGER
);
CREATE TRIGGER IF NOT EXISTS profile_added AFTER INSERT ON local_devices BEGIN
 INSERT INTO owner_profiles(device,saved,used) VALUES(NEW.id,unixepoch(),unixepoch());
END;
CREATE TRIGGER IF NOT EXISTS profile_removed AFTER DELETE ON local_devices BEGIN
 DELETE FROM owner_profiles WHERE device=OLD.id;
END;
DELETE FROM owner_profiles WHERE device NOT IN (SELECT id FROM local_devices);
INSERT OR IGNORE INTO owner_profiles(device) SELECT id FROM local_devices;";

fn reference(id:&str)->String {
    data_encoding::HEXLOWER.encode(&pairing::digest(id)[..16])
}

#[derive(Serialize)]
pub struct ProfileRow {
    reference:String,
    label:String,
    desktop:bool,
    current:bool,
    active:bool,
    saved:Option<i64>,
    used:Option<i64>,
    expires:Option<i64>,
}

fn matches_profile(p:&Principal,id:&str)->bool {
    !p.remote && p.role=="owner" && p.browser.as_deref()==Some(id)
}

pub fn expire(db:&Connection)->Result<(),Failure>{
    db.execute("DELETE FROM local_devices WHERE id IN
        (SELECT device FROM owner_profiles WHERE expires<=?1 OR expires>?1+2592000)",
        [pairing::now() as i64]).map_err(|_|INTERNAL)?;
    Ok(())
}

pub async fn list(State(h):State<Shared>, headers:HeaderMap)->Result<Json<Vec<ProfileRow>>,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    owner(&h,&headers)?;
    expire(&db)?;
    let sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    let me=sessions.get(token(&headers)).filter(|p|p.live()).ok_or(FORBIDDEN)?;
    let mut stmt=db.prepare("SELECT id,origin,label,saved,used,expires
        FROM local_devices JOIN owner_profiles ON device=id ORDER BY local_devices.rowid DESC").map_err(|_|INTERNAL)?;
    let rows=stmt.query_map([],|r|{
        let id:String=r.get(0)?;
        Ok(ProfileRow{
            reference:reference(&id),label:r.get(2)?,desktop:r.get::<_,String>(1)?==DESKTOP,
            current:matches_profile(me,&id),
            active:sessions.values().any(|p|matches_profile(p,&id)&&p.live()),
            saved:r.get(3)?,used:r.get(4)?,expires:r.get(5)?,
        })
    }).map_err(|_|INTERNAL)?.collect::<rusqlite::Result<Vec<_>>>().map_err(|_|INTERNAL)?;
    Ok(Json(rows))
}

#[derive(Deserialize)]
#[serde(tag="action",rename_all="lowercase",deny_unknown_fields)]
pub enum Change {
    Rename {reference:String,label:String},
    Limit {reference:String,hours:u64},
    Forget {reference:String},
}

pub async fn change(State(h):State<Shared>, headers:HeaderMap,Json(change):Json<Change>)->Result<StatusCode,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    owner(&h,&headers)?;
    expire(&db)?;
    let wanted=match &change{
        Change::Rename{reference,..}|Change::Limit{reference,..}|Change::Forget{reference}=>reference,
    };
    let mut stmt=db.prepare("SELECT id FROM local_devices").map_err(|_|INTERNAL)?;
    let ids=stmt.query_map([],|r|r.get::<_,String>(0)).map_err(|_|INTERNAL)?
        .collect::<rusqlite::Result<Vec<_>>>().map_err(|_|INTERNAL)?;
    drop(stmt);
    let id=ids.into_iter().find(|id|reference(id)==*wanted)
        .ok_or((StatusCode::NOT_FOUND,"Saved sign-in unavailable. Refresh this list."))?;
    let mut sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    let me=sessions.get(token(&headers)).filter(|p|p.live()&&!p.remote&&p.role=="owner").ok_or(FORBIDDEN)?;
    match change {
        Change::Forget{..}=>{
            if matches_profile(me,&id){
                return Err((StatusCode::CONFLICT,"Use Sign out to forget this profile."))
            }
            db.execute("DELETE FROM local_devices WHERE id=?1",[&id]).map_err(|_|INTERNAL)?;
            sessions.retain(|_,p|!matches_profile(p,&id));
        }
        Change::Rename{label,..}=>{
            let name=label.trim();
            if name.chars().count()>40||name.chars().any(char::is_control){
                return Err((StatusCode::BAD_REQUEST,"Use a name of up to 40 characters."))
            }
            db.execute("UPDATE owner_profiles SET label=?1 WHERE device=?2",params![name,id]).map_err(|_|INTERNAL)?;
        }
        Change::Limit{hours,..}=>{
            if !matches!(hours,0|1|24|168|720){
                return Err((StatusCode::BAD_REQUEST,"Choose an available time limit."))
            }
            let until=(hours!=0).then(||pairing::now()+hours*3600);
            db.execute("UPDATE owner_profiles SET expires=?1 WHERE device=?2",params![until.map(|v|v as i64),id]).map_err(|_|INTERNAL)?;
            for p in sessions.values_mut().filter(|p|matches_profile(p,&id)){p.until=until}
        }
    }
    Ok(StatusCode::NO_CONTENT)
}
