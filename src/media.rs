//! The host supplies the directory locally. HTTP clients can only name indexed IDs.
use super::*;
pub mod compat;
mod captions;
use std::{fs::{self, File},io::{Read,Seek,SeekFrom},path::{Path,PathBuf},sync::{OnceLock,RwLock,mpsc}};
use axum::{extract::Path as Param,response::IntoResponse};
use sha2::{Digest,Sha256};

const UNAVAILABLE:Failure=(StatusCode::NOT_FOUND,"Media unavailable. Reconnect the disk and rescan Cinema.");
const MAX:usize=4096;
static LIBRARY:OnceLock<Library>=OnceLock::new();
struct Library {
    storage:PathBuf, state:RwLock<StateData>, editing:tokio::sync::Mutex<()>, wake:mpsc::SyncSender<()>
}
struct StateData {
    root:Option<PathBuf>, guest:Option<String>, index:Index, busy:bool, revision:u64, last_request:Option<Instant>
}
#[derive(Default)]
struct Index {entries:HashMap<i64,Entry>,online:bool,partial:bool}
#[derive(Clone)]
struct Entry {video_id:Option<i64>,tags:Option<SongTags>,path:PathBuf,id:i64,folder:String,name:String,size:i64,caption:bool}
#[derive(Serialize)]
pub struct Listing {settings:Option<Settings>,configured:bool,online:bool,partial:bool,scanning:bool,guest:Option<String>,items:Vec<Item>}
#[derive(Serialize)]
struct Item {#[serde(skip_serializing_if="Option::is_none")] video_id:Option<i64>,#[serde(skip_serializing_if="Option::is_none")] tags:Option<SongTags>,compatible:bool,id:i64,name:String,folder:String,size:i64,cover:bool,description:Option<String>}

#[derive(Serialize)]
struct Settings {phone:bool,compatible:bool,native:bool, path:Option<String>, people:Vec<String>,revision:u64}
fn allowed(p:&Principal,l:&StateData)->bool{
    (p.role=="owner"&&!p.remote)||l.guest.as_ref()==Some(&p.user)
}
fn regular(meta:&fs::Metadata)->bool{
    #[cfg(windows)]{
        use std::os::windows::fs::MetadataExt;
        // Reject hidden/system entries and reparse points, including junctions.
        if meta.file_attributes() & (2|4|1024)!=0{return false}
    }
    !meta.file_type().is_symlink()&&(meta.is_dir()||meta.is_file())
}
fn kind(name:&str)->Option<bool>{
    match name.rsplit_once('.')?.1.to_ascii_lowercase().as_str(){
        "mp4"|"m4v"|"webm"|"mov"|"ogv"|"avi"|"mkv"|"mpg"|"mpeg"|"wmv"|"ts"|"m2ts"|"3gp"|"flv"=>Some(false),
        "srt"|"vtt"=>Some(true),
        _=>None
    }
}

