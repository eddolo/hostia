//! Only indexed, owner-linked files enter the local decoder. Never pass a client path or URL.
use super::*;
use std::process::{Child,Command,Stdio};

// One decoder runs at a time. Keep its authority separate from the playback
// key, and bind it to the session that started this conversion, not a username.
pub enum Preparation {
    Ready(i64),
    Pending { waiting:bool, percent:Option<u8>, cancel_token:Option<String> },
}
struct Job {
    id:i64,
    origin:[u8;32],
    token:String,
    percent:Option<u8>,
    stopping:Option<mpsc::Sender<bool>>,
}
struct Jobs {
    active:Option<Job>,
    failed:Option<(i64,Instant)>,
    cancelled:VecDeque<(i64,Instant)>,
}
static JOBS:Mutex<Jobs>=Mutex::new(Jobs::new());
const STALE:Failure=(StatusCode::CONFLICT,"This conversion is no longer running.");
const CANCELLED:Failure=(StatusCode::GONE,"Conversion cancelled. Press Play to prepare it again.");
impl Jobs {
    const fn new()->Self{Self{active:None,failed:None,cancelled:VecDeque::new()}}
    // Old clients periodically re-POST the original movie to poll. Give them
    // time to observe the cancellation instead of starting the same job again.
    fn check_start(&mut self,id:i64,start:bool)->Result<(),Failure>{
        self.cancelled.retain(|&(other,when)|when.elapsed()<Duration::from_secs(6)&&!(start&&other==id));
        if self.cancelled.iter().any(|&(other,_)|other==id){return Err(CANCELLED)}
        Ok(())
    }
    fn request_stop(&mut self,id:i64,session:[u8;32],owner:bool,token:&str)->Result<mpsc::Receiver<bool>,Failure>{
        let job=self.active.as_mut().filter(|j|j.id==id&&j.stopping.is_none()).ok_or(STALE)?;
        if !owner&&session!=job.origin{return Err(FORBIDDEN)}
        if token!=job.token{return Err(STALE)}
        let (done,wait)=mpsc::channel();
        job.stopping=Some(done);
        Ok(wait)
    }
}
impl Job {
    fn status(&self,id:i64,session:[u8;32],owner:bool)->Result<Preparation,Failure>{
        if self.id!=id{return Ok(Preparation::Pending{waiting:true,percent:None,cancel_token:None})}
        if self.stopping.is_some(){return Err(CANCELLED)}
        let cancel_token=(owner||self.origin==session).then(||self.token.clone());
        Ok(Preparation::Pending{waiting:false,percent:self.percent,cancel_token})
    }
}

// Read only timing fields. Never forward decoder diagnostics or input metadata.
#[derive(Default)]
struct Meter { duration_us: f64, percent: Option<u8> }
impl Meter {
    fn line(&mut self, line:&str) {
        if let Some(clock)=line.strip_prefix("  Duration: ").and_then(|s|s.split_once(',').map(|v|v.0)){
            let mut parts=clock.split(':').filter_map(|s|s.parse::<f64>().ok());
            if let (Some(h),Some(m),Some(s))=(parts.next(),parts.next(),parts.next()){
                let us=(3600.*h+60.*m+s)*1e6;
                if self.duration_us==0. && us.is_finite() && us>0. {
                    self.duration_us=us;self.percent=Some(0);
                }
            }
        }else if let Some(us)=line.strip_prefix("out_time_us=").and_then(|s|s.parse::<u64>().ok()){
            if self.duration_us>0. {
                let value=(us as f64*100./self.duration_us).min(99.) as u8;
                self.percent=Some(value.max(self.percent.unwrap_or(0)));
            }
        }
    }
}
fn monitor(input:std::process::ChildStderr,id:i64) {
    use std::io::{BufRead,BufReader,Read};
    let mut reader=BufReader::new(input);
    let mut meter=Meter::default();
    let mut bytes=Vec::new();
    loop {
        bytes.clear();
        if !matches!(reader.by_ref().take(4096).read_until(b'\n',&mut bytes),Ok(n) if n>0){break}
        let old=meter.percent;
        if let Ok(line)=std::str::from_utf8(&bytes){meter.line(line.trim_end());}
        if meter.percent!=old {
            if let Ok(mut jobs)=JOBS.lock(){
                if let Some(job)=jobs.active.as_mut(){
                    if job.id==id{job.percent=meter.percent;}
                }
            }
        }
    }
}
#[test]
fn conversion_meter(){
    let mut m=Meter::default();
    m.line("  Duration: N/A, start: 0");
    m.line("out_time_us=5000000");assert_eq!(m.percent,None);
    m.line("  Duration: 00:01:40.00, start: 0");
    m.line("out_time_us=50000000");assert_eq!(m.percent,Some(50));
    m.line("out_time_us=100");assert_eq!(m.percent,Some(50));
    m.line("out_time_us=110000000");assert_eq!(m.percent,Some(99));
}
const OFF:Failure=(StatusCode::CONFLICT,"Turn on Compatible playback in Cinema → Manage video folder on the hub.");
const ERROR:Failure=(StatusCode::UNPROCESSABLE_ENTITY,"Preparation failed. Check FFmpeg with fd input, codecs and disk space on the hub.");
const LIMIT:u64=4*1024*1024*1024;

