//! Only indexed, owner-linked files enter the local decoder. Never pass a client path or URL.
use super::*;
use std::process::{Command,Stdio};
static JOB:Mutex<Option<(i64,Option<u8>)>>=Mutex::new(None);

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
            if let Ok(mut slot)=JOB.lock(){
                if let Some((active,percent))=slot.as_mut(){
                    if *active==id{*percent=meter.percent;}
                }
            }
        }
    }
}
pub fn progress(id:i64)->(bool,Option<u8>){
    match JOB.lock().ok().and_then(|v|*v){
        Some((active,percent)) if active==id=>(false,percent),
        Some(_)=>(true,None),
        None=>(false,None)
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
static FAILED:Mutex<Option<(i64,Instant)>>=Mutex::new(None);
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
    let _guard=JOB.lock().map_err(|_|INTERNAL)?;
    if input.enabled{
        folder()?;
        if !enabled(){File::create_new(path).map_err(|_|ERROR)?;}
    }else{
        if enabled(){fs::remove_file(path).map_err(|_|ERROR)?;}
        for (_,_,p) in files(&folder()?)?{
            if p.extension().is_some_and(|x|x=="mp4"){fs::remove_file(p).map_err(|_|ERROR)?;}
        }
    }
    *FAILED.lock().map_err(|_|INTERNAL)?=None;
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
fn convert(p:&Principal,id:i64,temp:&Path)->Result<(),Failure>{
    let dir=folder()?;
    let mut used=0u64;
    for (_,bytes,path) in files(&dir)?.into_iter().rev(){
        if path.extension().is_some_and(|s|s=="partial")||used.saturating_add(bytes)>LIMIT{
            fs::remove_file(path).map_err(|_|ERROR)?;
        }else{used+=bytes}
    }
    let mut cmd=Command::new("ffmpeg");
    #[cfg(windows)]{
        use std::os::windows::process::CommandExt;
        cmd.creation_flags(0x08000000);
    }
    let mut child=cmd.current_dir(&dir).stdin(Stdio::from(input(p,id)?)).stdout(Stdio::null()).stderr(Stdio::piped())
        .args(["-nostdin","-hide_banner","-loglevel","info","-nostats","-progress","pipe:2","-n","-protocol_whitelist","fd",
            "-format_whitelist","avi,matroska,webm,mov,mp4,m4a,3gp,3g2,mj2,mpeg,mpegts,flv,asf,ogg",
            "-threads","3","-i","fd:","-map","0:V:0","-map","0:a:0?","-map","0:a:1?","-map","0:a:2?","-map","0:a:3?",
            "-map_metadata","-1","-map_chapters","-1","-vf","scale=w='min(1920,iw)':h='min(1080,ih)':force_original_aspect_ratio=decrease:force_divisible_by=2",
            "-c:v","libx264","-preset","veryfast","-threads","4","-crf","19","-pix_fmt","yuv420p",
            "-maxrate","6M","-bufsize","12M","-c:a","aac","-ac","2","-ar","48000","-b:a","160k",
            "-movflags","+faststart","-f","mp4"]).arg(temp).spawn().map_err(|_|ERROR)?;
    let pipe=child.stderr.take().ok_or(ERROR)?;
    let reader=std::thread::spawn(move||monitor(pipe,id));
    let start=Instant::now();
    loop{
        if start.elapsed()>Duration::from_secs(7200)||!enabled()||entry(p,id,false).is_err()||
           fs::metadata(temp).is_ok_and(|m|m.len()>LIMIT){
            let _=child.kill();let _=child.wait();return Err(ERROR)
        }
        match child.try_wait(){
            Ok(Some(code)) if code.success()=>break,
            Ok(None)=>std::thread::sleep(Duration::from_millis(500)),
            _=>return Err(ERROR)
        }
    }
    let _=reader.join();
    let _guard=JOB.lock().map_err(|_|INTERNAL)?;
    input(p,id)?;
    if !checked(temp).is_some_and(|(_,_,n)|n>0&&n<=LIMIT as i64){return Err(ERROR)}
    fs::rename(temp,output(id)?).map_err(|_|ERROR)
}
pub fn prepare(p:Principal,id:i64)->Result<Option<i64>,Failure>{
    let mut job=JOB.lock().map_err(|_|INTERNAL)?;
    input(&p,id)?;
    if let Ok(bytes)=size(&p,id){return Ok(Some(bytes))}
    if job.is_some(){return Ok(None)}
    if FAILED.lock().map_err(|_|INTERNAL)?.is_some_and(|(i,t)|i==id&&t.elapsed()<Duration::from_secs(60)){return Err(ERROR)}
    let temp=folder()?.join(format!("{id}.partial"));
    *job=Some((id,None));
    std::thread::spawn(move||{
        if convert(&p,id,&temp).is_err(){
            let _=fs::remove_file(temp);
            if let Ok(mut last)=FAILED.lock(){*last=Some((id,Instant::now()))}
        }
        if let Ok(mut job)=JOB.lock(){*job=None}
    });
    Ok(None)
}