// Verify the opened object too. A path can change between scanning and opening.
fn checked(path:&Path)->Option<(File,i64,i64)>{
    let before=fs::symlink_metadata(path).ok()?;
    if !before.is_file()||!regular(&before){return None}
    let mut opts=fs::OpenOptions::new();
    opts.read(true);
    #[cfg(any(target_os="linux",target_os="macos"))]{
        use std::os::unix::fs::OpenOptionsExt;
        opts.custom_flags(libc::O_NOFOLLOW|libc::O_NONBLOCK);
    }
    #[cfg(windows)]{
        use std::os::windows::fs::OpenOptionsExt;
        opts.custom_flags(0x00200000); // FILE_FLAG_OPEN_REPARSE_POINT
    }
    let file=opts.open(path).ok()?;
    let info=file.metadata().ok()?;
    if !info.is_file()||!regular(&info)||info.len()==0||info.len()>(1u64<<53)-1{return None}
    let mut hash=Sha256::new();
    hash.update(path.to_str()?.as_bytes());
    hash.update(info.len().to_be_bytes());
    hash.update(info.modified().ok()?.duration_since(std::time::UNIX_EPOCH).ok()?.as_nanos().to_be_bytes());
    #[cfg(unix)]{
        use std::os::unix::fs::MetadataExt;
        if info.nlink()!=1 || info.dev()!=before.dev() || info.ino()!=before.ino(){return None}
        hash.update(info.dev().to_be_bytes());hash.update(info.ino().to_be_bytes());
    }
    #[cfg(target_os="macos")]{
        use std::os::{fd::AsRawFd,unix::ffi::OsStrExt};
        let mut buf=[0u8;libc::PATH_MAX as usize];
        // F_GETPATH resolves the already-open descriptor. Reject changes through parent symlinks.
        if unsafe{libc::fcntl(file.as_raw_fd(),libc::F_GETPATH,buf.as_mut_ptr())}!=0{return None}
        let length=buf.iter().position(|&b|b==0)?;
        if std::ffi::OsStr::from_bytes(&buf[..length])!=path.as_os_str(){return None}
    }
    #[cfg(any(target_os="linux",target_os="android"))]{
        use std::os::fd::AsRawFd;
        if fs::read_link(format!("/proc/self/fd/{}",file.as_raw_fd())).ok()?!=path{return None}
    }
    #[cfg(windows)]{
        use std::os::windows::{ffi::OsStringExt,io::AsRawHandle};
        use windows_sys::Win32::Storage::FileSystem::{GetFileInformationByHandle,GetFinalPathNameByHandleW,BY_HANDLE_FILE_INFORMATION};
        let mut buf=vec![0u16;32768];
        let handle=file.as_raw_handle();
        // The file owns the handle for the duration of both calls. Buffers are writable.
        let mut data:BY_HANDLE_FILE_INFORMATION=unsafe{std::mem::zeroed()};
        if unsafe{GetFileInformationByHandle(handle,&mut data)}==0||data.nNumberOfLinks!=1{return None}
        let len=unsafe{GetFinalPathNameByHandleW(handle,buf.as_mut_ptr(),buf.len() as u32,0)} as usize;
        if len==0||len>=buf.len()||PathBuf::from(std::ffi::OsString::from_wide(&buf[..len]))!=path{return None}
        for n in [data.dwVolumeSerialNumber,data.nFileIndexHigh,data.nFileIndexLow]{hash.update(n.to_be_bytes())}
    }
    let id=i64::from_be_bytes(hash.finalize()[..8].try_into().ok()?)&((1<<52)-1);
    Some((file,id,info.len() as i64))
}

