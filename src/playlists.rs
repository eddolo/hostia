use super::*;

const INVALID:Failure=(StatusCode::BAD_REQUEST,"Use a playlist name of 1–64 characters and up to 500 different songs.");
const CHANGED:Failure=(StatusCode::CONFLICT,"Playlist changed or unavailable. Refresh Music and try again.");

#[derive(Serialize)]
pub struct Playlist {
    id:i64,
    revision:i64,
    name:String,
    tracks:Vec<i64>,
    missing:usize,
}
#[derive(Deserialize)]
#[serde(tag="action",rename_all="lowercase")]
pub enum Edit {
    Create{name:String,tracks:Vec<i64>},
    Update{id:i64,revision:i64,name:String,tracks:Vec<i64>},
    Delete{id:i64,revision:i64},
}

fn available(p:&Principal,id:i64)->bool{
    media::video(p,id).is_ok_and(|(name,size)|size>0&&cinema::audio(&name))
}
pub async fn list(State(h):State<Shared>,headers:HeaderMap)->Result<Json<Vec<Playlist>>,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let p=principal(&h,&headers)?;
    let mut stmt=db.prepare("SELECT id,revision,name,tracks FROM playlists WHERE user=?1 ORDER BY name COLLATE NOCASE,id").map_err(|_|INTERNAL)?;
    let rows=stmt.query_map([&p.user],|r|Ok((r.get(0)?,r.get(1)?,r.get(2)?,r.get::<_,String>(3)?))).map_err(|_|INTERNAL)?;
    let mut lists=Vec::new();
    let mut access=std::collections::HashMap::new();
    for row in rows{
        let (id,revision,name,json)=row.map_err(|_|INTERNAL)?;
        let mut tracks:Vec<i64>=serde_json::from_str(&json).map_err(|_|INTERNAL)?;
        let total=tracks.len();
        tracks.retain(|&id|*access.entry(id).or_insert_with(||available(&p,id)));
        lists.push(Playlist{id,revision,name,missing:total-tracks.len(),tracks});
    }
    Ok(Json(lists))
}
pub async fn save(State(h):State<Shared>,headers:HeaderMap,Json(edit):Json<Edit>)->Result<StatusCode,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let p=principal(&h,&headers)?;
    let (target,name,tracks)=match edit{
        Edit::Delete{id,revision}=>{
            if db.execute("DELETE FROM playlists WHERE user=?1 AND id=?2 AND revision=?3",params![p.user,id,revision]).map_err(|_|INTERNAL)?!=1{return Err(CHANGED)}
            return Ok(StatusCode::NO_CONTENT)
        },
        Edit::Update{id,revision,name,tracks}=>{
            // A filtered snapshot must never silently erase songs on a disconnected drive.
            let old:String=db.query_row("SELECT tracks FROM playlists WHERE user=?1 AND id=?2 AND revision=?3",params![p.user,id,revision],|r|r.get(0)).map_err(|_|CHANGED)?;
            if !serde_json::from_str::<Vec<i64>>(&old).map_err(|_|INTERNAL)?.iter().all(|&id|available(&p,id)){return Err(CHANGED)}
            (Some((id,revision)),name,tracks)
        },
        Edit::Create{name,tracks}=>{
            let count:i64=db.query_row("SELECT count(*) FROM playlists WHERE user=?1",[&p.user],|r|r.get(0)).map_err(|_|INTERNAL)?;
            if count>=100{return Err((StatusCode::BAD_REQUEST,"Remove a playlist before adding another. Limit 100."))}
            (None,name,tracks)
        },
    };
    let name=name.trim();
    let mut seen=std::collections::HashSet::new();
    if name.is_empty()||name.chars().count()>64||name.chars().any(char::is_control)||tracks.len()>500||
        tracks.iter().any(|&id|!seen.insert(id)||!available(&p,id)){return Err(INVALID)}
    let json=serde_json::to_string(&tracks).map_err(|_|INTERNAL)?;
    if let Some((id,revision))=target{
        if db.execute("UPDATE playlists SET name=?1,tracks=?2,revision=revision+1 WHERE id=?3 AND user=?4 AND revision=?5",
            params![name,json,id,p.user,revision]).map_err(|_|INTERNAL)?!=1{return Err(CHANGED)}
    }else{
        db.execute("INSERT INTO playlists(user,name,tracks) VALUES(?1,?2,?3)",params![p.user,name,json]).map_err(|_|INTERNAL)?;
    }
    Ok(StatusCode::NO_CONTENT)
}
