//! Optional user-initiated dependency installation on Windows x64.
//! WinHTTP uses the regular Windows trust store. Only the exact binary pinned
//! in the Cloudflare release manifest is accepted. Never execute on download.
use super::*;
use sha2::{Digest,Sha256};
use std::{ffi::c_void,fs,io::Write,path::PathBuf,ptr::{null,null_mut}};
use windows_sys::{core::w,Win32::Networking::WinHttp::*};

const HASH:&str="6957105acaf646bd45a85f651057bde93738a7124dc41d6324f8abfe530a7264";
const LEN:u64=56_006_800;
const FAIL:Failure=(StatusCode::BAD_GATEWAY,"Cloudflare download failed. Check GitHub access and free space or install cloudflared from Cloudflare and restart Hostia.");
const VERIFY:Failure=(StatusCode::BAD_GATEWAY,"Cloudflare download verification failed. The helper was not installed.");

struct Handle(*mut c_void);
impl Handle {
    fn new(raw:*mut c_void)->Result<Self,Failure>{
        if raw.is_null(){Err(FAIL)}else{Ok(Self(raw))}
    }
}
impl Drop for Handle {
    fn drop(&mut self){unsafe{WinHttpCloseHandle(self.0);}}
}

fn fetch(mut dest:fs::File)->Result<(),Failure>{
    let started=Instant::now();
    // Synchronous handles are closed in reverse order. All strings have static
    // lifetime. Read buffers are writable for the exact lengths passed below.
    unsafe {
        let session=Handle::new(WinHttpOpen(w!("Hostia/2"),WINHTTP_ACCESS_TYPE_AUTOMATIC_PROXY,null(),null(),0))?;
        if WinHttpSetTimeouts(session.0,10000,15000,15000,20000)==0{return Err(FAIL)}
        let conn=Handle::new(WinHttpConnect(session.0,w!("github.com"),443,0))?;
        let request=Handle::new(WinHttpOpenRequest(conn.0,w!("GET"),
            w!("/cloudflare/cloudflared/releases/download/2026.12.2/cloudflared-windows-amd64.exe"),
            null(),null(),null(),WINHTTP_FLAG_SECURE))?;
        if WinHttpSendRequest(request.0,null(),0,null(),0,0,0)==0||WinHttpReceiveResponse(request.0,null_mut())==0{return Err(FAIL)}
        let mut status=0u32;
        let mut len=size_of::<u32>() as u32;
        if WinHttpQueryHeaders(request.0,WINHTTP_QUERY_STATUS_CODE|WINHTTP_QUERY_FLAG_NUMBER,null(),
            (&mut status as *mut u32).cast(),&mut len,null_mut())==0||status!=200{return Err(FAIL)}
        let mut buf=[0u8;65536];
        let mut hash=Sha256::new();
        let mut total=0u64;
        loop {
            let mut read=0;
            if started.elapsed()>Duration::from_secs(120)||
                WinHttpReadData(request.0,buf.as_mut_ptr().cast(),buf.len() as u32,&mut read)==0{return Err(FAIL)}
            if read==0{break}
            total+=u64::from(read);
            if total>LEN{return Err(VERIFY)}
            hash.update(&buf[..read as usize]);
            dest.write_all(&buf[..read as usize]).map_err(|_|FAIL)?;
        }
        if total!=LEN||format!("{:x}",hash.finalize())!=HASH{return Err(VERIFY)}
    }
    dest.sync_all().map_err(|_|FAIL)
}

pub fn download()->Result<(),Failure>{
    let dir=std::env::var_os("LOCALAPPDATA").map(PathBuf::from).filter(|d|d.is_absolute()).ok_or(FAIL)?.join("HostiaTools");
    fs::create_dir_all(&dir).map_err(|_|FAIL)?;
    let tmp=dir.join(format!("{}.part",pairing::random(16)));
    let file=fs::File::create_new(&tmp).map_err(|_|FAIL)?;
    let result=fetch(file).and_then(|_|{
        // Publish atomically without replacing any pre-existing installation.
        fs::hard_link(&tmp,dir.join("cloudflared.exe")).map_err(|_|FAIL)
    });
    let _=fs::remove_file(tmp);
    result
}
