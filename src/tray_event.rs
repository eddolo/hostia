// Per installation, per Windows logon session. No network shutdown endpoint.
use std::{hash::{Hash,Hasher,DefaultHasher},os::windows::io::{FromRawHandle,OwnedHandle,AsRawHandle}};
use windows_sys::Win32::{System::Threading::*,Foundation::*};
fn name(action:&str)->Option<Vec<u16>>{
    let path=std::env::current_exe().ok()?;
    let mut hash=DefaultHasher::new();
    path.parent()?.canonicalize().ok()?.to_string_lossy().to_lowercase().hash(&mut hash);
    Some(format!("Local\\Hostia-{}-{:x}\0",action,hash.finish()).encode_utf16().collect())
}
pub fn listen(action:&str)->Option<OwnedHandle>{
    unsafe{
        let event=CreateEventW(std::ptr::null(),0,0,name(action)?.as_ptr());
        if event.is_null(){return None}
        let existing=GetLastError()==ERROR_ALREADY_EXISTS;
        let handle=OwnedHandle::from_raw_handle(event);
        (!existing).then_some(handle)
    }
}
pub fn triggered(event:&OwnedHandle,timeout:u32)->bool{
    unsafe{WaitForSingleObject(event.as_raw_handle(),timeout)==WAIT_OBJECT_0}
}
#[allow(dead_code)]
pub fn signal(action:&str)->bool{
    let Some(name)=name(action) else{return false};
    unsafe{
        let event=OpenEventW(EVENT_MODIFY_STATE,0,name.as_ptr());
        if event.is_null(){return false}
        let handle=OwnedHandle::from_raw_handle(event);
        SetEvent(handle.as_raw_handle())!=0
    }
}
