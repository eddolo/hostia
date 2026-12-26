use rand::RngCore;
use super::*;
use std::{fs,path::{Path,PathBuf},sync::atomic::{AtomicBool,Ordering},time::{SystemTime,UNIX_EPOCH}};
use rusqlite::{backup::Backup,OpenFlags};

static RUNNING:AtomicBool=AtomicBool::new(false);
static LAST_ERROR:Mutex<Option<&'static str>>=Mutex::new(None);
const FAILED:Failure=(StatusCode::INTERNAL_SERVER_ERROR,"Backup failed. Check free space and write access to the Backups folder.");
const DAY:u64=86400;

#[derive(Serialize)]
struct Entry {protected:Option<bool>,name:String,bytes:u64,time:u64,automatic:bool}
#[derive(Serialize)]
pub struct Summary {mirror:Option<String>,protected:bool,folder:String,daily:bool,running:bool,error:Option<&'static str>,entries:Vec<Entry>}
#[derive(Deserialize)]
pub struct Schedule {daily:bool}

fn root(h:&Hub)->Result<PathBuf,Failure>{
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    Ok(Path::new(db.path().ok_or(INTERNAL)?).parent().ok_or(INTERNAL)?.join("Backups"))
}
fn now()->u64{SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_secs()}
fn list(dir:&Path)->Result<Vec<Entry>,Failure>{
    let mut entries=vec![];
    if !dir.try_exists().map_err(|_|FAILED)?{return Ok(entries)}
    for item in fs::read_dir(dir).map_err(|_|FAILED)?{
        let item=item.map_err(|_|FAILED)?;
        let name=item.file_name().to_string_lossy().into_owned();
        let Some(stem)=name.strip_suffix(".sqlite3") else{continue};
        let parts:Vec<_>=stem.split('-').collect();
        if parts.len()!=3||!matches!(parts[0],"daily"|"manual")||parts[2].len()!=16||u64::from_str_radix(parts[2],16).is_err(){continue}
        let Ok(time)=parts[1].parse::<u64>() else{continue};
        if !item.file_type().map_err(|_|FAILED)?.is_file(){continue}
        let automatic=parts[0]=="daily";
        entries.push(Entry{protected:vault::protected(&item.path()).ok(),name,bytes:item.metadata().map_err(|_|FAILED)?.len(),time,automatic});
    }
    entries.sort_by_key(|e|std::cmp::Reverse(e.time));
    Ok(entries)
}
pub async fn summary(State(h):State<Shared>,headers:HeaderMap)->Result<Json<Summary>,Failure>{
    owner(&h,&headers)?;
    let dir=root(&h)?;
    Ok(Json(Summary{mirror:mirror_dir().map(|p|p.display().to_string()),protected:h.key.is_some(),
        daily:dir.join("daily.enabled").is_file(),folder:dir.display().to_string(),entries:list(&dir)?,
        running:RUNNING.load(Ordering::Acquire),error:*LAST_ERROR.lock().map_err(|_|INTERNAL)?
    }))
}
pub async fn schedule(State(h):State<Shared>,headers:HeaderMap,Json(s):Json<Schedule>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    let dir=root(&h)?;
    let flag=dir.join("daily.enabled");
    if s.daily{
        fs::create_dir_all(&dir).map_err(|_|FAILED)?;
        fs::write(flag,b"1").map_err(|_|FAILED)?;
        if !RUNNING.load(Ordering::Acquire){let _=launch(dir,true,h.key.clone());}
    }else if flag.exists(){fs::remove_file(flag).map_err(|_|FAILED)?}
    Ok(StatusCode::NO_CONTENT)
}
pub(crate) fn snapshot(dir:&Path,daily:bool,key:Option<&vault::Key>)->Result<(),Failure>{
    if daily{
        if !dir.join("daily.enabled").is_file(){return Ok(())}
        if let Some(e)=list(dir)?.iter().find(|e|e.automatic&&e.protected==Some(key.is_some())&&now().saturating_sub(e.time)<DAY){
            return replicate(&dir.join(&e.name),key.is_some())
        }
    }
    fs::create_dir_all(dir).map_err(|_|FAILED)?;
    let kind=if daily{"daily"}else{"manual"};
    let name=format!("{}-{}-{:016x}",kind,now(),OsRng.next_u64());
    let temp=dir.join(format!("{name}.partial"));
    let dest=dir.join(format!("{name}.sqlite3"));
    fs::File::create_new(&temp).map_err(|_|FAILED)?;
    let result=(||{
        let src=Connection::open_with_flags(dir.parent().ok_or(FAILED)?.join("hub.sqlite3"),OpenFlags::SQLITE_OPEN_READ_ONLY).map_err(|_|FAILED)?;
        let mut target=Connection::open(&temp).map_err(|_|FAILED)?;
        if let Some(secret)=key{
            vault::key_connection(&src,secret).map_err(|_|FAILED)?;
            vault::key_connection(&target,secret).map_err(|_|FAILED)?;
        }
        Backup::new(&src,&mut target).map_err(|_|FAILED)?.run_to_completion(512,Duration::from_millis(5),None).map_err(|_|FAILED)?;
        // Completed backups must not restore a listener key or a remembered session.
        if target.table_exists(None,"local_devices").map_err(|_|FAILED)?{
            target.execute_batch("PRAGMA secure_delete=ON; DELETE FROM local_devices;").map_err(|_|FAILED)?;
        }
        if target.table_exists(None,"home_viewers").map_err(|_|FAILED)?{
            target.execute_batch("PRAGMA secure_delete=ON; DELETE FROM home_viewers;").map_err(|_|FAILED)?;
        }
        let check:String=target.query_row("PRAGMA integrity_check",[],|r|r.get(0)).map_err(|_|FAILED)?;
        if check!="ok"{return Err(FAILED)}
        vault::check_drive(&target).map_err(|_| (StatusCode::INTERNAL_SERVER_ERROR,
            "Backup stopped because Drive records could not be verified. Keep the hub and earlier backups intact. Check another copy before recovery."))?;
        target.close().map_err(|_|FAILED)?;
        if vault::protected(&temp).map_err(|_|FAILED)?!=key.is_some(){return Err(FAILED)}
        let check_db=Connection::open_with_flags(&temp,OpenFlags::SQLITE_OPEN_READ_ONLY).map_err(|_|FAILED)?;
        if let Some(secret)=key{vault::key_connection(&check_db,secret).map_err(|_|FAILED)?;}
        check_db.query_row("SELECT COUNT(*) FROM owner",[],|_|Ok(())).map_err(|_|FAILED)?;
        drop(check_db);
        fs::rename(&temp,&dest).map_err(|_|FAILED)?;
        replicate(&dest,key.is_some())?;
        if daily{
            for old in list(dir)?.iter().filter(|e|e.automatic).skip(3){
                fs::remove_file(dir.join(&old.name)).map_err(|_|FAILED)?;
            }
        }
        Ok(())
    })();
    if result.is_err(){let _=fs::remove_file(temp);}
    result
}
// Reserve the same slot as snapshot and inspection until process exit.
// Keep serving while the worker finishes so the owner can see its result.
#[cfg(windows)]
pub async fn wait_for_shutdown() {
    while RUNNING.compare_exchange(false, true, Ordering::AcqRel, Ordering::Acquire).is_err() {
        tokio::time::sleep(Duration::from_millis(200)).await;
    }
}

fn launch(dir:PathBuf,daily:bool,key:Option<vault::Key>)->Result<(),Failure>{
    if RUNNING.swap(true,Ordering::AcqRel){return Err((StatusCode::CONFLICT,"A backup is already running."))}
    tokio::spawn(async move{
        let result=tokio::task::spawn_blocking(move||snapshot(&dir,daily,key.as_ref())).await.unwrap_or(Err(FAILED));
        if let Ok(mut e)=LAST_ERROR.lock(){*e=result.err().map(|f|f.1)}
        RUNNING.store(false,Ordering::Release);
    });
    Ok(())
}
#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Check {
    name: String,
    second: bool,
}

