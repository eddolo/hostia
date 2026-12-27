//! Local owner telemetry. No playback URLs, titles, addresses or account identifiers.
use super::*;
use std::path::Path;
use std::sync::atomic::{AtomicU64, AtomicUsize, Ordering::Relaxed};

#[derive(Default)]
struct Transfers {
    active: AtomicUsize,
    bytes: AtomicU64,
}
static VIDEO: Transfers = Transfers::new();
static MUSIC: Transfers = Transfers::new();

pub struct Transfer(&'static Transfers);
impl Transfers {
    const fn new() -> Self {
        Self { active: AtomicUsize::new(0), bytes: AtomicU64::new(0) }
    }
    fn begin(&'static self) -> Transfer {
        self.active.fetch_add(1, Relaxed);
        Transfer(self)
    }
}

pub fn begin(audio: bool) -> Transfer {
    if audio { MUSIC.begin() } else { VIDEO.begin() }
}

impl Transfer {
    pub fn record(&self, bytes: usize) {
        self.0.bytes.fetch_add(bytes as u64, Relaxed);
    }
}

impl Drop for Transfer {
    fn drop(&mut self) {
        self.0.active.fetch_sub(1, Relaxed);
    }
}

#[derive(Serialize)]
pub struct Metrics {
    uptime_ms: u64,
    cpu_us: Option<u64>,
    memory_bytes: Option<u64>,
    peak_memory: bool,
    free_bytes: Option<u64>,
    video: usize,
    music: usize,
    video_bytes: u64,
    music_bytes: u64,
}

pub async fn report(State(h): State<Shared>, headers: HeaderMap) -> Result<Json<Metrics>, Failure> {
    owner(&h, &headers)?;
    let hub=h.clone();
    let values=tokio::task::spawn_blocking(move || {
        let path=hub.db.lock().ok().and_then(|db|db.path().map(std::path::PathBuf::from));
        let free_bytes=path.as_deref().and_then(Path::parent).and_then(available);
        let (cpu_us,memory_bytes)=process();
        Metrics {
            uptime_ms:hub.started.elapsed().as_millis() as u64,
            cpu_us, memory_bytes, free_bytes,
            peak_memory: cfg!(target_os="macos"),
            video:VIDEO.active.load(Relaxed), music:MUSIC.active.load(Relaxed),
            video_bytes:VIDEO.bytes.load(Relaxed), music_bytes:MUSIC.bytes.load(Relaxed),
        }
    }).await.map_err(|_|INTERNAL)?;
    owner(&h,&headers)?;
    Ok(Json(values))
}

#[cfg(windows)]
fn available(dir:&Path)->Option<u64>{
    use std::os::windows::ffi::OsStrExt;
    use windows_sys::Win32::Storage::FileSystem::GetDiskFreeSpaceExW;
    let path:Vec<_>=dir.as_os_str().encode_wide().chain([0]).collect();
    let mut free=0;
    // The path is NUL-terminated, free is writable and both unused outputs are optional.
    let ok=unsafe{GetDiskFreeSpaceExW(path.as_ptr(),&mut free,std::ptr::null_mut(),std::ptr::null_mut())};
    (ok!=0).then_some(free)
}

#[cfg(windows)]
fn process()->(Option<u64>,Option<u64>){
    use windows_sys::Win32::{Foundation::FILETIME,System::{Threading::*,ProcessStatus::*}};
    fn ticks(t:FILETIME)->u64{(u64::from(t.dwHighDateTime)<<32)|u64::from(t.dwLowDateTime)}
    let [mut created,mut exit,mut kernel,mut user]=[FILETIME::default();4];
    let mut counters=PROCESS_MEMORY_COUNTERS::default();
    let size=std::mem::size_of_val(&counters) as u32;
    counters.cb=size;
    // Both APIs accept the current process pseudo-handle and initialized output buffers.
    unsafe{
        let handle=GetCurrentProcess();
        let cpu=GetProcessTimes(handle,&mut created,&mut exit,&mut kernel,&mut user);
        let mem=GetProcessMemoryInfo(handle,&mut counters,size);
        ((cpu!=0).then(||(ticks(kernel)+ticks(user))/10),(mem!=0).then_some(counters.WorkingSetSize as u64))
    }
}

#[cfg(unix)]
fn available(dir:&Path)->Option<u64>{
    use std::os::unix::ffi::OsStrExt;
    let path=std::ffi::CString::new(dir.as_os_str().as_bytes()).ok()?;
    let mut out=std::mem::MaybeUninit::uninit();
    // statvfs initializes the structure only on success.
    let info=unsafe{
        if libc::statvfs(path.as_ptr(),out.as_mut_ptr())!=0{return None}
        out.assume_init()
    };
    (info.f_bavail as u64).checked_mul(info.f_frsize as u64)
}

#[cfg(unix)]
fn process()->(Option<u64>,Option<u64>){
    let mut out=std::mem::MaybeUninit::uninit();
    // RUSAGE_SELF aggregates CPU time for all hub threads.
    let usage=unsafe{
        if libc::getrusage(libc::RUSAGE_SELF,out.as_mut_ptr())!=0{return (None,None)}
        out.assume_init()
    };
    let micros=|t:libc::timeval|t.tv_sec as u64*1_000_000+t.tv_usec as u64;
    #[cfg(target_os="macos")]
    let memory=u64::try_from(usage.ru_maxrss).ok();
    #[cfg(not(target_os="macos"))]
    let memory=std::fs::read_to_string("/proc/self/status").ok().and_then(|s|{
        s.lines().find_map(|line|line.strip_prefix("VmRSS:"))?.split_whitespace().next()?.parse::<u64>().ok()?.checked_mul(1024)
    });
    (Some(micros(usage.ru_utime)+micros(usage.ru_stime)),memory)
}

#[cfg(test)]
#[test]
fn transfer_lifetime(){
    static TEST: Transfers = Transfers::new();
    let a=TEST.begin();
    {
        let b=TEST.begin();
        a.record(5);
        b.record(9);
        assert_eq!(TEST.active.load(Relaxed),2);
    }
    assert_eq!(TEST.active.load(Relaxed),1);
    drop(a);
    assert_eq!(TEST.active.load(Relaxed),0);
    assert_eq!(TEST.bytes.load(Relaxed),14);
}