fn directory(raw:&Path,storage:&Path)->Option<PathBuf>{
    if raw.file_name().is_some_and(|n|n.to_string_lossy().starts_with('.')){return None}
    if !raw.is_absolute()||raw.parent().is_none()||raw.components().any(|c|matches!(c,std::path::Component::ParentDir)){return None}
    #[cfg(windows)]
    if raw.to_string_lossy().starts_with(r"\\"){return None}
    for parent in raw.ancestors().filter(|p|p.parent().is_some()){
        if !fs::symlink_metadata(parent).is_ok_and(|m|{
            #[cfg(windows)] {
                use std::os::windows::fs::MetadataExt;
                if m.file_attributes() & 1024 != 0 {return false}
            }
            m.is_dir() && (parent != raw || regular(&m))
        }){return None}
    }
    let (Ok(root),Ok(data))=(raw.canonicalize(),storage.canonicalize()) else{return None};
    if root.starts_with(&data)||data.starts_with(&root)||root.parent().is_none(){return None}
    Some(root)
}
// Track only directories admitted by the scan. Never open film contents while idle.
type Stamps=Vec<(PathBuf,std::time::SystemTime)>;
fn changed(stamps:&Stamps)->bool{
    stamps.iter().any(|(path,old)|{
        !fs::symlink_metadata(path).is_ok_and(|m|
            m.is_dir()&&regular(&m)&&m.modified().ok().as_ref()==Some(old))
    })
}
#[derive(Clone,Serialize)]
struct SongTags {artist:String,album:String,genre:String}
fn song_tags(file:File)->Option<SongTags>{
    use lofty::{config::ParseOptions,file::TaggedFileExt,probe::Probe,tag::{Accessor,ItemKey}};
    let options=ParseOptions::new().read_cover_art(false).read_properties(false);
    let data=Probe::new(std::io::BufReader::new(file)).options(options).guess_file_type().ok()?.read().ok()?;
    let tag=data.primary_tag().or_else(||data.first_tag())?;
    let clean=|s:&str|s.trim().chars().filter(|c|!c.is_control()).take(72).collect::<String>();
    let artist=tag.artist();
    let artist=clean(tag.get_string(&ItemKey::AlbumArtist).or(artist.as_deref()).unwrap_or_default());
    let album=clean(&tag.album().unwrap_or_default());
    let genre=clean(&tag.genre().unwrap_or_default());
    if artist.is_empty()&&album.is_empty()&&genre.is_empty(){return None}
    Some(SongTags{artist,album,genre})
}
fn scan(raw:&Path,storage:&Path,stamps:&mut Stamps,cache:&mut HashMap<i64,Option<SongTags>>)->Index{
    let mut out=Index::default();
    let Some(root)=directory(raw,storage) else{return out};
    let mut stack=vec![(root.clone(),0usize)];
    let mut seen=0;
    while let Some((dir,depth))=stack.pop(){
        if !fs::symlink_metadata(&dir).is_ok_and(|m|m.is_dir()&&regular(&m))||dir.canonicalize().ok().as_ref()!=Some(&dir){
            out.partial=true;continue
        }
        if let Ok(t)=fs::symlink_metadata(&dir).and_then(|m|m.modified()){
            stamps.push((dir.clone(),t));
        }
        let Ok(entries)=fs::read_dir(&dir) else{out.partial=true;continue};
        if depth==0{out.online=true}
        for result in entries{
            seen+=1;
            if seen>50000||out.entries.len()>=MAX{out.partial=true;return out}
            let Ok(entry)=result else{out.partial=true;continue};
            let path=entry.path();
            let Ok(name)=entry.file_name().into_string() else{continue};
            if name.starts_with('.')||name.starts_with('$')||name.chars().any(char::is_control){continue}
            let Ok(meta)=fs::symlink_metadata(&path) else{out.partial=true;continue};
            if !regular(&meta){continue}
            if meta.is_dir(){
                if depth<12{stack.push((path,depth+1))}else{out.partial=true}
                continue
            }
            let caption=if dir.strip_prefix(&root).ok().and_then(|p|p.iter().next()).and_then(|p|p.to_str()).is_some_and(|s|s.eq_ignore_ascii_case("Music")){
                if !cinema::audio(&name){continue}
                false
            }else if let Some(c)=kind(&name){c}else{continue};
            if caption&&meta.len()>1048576{continue}
            let Some((file,id,size))=checked(&path) else{out.partial=true;continue};
            let folder=dir.strip_prefix(&root).unwrap().to_string_lossy().replace('\\',"/");
            let tags=if cinema::audio(&name){
                cache.entry(id).or_insert_with(||song_tags(file)).clone()
            }else{None};
            out.entries.insert(id,Entry{video_id:None,tags,path,id,folder,name,size,caption});
        }
    }
    out
}
pub fn start(storage:&Path,db:&Connection)->rusqlite::Result<()>{
    if !cfg!(any(windows,target_os="linux",target_os="macos",target_os="android")){return Ok(())}
    db.execute_batch("CREATE TABLE IF NOT EXISTS cinema_link(id INTEGER PRIMARY KEY CHECK(id=1),path TEXT,guest TEXT,marker TEXT)")?;
    let saved=db.query_row("SELECT path,guest,marker FROM cinema_link WHERE id=1",[],
        |r|Ok((r.get::<_,Option<String>>(0)?,r.get::<_,Option<String>>(1)?,r.get::<_,String>(2)?))).optional()?;
    // Don't reactivate access from an old or transplanted database backup.
    let (root,guest)=match saved{
        Some((path,user,marker)) if fs::read_to_string(storage.join("cinema.device")).ok().as_ref()==Some(&marker)=>(path.map(PathBuf::from),user),
        Some(_)=>(None,None),
        None=>(std::env::var_os("HOSTIA_MEDIA_DIR").filter(|v|!v.is_empty()).map(PathBuf::from),
            std::env::var("HOSTIA_MEDIA_GUEST").ok().filter(|v|!v.is_empty()))
    };
    let (wake,rx)=mpsc::sync_channel(1);
    let state=RwLock::new(StateData{last_request:None,busy:root.is_some(),root,guest,index:Index::default(),revision:0});
    if LIBRARY.set(Library{storage:storage.to_owned(),state,editing:Default::default(),wake}).is_err(){return Ok(())}
    std::thread::spawn(move||{
        let l=LIBRARY.get().unwrap();
        let mut settling=false;
        let mut tags=HashMap::new();
        loop{
            let (root,revision)={
                let Ok(mut state)=l.state.write() else{return};
                state.busy=state.root.is_some();
                (state.root.clone(),state.revision)
            };
            let mut stamps=Vec::new();
            let mut next=root.map(|path|scan(&path,&l.storage,&mut stamps,&mut tags)).unwrap_or_default();
            tags.retain(|id,_|next.entries.contains_key(id));
            captions::link(&mut next);
            if let Ok(mut state)=l.state.write(){
                if state.revision==revision{state.index=next;state.busy=false}
            }
            // Coalesce bursts. A second pass catches files still being copied on the first pass.
            let started=Instant::now();
            let interval=Duration::from_secs(if stamps.len()>500{15}else{3});
            loop{
                if rx.recv_timeout(interval).is_ok(){settling=false;break}
                if changed(&stamps){settling=true;break}
                if (settling&&started.elapsed()>=Duration::from_secs(12))||
                    started.elapsed()>=Duration::from_secs(300){
                    settling=false;break
                }
            }
        }
    });
    Ok(())
}
fn entry(p:&Principal,id:i64,caption:bool)->Result<Entry,Failure>{
    let state=LIBRARY.get().ok_or(UNAVAILABLE)?.state.read().map_err(|_|INTERNAL)?;
    if !allowed(p,&state){return Err(UNAVAILABLE)}
    state.index.entries.get(&id).filter(|v|v.caption==caption).cloned().ok_or(UNAVAILABLE)
}
pub fn video(p:&Principal,id:i64)->Result<(String,i64),Failure>{
    let e=entry(p,id,false)?;
    Ok((e.name,e.size))
}
pub fn read(p:&Principal,id:i64,pos:i64,len:usize,caption:bool)->Result<Vec<u8>,Failure>{
    let e=entry(p,id,caption)?;
    let (mut file,key,size)=checked(&e.path).ok_or(UNAVAILABLE)?;
    if key!=id||size!=e.size||pos<0||pos>=size||len>drive::CHUNK{return Err(UNAVAILABLE)}
    let mut data=vec![0;len.min((size-pos) as usize)];
    file.seek(SeekFrom::Start(pos as u64)).and_then(|_|file.read_exact(&mut data)).map_err(|_|UNAVAILABLE)?;
    Ok(data)
}
pub async fn subtitle(State(h):State<Shared>,headers:HeaderMap,Param(id):Param<i64>)->Result<impl IntoResponse,Failure>{
    let p=principal(&h,&headers)?;
    let data=tokio::task::spawn_blocking(move||read(&p,id,0,1048576,true)).await.map_err(|_|INTERNAL)??;
    Ok(([(header::CONTENT_TYPE,"text/plain; charset=utf-8"),(header::X_CONTENT_TYPE_OPTIONS,"nosniff")],data))
}
pub async fn rescan(State(h):State<Shared>,headers:HeaderMap)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    let l=LIBRARY.get().ok_or(UNAVAILABLE)?;
    let mut state=l.state.write().map_err(|_|INTERNAL)?;
    if state.root.is_none(){return Err(UNAVAILABLE)}
    if !state.busy{state.busy=true;let _=l.wake.try_send(());}
    Ok(StatusCode::ACCEPTED)
}
#[derive(Deserialize)]
pub struct Browse {refresh:Option<bool>}
pub async fn list(State(h):State<Shared>,headers:HeaderMap,axum::extract::Query(query):axum::extract::Query<Browse>)->Result<Json<Listing>,Failure>{
    if query.refresh==Some(true){refresh(&h,&headers).await?}
    listing(&h,&headers)
}
#[derive(Serialize)]
pub struct Caption {id:i64,name:String,size:i64}
pub async fn captions_for(State(h):State<Shared>,headers:HeaderMap,Param(id):Param<i64>)->Result<Json<Vec<Caption>>,Failure>{
    let p=principal(&h,&headers)?;
    if cinema::audio(&video(&p,id)?.0){return Err(UNAVAILABLE)}
    refresh(&h,&headers).await?;
    let p=principal(&h,&headers)?;
    let state=LIBRARY.get().ok_or(UNAVAILABLE)?.state.read().map_err(|_|INTERNAL)?;
    if !allowed(&p,&state)||!state.index.entries.contains_key(&id){return Err(UNAVAILABLE)}
    if state.busy{return Err((StatusCode::CONFLICT,"Scan still running. Try again in a few seconds."))}
    let mut files=state.index.entries.values().filter(|e|e.video_id==Some(id))
        .map(|e|Caption{id:e.id,name:e.name.clone(),size:e.size}).collect::<Vec<_>>();
    files.sort_by(|a,b|a.name.cmp(&b.name));
    Ok(Json(files))
}
async fn refresh(h:&Hub,headers:&HeaderMap)->Result<(),Failure>{
    let p=principal(h,headers)?;
    if let Some(l)=LIBRARY.get(){
        let wait={
            let mut state=l.state.write().map_err(|_|INTERNAL)?;
            if state.root.is_some()&&allowed(&p,&state){
                // Guests may refresh only the linked index. They cannot supply a path.
                if !state.busy&&state.last_request.is_none_or(|t|t.elapsed()>=Duration::from_secs(3)){
                    state.last_request=Some(Instant::now());
                    state.busy=true;
                    let _=l.wake.try_send(());
                }
                state.busy
            }else{false}
        };
        if wait{
            for _ in 0..60{
                tokio::time::sleep(Duration::from_millis(50)).await;
                if !l.state.read().map_err(|_|INTERNAL)?.busy{break}
            }
        }
    }
    Ok(())
}
fn listing(h:&Hub,headers:&HeaderMap)->Result<Json<Listing>,Failure>{
    // Recheck the session and folder grant after the asynchronous scan.
    let p=principal(&h,&headers)?;
    let mut result=Listing{settings:None,configured:false,online:false,scanning:false,partial:false,guest:None,items:Vec::new()};
    let Some(l)=LIBRARY.get() else{return Ok(Json(result))};
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let state=l.state.read().map_err(|_|INTERNAL)?;
    if !allowed(&p,&state){return Ok(Json(result))}
    if p.role=="owner"&&!p.remote{
        let mut q=db.prepare("SELECT user FROM people WHERE enabled=1 ORDER BY user").map_err(|_|INTERNAL)?;
        let people=q.query_map([],|r|r.get(0)).map_err(|_|INTERNAL)?.collect::<rusqlite::Result<Vec<String>>>().map_err(|_|INTERNAL)?;
        result.settings=Some(Settings{phone:cfg!(target_os="android"),compatible:compat::enabled(),native:cfg!(any(windows,target_os="android")),people,revision:state.revision,
            path:state.root.as_ref().map(|s|s.to_string_lossy().into_owned())});
        result.guest=state.guest.clone();
    }
    if state.root.is_none(){return Ok(Json(result))}
    let index=&state.index;
    result.configured=true;
    result.online=index.online;result.partial=index.partial;result.scanning=state.busy;
    let mut q=db.prepare("SELECT EXISTS(SELECT 1 FROM cinema_covers WHERE drive=2 AND video=?1),(SELECT description FROM cinema_notes WHERE drive=2 AND video=?1)").map_err(|_|INTERNAL)?;
    let compatible=compat::enabled();
    for e in index.entries.values(){
        let (cover,description)=q.query_row([e.id],|r|Ok((r.get(0)?,r.get(1)?))).map_err(|_|INTERNAL)?;
        result.items.push(Item{video_id:e.video_id,tags:e.tags.clone(),compatible:compatible&&!cinema::audio(&e.name),id:e.id,folder:e.folder.clone(),name:e.name.clone(),size:e.size,cover,description});
    }
    result.items.sort_by(|a,b|(&a.folder,&a.name).cmp(&(&b.folder,&b.name)));
    Ok(Json(result))
}