fn folder()->Result<PathBuf,Failure>{
    let l=LIBRARY.get().ok_or(UNAVAILABLE)?;
    let path=l.storage.join("cinema-cache");
    if !path.exists(){fs::create_dir(&path).map_err(|_|ERROR)?;}
    let meta=fs::symlink_metadata(&path).map_err(|_|ERROR)?;
    if !meta.is_dir()||!regular(&meta){return Err(ERROR)}
    path.canonicalize().map_err(|_|ERROR)
}
pub fn enabled()->bool{
    LIBRARY.get().is_some_and(|l|l.storage.join("cinema.compat").is_file())
}
fn files(dir:&Path)->Result<Vec<(std::time::SystemTime,u64,PathBuf)>,Failure>{
    let mut out=Vec::new();
    for item in fs::read_dir(dir).map_err(|_|ERROR)?.flatten(){
        let name=item.file_name();
        let Some((id,ext))=name.to_str().and_then(|n|n.split_once('.')) else{continue};
        if !matches!(ext,"mp4"|"partial")||id.parse::<i64>().is_err(){continue}
        if let Ok(meta)=fs::symlink_metadata(item.path()){
            if meta.is_file()&&regular(&meta){out.push((meta.modified().unwrap_or(std::time::UNIX_EPOCH),meta.len(),item.path()))}
        }
    }
    out.sort();
    Ok(out)
}
#[derive(Deserialize)]
pub struct Config{enabled:bool}
pub async fn configure(State(h):State<Shared>,headers:HeaderMap,Json(input):Json<Config>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    let l=LIBRARY.get().ok_or(UNAVAILABLE)?;
    let path=l.storage.join("cinema.compat");
    let mut jobs=JOBS.lock().map_err(|_|INTERNAL)?;
    if input.enabled{
        folder()?;
        if !enabled(){File::create_new(path).map_err(|_|ERROR)?;}
    }else{
        if enabled(){fs::remove_file(path).map_err(|_|ERROR)?;}
        for (_,_,p) in files(&folder()?)?{
            if p.extension().is_some_and(|x|x=="mp4"){fs::remove_file(p).map_err(|_|ERROR)?;}
        }
    }
    jobs.failed=None;
    Ok(StatusCode::NO_CONTENT)
}
fn input(p:&Principal,id:i64)->Result<File,Failure>{
    if !enabled(){return Err(OFF)}
    let e=entry(p,id,false)?;
    let (file,key,size)=checked(&e.path).ok_or(UNAVAILABLE)?;
    if key!=id||size!=e.size{return Err(UNAVAILABLE)}
    Ok(file)
}
fn output(id:i64)->Result<PathBuf,Failure>{Ok(folder()?.join(format!("{id}.mp4")))}
pub fn size(p:&Principal,id:i64)->Result<i64,Failure>{
    input(p,id)?;
    checked(&output(id)?).map(|(_,_,len)|len).ok_or(UNAVAILABLE)
}
pub fn read(p:&Principal,id:i64,pos:i64,len:usize)->Result<Vec<u8>,Failure>{
    input(p,id)?;
    let (mut f,_,size)=checked(&output(id)?).ok_or(UNAVAILABLE)?;
    if pos<0||pos>=size||len>drive::CHUNK{return Err(UNAVAILABLE)}
    let mut data=vec![0;len.min((size-pos) as usize)];
    f.seek(SeekFrom::Start(pos as u64)).and_then(|_|f.read_exact(&mut data)).map_err(|_|UNAVAILABLE)?;
    Ok(data)
}
// Only the worker owns the child handle. Kill and reap on every early exit,
// then join the meter before releasing the slot for another conversion.
struct Decoder {
    child:Child,
    reader:Option<std::thread::JoinHandle<()>>,
    #[cfg(windows)]
    job:Option<std::os::windows::io::OwnedHandle>,
}
#[cfg(windows)]
impl Decoder {
    fn start_in_job(&mut self)->Result<(),Failure>{
        use std::os::windows::io::{AsRawHandle,FromRawHandle,OwnedHandle};
        use windows_sys::Win32::System::JobObjects::*;
        // A package-manager shim may spawn the real encoder and keep its stderr
        // open. Bind the suspended child before any descendants can be created.
        // Stable Rust 1.91 exposes the process handle but not its main thread.
        #[link(name="ntdll")]
        unsafe extern "system" {
            fn NtResumeProcess(process:windows_sys::Win32::Foundation::HANDLE)->i32;
        }
        let mut limits=JOBOBJECT_EXTENDED_LIMIT_INFORMATION::default();
        limits.BasicLimitInformation.LimitFlags=JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE;
        unsafe{
            let raw=CreateJobObjectW(std::ptr::null(),std::ptr::null());
            if raw.is_null(){return Err(ERROR)}
            let job=OwnedHandle::from_raw_handle(raw);
            let process=self.child.as_raw_handle();
            if SetInformationJobObject(raw,JobObjectExtendedLimitInformation,
                    (&limits as *const JOBOBJECT_EXTENDED_LIMIT_INFORMATION).cast(),size_of_val(&limits) as u32)==0
                ||AssignProcessToJobObject(raw,process)==0{return Err(ERROR)}
            self.job=Some(job);
            if NtResumeProcess(process)<0{return Err(ERROR)}
        }
        Ok(())
    }
}
impl Drop for Decoder {
    fn drop(&mut self){
        #[cfg(windows)]
        drop(self.job.take());
        if !matches!(self.child.try_wait(),Ok(Some(_))){
            let _=self.child.kill();
            let _=self.child.wait();
        }
        if let Some(reader)=self.reader.take(){let _=reader.join();}
    }
}
fn check_running(id:i64)->Result<(),Failure>{
    let jobs=JOBS.lock().map_err(|_|INTERNAL)?;
    if jobs.active.as_ref().is_some_and(|j|j.id==id&&j.stopping.is_none()){Ok(())}else{Err(CANCELLED)}
}
fn convert(p:&Principal,id:i64,temp:&Path)->Result<(),Failure>{
    check_running(id)?;
    let dir=folder()?;
    let mut used=0u64;
    for (_,bytes,path) in files(&dir)?.into_iter().rev(){
        if path.extension().is_some_and(|s|s=="partial")||used.saturating_add(bytes)>LIMIT{
            check_running(id)?;
            fs::remove_file(path).map_err(|_|ERROR)?;
        }else{used+=bytes}
    }
    let mut cmd=Command::new("ffmpeg");
    #[cfg(windows)]{
        use std::os::windows::process::CommandExt;
        use windows_sys::Win32::System::Threading::{CREATE_NO_WINDOW,CREATE_SUSPENDED};
        cmd.creation_flags(CREATE_NO_WINDOW|CREATE_SUSPENDED);
    }
    check_running(id)?;
    let child=cmd.current_dir(&dir).stdin(Stdio::from(input(p,id)?)).stdout(Stdio::null()).stderr(Stdio::piped())
        .args(["-nostdin","-hide_banner","-loglevel","info","-nostats","-progress","pipe:2","-n","-protocol_whitelist","fd",
            "-format_whitelist","avi,matroska,webm,mov,mp4,m4a,3gp,3g2,mj2,mpeg,mpegts,flv,asf,ogg",
            "-threads","3","-i","fd:","-map","0:V:0","-map","0:a:0?","-map","0:a:1?","-map","0:a:2?","-map","0:a:3?",
            "-map_metadata","-1","-map_chapters","-1","-vf","scale=w='min(1920,iw)':h='min(1080,ih)':force_original_aspect_ratio=decrease:force_divisible_by=2",
            "-c:v","libx264","-preset","veryfast","-threads","4","-crf","19","-pix_fmt","yuv420p",
            "-maxrate","6M","-bufsize","12M","-c:a","aac","-ac","2","-ar","48000","-b:a","160k",
            "-movflags","+faststart","-f","mp4"]).arg(temp).spawn().map_err(|_|ERROR)?;
    let mut decoder=Decoder{child,reader:None,#[cfg(windows)] job:None};
    #[cfg(windows)]
    decoder.start_in_job()?;
    let pipe=decoder.child.stderr.take().ok_or(ERROR)?;
    decoder.reader=Some(std::thread::Builder::new().spawn(move||monitor(pipe,id)).map_err(|_|ERROR)?);
    let start=Instant::now();
    loop{
        check_running(id)?;
        if start.elapsed()>Duration::from_secs(7200)||!enabled()||entry(p,id,false).is_err()||
           fs::metadata(temp).is_ok_and(|m|m.len()>LIMIT){
            return Err(ERROR)
        }
        match decoder.child.try_wait(){
            Ok(Some(code)) if code.success()=>return Ok(()),
            Ok(None)=>std::thread::sleep(Duration::from_millis(200)),
            _=>return Err(ERROR)
        }
    }
}
fn publish(p:&Principal,id:i64,temp:&Path)->Result<(),Failure>{
    input(p,id)?;
    if !checked(temp).is_some_and(|(_,_,n)|n>0&&n<=LIMIT as i64){return Err(ERROR)}
    fs::rename(temp,output(id)?).map_err(|_|ERROR)
}
fn finish(jobs:&mut Jobs,temp:&Path,publish:impl FnOnce()->Result<(),Failure>){
    let Some(job)=jobs.active.take() else{return};
    if let Some(done)=job.stopping{
        let clean=match fs::remove_file(temp){
            Ok(())=>true,
            Err(error)=>error.kind()==std::io::ErrorKind::NotFound,
        };
        jobs.cancelled.push_back((job.id,Instant::now()));
        // A cancelled job is not a decoder failure. An explicit Play can retry immediately.
        let _=done.send(clean);
    }else if publish().is_err(){
        let _=fs::remove_file(temp);
        jobs.failed=Some((job.id,Instant::now()));
    }
}
pub fn cancel(p:&Principal,id:i64,session:[u8;32],token:&str)->Result<(),Failure>{
    // Check the current library grant even if the caller still has an old handle.
    entry(p,id,false)?;
    let wait=JOBS.lock().map_err(|_|INTERNAL)?.request_stop(id,session,!p.remote&&p.role=="owner",token)?;
    // Never hold the state mutex while waiting for the worker to release its files.
    match wait.recv_timeout(Duration::from_secs(5)){
        Ok(true)=>Ok(()),
        Ok(false)=>Err((StatusCode::INTERNAL_SERVER_ERROR,"Conversion stopped but the partial file could not be removed.")),
        Err(_)=>Err((StatusCode::SERVICE_UNAVAILABLE,"Could not confirm that the conversion stopped.")),
    }
}
pub fn prepare(p:Principal,id:i64,session:[u8;32],start:bool)->Result<Preparation,Failure>{
    let mut jobs=JOBS.lock().map_err(|_|INTERNAL)?;
    input(&p,id)?;
    if let Ok(bytes)=size(&p,id){return Ok(Preparation::Ready(bytes))}
    jobs.check_start(id,start)?;
    let owner=!p.remote&&p.role=="owner";
    if let Some(job)=&jobs.active{return job.status(id,session,owner)}
    if jobs.failed.is_some_and(|(i,t)|i==id&&t.elapsed()<Duration::from_secs(60)){return Err(ERROR)}
    let temp=folder()?.join(format!("{id}.partial"));
    let job=Job{id,origin:session,token:pairing::random(32),percent:None,stopping:None};
    let status=job.status(id,session,owner)?;
    // The worker first takes JOBS, so it cannot run before its own slot is set.
    std::thread::Builder::new().spawn(move||{
        let result=convert(&p,id,&temp);
        // Publishing and accepting a cancellation are mutually exclusive.
        if let Ok(mut jobs)=JOBS.lock(){
            finish(&mut jobs,&temp,||result.and_then(|_|publish(&p,id,&temp)));
        }
    }).map_err(|_|ERROR)?;
    jobs.active=Some(job);
    Ok(status)
}

