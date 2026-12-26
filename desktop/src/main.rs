#![windows_subsystem = "windows"]
#[path="../../src/beacon.rs"]
mod beacon;
mod nearby;
use std::{fs::OpenOptions,io::Write,time::SystemTime};
fn log(event:&str) {
    if let Some(root)=std::env::var_os("LOCALAPPDATA"){
        let dir=std::path::PathBuf::from(root).join("Hostia");
        let _=std::fs::create_dir_all(&dir);
        if let Ok(mut f)=OpenOptions::new().create(true).append(true).open(dir.join("desktop.log")){
            let _=writeln!(f,"{:?} {}",SystemTime::now(),event);
        }
    }
}
fn main(){
    std::panic::set_hook(Box::new(|info|{
        log(&format!("Desktop panic at {:?}",info.location()));
    }));
    log("Desktop started");
    tauri::Builder::default()
        .manage(nearby::Recent::default())
        .invoke_handler(tauri::generate_handler![nearby::nearby_hubs,nearby::open_nearby,nearby::open_bookmark,nearby::download_windows])
        .on_window_event(|window,event|{
            if let tauri::WindowEvent::CloseRequested{api,..}=event{
                use windows_sys::Win32::UI::WindowsAndMessaging::{MessageBoxW,MB_YESNO,MB_ICONQUESTION,MB_DEFBUTTON2,IDYES};
                let message:Vec<u16>="Close the dashboard? This leaves the hub running.\0".encode_utf16().collect();
                let title:Vec<u16>="Hostia\0".encode_utf16().collect();
                let parent=window.hwnd().map(|hwnd|hwnd.0).unwrap_or_default();
                // MessageBoxW is synchronous. Both strings live until the dialog closes.
                let answer=unsafe{MessageBoxW(parent,message.as_ptr(),title.as_ptr(),MB_YESNO|MB_ICONQUESTION|MB_DEFBUTTON2)};
                if answer!=IDYES{api.prevent_close()}else{log("Close confirmed")}
            }
        })
        .run(tauri::generate_context!()).expect("Desktop failed");
    log("Desktop exited");
}