#[cfg(windows)]
fn choose()->Result<Option<PathBuf>,Failure>{
    use windows_sys::Win32::{UI::Shell::*,System::Com::*};
    use std::os::windows::ffi::OsStringExt;
    let title:Vec<u16>="Hostia Cinema — choose a private video folder including its subfolders\0".encode_utf16().collect();
    let mut path=[0u16;260];
    let mut name=[0u16;260];
    unsafe extern "system" fn show(hwnd:windows_sys::Win32::Foundation::HWND,msg:u32,_:isize,_:isize)->i32{
        if msg==BFFM_INITIALIZED{
            use windows_sys::Win32::UI::WindowsAndMessaging::{ShowWindow,SW_SHOW};
            // A hidden launcher can override the first ShowWindow call via STARTUPINFO.
            // The system owns this dialog for the duration of the callback.
            unsafe{ShowWindow(hwnd,SW_SHOW);ShowWindow(hwnd,SW_SHOW);}
        }
        0
    }
    let info=BROWSEINFOW{lpfn:Some(show),lpszTitle:title.as_ptr(),pszDisplayName:name.as_mut_ptr(),
        ulFlags:BIF_RETURNONLYFSDIRS|BIF_EDITBOX|BIF_NEWDIALOGSTYLE|BIF_NONEWFOLDERBUTTON,..Default::default()};
    // Dedicated STA thread. Strings and MAX_PATH buffers live through the modal call.
    unsafe{
        if CoInitializeEx(std::ptr::null(),COINIT_APARTMENTTHREADED as u32)<0{return Err(INTERNAL)}
        let id=SHBrowseForFolderW(&info);
        let result=if id.is_null(){Ok(None)}else{
            let ok=SHGetPathFromIDListW(id,path.as_mut_ptr());
            CoTaskMemFree(id.cast());
            if ok==0{Err(INVALID)}else{
                let end=path.iter().position(|c|*c==0).unwrap_or(path.len());
                Ok(Some(PathBuf::from(std::ffi::OsString::from_wide(&path[..end]))))
            }
        };
        CoUninitialize();
        result
    }
}
const INVALID:Failure=(StatusCode::BAD_REQUEST,"Choose a readable local video folder outside hub storage.");
#[derive(Deserialize)]
pub struct Change{action:String,path:Option<String>,guest:Option<String>,revision:u64}
pub async fn configure(State(h):State<Shared>,headers:HeaderMap,Json(change):Json<Change>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    let l=LIBRARY.get().ok_or(UNAVAILABLE)?;
    let conflict=(StatusCode::CONFLICT,"Refresh Cinema and try again.");
    let _guard=l.editing.try_lock().map_err(|_|conflict)?;
    let previous={
        let state=l.state.read().map_err(|_|INTERNAL)?;
        if state.revision!=change.revision{return Err(conflict)}
        state.root.clone()
    };
    let (root,guest)=match change.action.as_str(){
        "disconnect"=>(None,None),
        "share" if previous.is_some()=>(previous,change.guest),
        "link"=>{
            #[cfg(windows)]
            let path={
                if change.path.is_some(){return Err(INVALID)}
                let picked=tokio::task::spawn_blocking(||std::thread::spawn(choose).join())
                    .await.map_err(|_|INTERNAL)?.map_err(|_|INTERNAL)??;
                let Some(path)=picked else{return Ok(StatusCode::NO_CONTENT)};
                path
            };
            #[cfg(target_os="android")]
            let path={
                if change.path.is_some(){return Err(INVALID)}
                std::env::var_os("HOSTIA_MEDIA_DIR").map(PathBuf::from).ok_or(INVALID)?
            };
            #[cfg(not(any(windows,target_os="android")))]
            let path=PathBuf::from(change.path.ok_or(INVALID)?);
            let path=tokio::task::spawn_blocking(move||{
                let root=directory(&path,&l.storage).ok_or(INVALID)?;
                fs::read_dir(root).map_err(|_|INVALID)?;
                Ok::<_,Failure>(path)
            }).await.map_err(|_|INTERNAL)??;
            (Some(path),None)
        }
        _=>return Err(INVALID)
    };
    owner(&h,&headers)?;
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    if let Some(user)=&guest{
        if !db.query_row("SELECT EXISTS(SELECT 1 FROM people WHERE user=?1 AND enabled=1)",[user],|r|r.get::<_,bool>(0)).map_err(|_|INTERNAL)?{return Err(INVALID)}
    }
    let path=root.as_ref().map(|r|r.to_str().ok_or(INVALID)).transpose()?;
    let marker=pairing::random(32);
    let mut state=l.state.write().map_err(|_|INTERNAL)?;
    let device=l.storage.join("cinema.device");
    let tmp=l.storage.join(format!("cinema-{}.tmp",pairing::random(12)));
    {
        use std::io::Write;
        let mut output=File::create_new(&tmp).map_err(|_|INTERNAL)?;
        output.write_all(marker.as_bytes()).map_err(|_|INTERNAL)?;
        output.sync_all().map_err(|_|INTERNAL)?;
    }
    fs::rename(&tmp,device).map_err(|_|INTERNAL)?;
    db.execute("INSERT OR REPLACE INTO cinema_link(id,path,guest,marker) VALUES(1,?1,?2,?3)",params![path,guest,marker]).map_err(|_|INTERNAL)?;
    if change.action!="share"{state.index=Index::default()}
    state.last_request=None;
    state.revision+=1;
    state.busy=root.is_some();
    state.root=root;
    state.guest=guest;
    let _=l.wake.try_send(());
    Ok(StatusCode::NO_CONTENT)
}