#[cfg(test)]
mod cancellation {
    use super::*;
    fn job()->Job{
        Job{id:7,origin:[1;32],token:pairing::random(32),percent:Some(62),stopping:None}
    }
    #[test]
    fn only_origin_or_local_owner_can_stop_the_matching_job(){
        let mut jobs=Jobs::new();
        let active=job();
        let token=active.token.clone();
        assert!(matches!(active.status(7,[1;32],false),Ok(Preparation::Pending{cancel_token:Some(ref t),..}) if t==&token));
        assert!(matches!(active.status(7,[2;32],true),Ok(Preparation::Pending{cancel_token:Some(ref t),..}) if t==&token));
        assert!(matches!(active.status(7,[2;32],false),Ok(Preparation::Pending{cancel_token:None,percent:Some(62),..})));
        assert!(matches!(active.status(8,[1;32],true),Ok(Preparation::Pending{waiting:true,cancel_token:None,percent:None})));
        jobs.active=Some(active);
        assert!(matches!(jobs.request_stop(7,[2;32],false,&token),Err(FORBIDDEN)));
        assert!(matches!(jobs.request_stop(8,[1;32],true,&token),Err(STALE)));
        assert!(matches!(jobs.request_stop(7,[1;32],false,""),Err(STALE)));
        let _wait=jobs.request_stop(7,[2;32],true,&token).unwrap();
        assert!(matches!(jobs.request_stop(7,[1;32],false,&token),Err(STALE)));
        assert!(matches!(jobs.active.as_ref().unwrap().status(7,[1;32],false),Err(CANCELLED)));
    }
    #[test]
    fn stop_prevents_publish_cleans_partial_and_suppresses_late_polls(){
        let dir=std::env::temp_dir().join(format!("hostia-cancel-{}",pairing::random(16)));
        fs::create_dir(&dir).unwrap();
        let temp=dir.join("7.partial");
        let other=dir.join("8.mp4");
        fs::write(&temp,b"temporary").unwrap();
        fs::write(&other,b"cached").unwrap();
        let mut jobs=Jobs::new();
        let active=job();
        let token=active.token.clone();
        jobs.active=Some(active);
        let wait=jobs.request_stop(7,[1;32],false,&token).unwrap();
        finish(&mut jobs,&temp,||panic!("A cancelled job must not publish"));
        assert!(wait.try_recv().unwrap());
        assert!(!temp.exists()&&jobs.failed.is_none());
        assert_eq!(fs::read(&other).unwrap(),b"cached");
        assert_eq!(jobs.check_start(7,false),Err(CANCELLED));
        assert_eq!(jobs.check_start(8,false),Ok(()));
        assert_eq!(jobs.check_start(7,true),Ok(()));
        jobs.active=Some(job());
        assert!(matches!(jobs.request_stop(7,[1;32],false,&token),Err(STALE)));
        let fresh=jobs.active.as_ref().unwrap().token.clone();
        finish(&mut jobs,&temp,||Ok(()));
        assert!(matches!(jobs.request_stop(7,[1;32],true,&fresh),Err(STALE)));
        fs::remove_file(other).unwrap();
        fs::remove_dir(dir).unwrap();
    }
}