pub async fn check(State(h): State<Shared>, headers: HeaderMap, Json(req): Json<Check>)
    -> Result<Json<vault::Inspection>, Failure>
{
    owner(&h, &headers)?;
    let dir = root(&h)?;
    let key = h.key.clone();
    if RUNNING.swap(true, Ordering::AcqRel) {
        return Err((StatusCode::CONFLICT, "A backup or check is already running."));
    }
    // Keep the slot until the blocking work finishes, even if the browser disconnects.
    struct Slot;
    impl Drop for Slot {
        fn drop(&mut self) { RUNNING.store(false, Ordering::Release); }
    }
    let slot = Slot;
    let report = tokio::task::spawn_blocking(move || {
        let _guard = slot;
        let unavailable = (StatusCode::NOT_FOUND, "Copy unavailable. Refresh backups and check the drive.");
        // Only accept a name returned by the hub's own completed backup listing.
        let entry = list(&dir)?.into_iter().find(|e| e.name == req.name).ok_or(unavailable)?;
        let base = if req.second {
            mirror_dir().filter(|p| p.is_absolute() && key.is_some()
                && fs::symlink_metadata(p).is_ok_and(|m| m.is_dir())
                && p.canonicalize().ok() != dir.canonicalize().ok()).ok_or(unavailable)?
        } else { dir };
        let path = base.join(entry.name);
        if !fs::symlink_metadata(&path).is_ok_and(|m| m.is_file()) { return Err(unavailable); }
        vault::inspect(&path, key.as_ref()).map_err(|_| (StatusCode::UNPROCESSABLE_ENTITY,
            "Could not verify this copy. Check the drive, file and original passphrase. Keep other backups."))
    }).await.map_err(|_| INTERNAL)??;
    owner(&h, &headers)?;
    Ok(Json(report))
}

pub async fn create(State(h):State<Shared>,headers:HeaderMap)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    launch(root(&h)?,false,h.key.clone())?;
    Ok(StatusCode::ACCEPTED)
}
pub fn watch(dir:PathBuf,key:Option<vault::Key>){
    tokio::spawn(async move{
        loop{
            if dir.join("daily.enabled").is_file(){let _=launch(dir.clone(),true,key.clone());}
            tokio::time::sleep(Duration::from_secs(600)).await;
        }
    });
}

fn mirror_dir()->Option<PathBuf>{
    std::env::var_os("HOSTIA_BACKUP_DIR").map(PathBuf::from)
}
const MIRROR_ERROR:Failure=(StatusCode::INTERNAL_SERVER_ERROR,"Local backup saved. Second copy failed. Check encryption, the backup drive, hard link support and free space.");

fn replicate(src:&Path,encrypted:bool)->Result<(),Failure>{
    let Some(dir)=mirror_dir() else{return Ok(())};
    replicate_to(src,encrypted,&dir)
}

fn replicate_to(src:&Path,encrypted:bool,dir:&Path)->Result<(),Failure>{
    use std::io::{self,Read,Write};
    use sha2::{Digest,Sha256};
    if !encrypted || !dir.is_absolute() || !fs::symlink_metadata(dir).is_ok_and(|m|m.is_dir()){
        return Err(MIRROR_ERROR)
    }
    let target=dir.join(src.file_name().ok_or(MIRROR_ERROR)?);
    if dir.canonicalize().map_err(|_|MIRROR_ERROR)?==src.parent().ok_or(MIRROR_ERROR)?.canonicalize().map_err(|_|MIRROR_ERROR)?{
        return Err(MIRROR_ERROR)
    }
    fn digest(file:&Path)->io::Result<Vec<u8>>{
        let mut input=fs::File::open(file)?;
        let mut hash=Sha256::new();
        let mut buf=vec![0u8;256*1024];
        loop{
            let n=input.read(&mut buf)?;
            if n==0{break}
            hash.update(&buf[..n]);
        }
        Ok(hash.finalize().to_vec())
    }
    match fs::symlink_metadata(&target) {
        Ok(meta) => {
            // A retry must never replace an existing file, even if verification fails.
            if !meta.is_file() { return Err(MIRROR_ERROR); }
            if meta.len() != src.metadata().map_err(|_| MIRROR_ERROR)?.len()
                || digest(src).map_err(|_| MIRROR_ERROR)? != digest(&target).map_err(|_| MIRROR_ERROR)?
            {
                return Err((StatusCode::INTERNAL_SERVER_ERROR,
                    "Second backup differs from the local copy. Both files were kept. Check the backups before restoring."));
            }
            return Ok(());
        }
        Err(e) if e.kind() == io::ErrorKind::NotFound => (),
        Err(_) => return Err(MIRROR_ERROR),
    }
    let tmp=dir.join(format!("hostia-{}.partial",pairing::random(16)));
    let mut output=fs::File::create_new(&tmp).map_err(|_|MIRROR_ERROR)?;
    let result=(|| -> io::Result<()> {
        let mut input=fs::File::open(src)?;
        io::copy(&mut input,&mut output)?;
        output.flush()?;
        output.sync_all()?;
        drop(output);
        if digest(src)?!=digest(&tmp)?{return Err(io::Error::other("Copy mismatch"))}
        // Publish without overwriting any preexisting destination.
        fs::hard_link(&tmp,&target)
    })();
    let _=fs::remove_file(&tmp);
    result.map_err(|_|MIRROR_ERROR)
}

#[test]
fn second_copy_retries_verify_contents_and_preserve_both_files() {
    let root = std::env::temp_dir().join(format!("hostia-mirror-{}", pairing::random(16)));
    fs::create_dir(&root).unwrap();
    let mirror = root.join("mirror");
    let src = root.join("daily-test.sqlite3");
    let dst = mirror.join("daily-test.sqlite3");
    let bytes = vec![7u8; 256 * 1024 + 17];
    fs::write(&src, &bytes).unwrap();
    assert!(replicate_to(&src, true, &mirror).is_err());
    fs::create_dir(&mirror).unwrap();
    assert!(replicate_to(&src, false, &mirror).is_err());
    assert!(replicate_to(&src, true, &root).is_err());
    assert!(!dst.exists());
    replicate_to(&src, true, &mirror).unwrap();
    replicate_to(&src, true, &mirror).unwrap();
    assert_eq!(fs::read(&dst).unwrap(), bytes);
    let mut damaged = bytes.clone();
    *damaged.last_mut().unwrap() ^= 1;
    fs::write(&dst, &damaged).unwrap();
    assert!(replicate_to(&src, true, &mirror).is_err(), "equal length hid changed contents");
    assert_eq!(fs::read(&dst).unwrap(), damaged);
    fs::write(&dst, b"partial").unwrap();
    assert!(replicate_to(&src, true, &mirror).is_err());
    assert_eq!(fs::read(&dst).unwrap(), b"partial");
    assert_eq!(fs::read(&src).unwrap(), bytes);
    assert_eq!(fs::read_dir(&mirror).unwrap().count(), 1);
    fs::rename(&dst, mirror.join("quarantined")).unwrap();
    replicate_to(&src, true, &mirror).unwrap();
    assert_eq!(fs::read(&dst).unwrap(), bytes);
    fs::remove_dir_all(root).unwrap();
}
