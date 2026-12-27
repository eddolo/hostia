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
#[path="../../src/tray_event.rs"]
mod tray_event;
use std::sync::Mutex;
use tauri::{Manager,ipc::Channel,menu::{Menu,MenuItem},tray::{TrayIconBuilder,TrayIconEvent,MouseButton,MouseButtonState}};
fn show(app:&tauri::AppHandle,max:bool){
    if let Some(w)=app.get_webview_window("main"){
        let _=w.show();
        let _=w.unminimize();
        if max{let _=w.maximize();}
        let _=w.set_focus();
    }
}
// The tray only reports the requested direction to the dashboard that set its label.
// Authentication, listener identity and the actual request stay in the dashboard.
struct SharingTray {
    item:MenuItem<tauri::Wry>,
    intent:Mutex<Option<(bool,Channel<bool>)>>,
}
#[tauri::command]
fn sharing_tray(window:tauri::WebviewWindow,state:tauri::State<'_,SharingTray>,mode:String,intent:Channel<bool>,show:bool)->Result<(),String>{
    let url=window.url().map_err(|_|"Unavailable dashboard")?;
    if window.label()!="main"||url.origin().ascii_serialization()!="http://tauri.localhost"{
        return Err("Local dashboard required".into())
    }
    let (text,enabled,target)=match mode.as_str(){
        "pause"=>("Pause sharing",true,Some(true)),
        "resume"=>("Resume sharing",true,Some(false)),
        "signin"=>("Sign in to manage sharing…",true,None),
        "owner"=>("Sharing · owner only",false,None),
        "off"=>("Sharing off",false,None),
        "busy"=>("Updating sharing…",false,None),
        "unavailable"=>("Sharing unavailable",false,None),
        _=>return Err("Invalid sharing state".into())
    };
    *state.intent.lock().map_err(|_|"Tray unavailable")?=None;
    state.item.set_text(text).map_err(|_|"Tray unavailable")?;
    state.item.set_enabled(enabled).map_err(|_|"Tray unavailable")?;
    *state.intent.lock().map_err(|_|"Tray unavailable")?=target.map(|paused|(paused,intent));
    if show{crate::show(window.app_handle(),false)}
    Ok(())
}
fn sharing_action(app:&tauri::AppHandle){
    let action=app.try_state::<SharingTray>().and_then(|s|s.intent.lock().ok()?.clone());
    if let Some((paused,channel))=action{
        if channel.send(paused).is_ok(){return}
        log("Sharing control unavailable. Opening dashboard");
    }
    show(app,false)
}
fn install_tray(app:&tauri::App)->tauri::Result<()>{
    let item=|id:&str,title:&str|MenuItem::with_id(app,id,title,true,None::<&str>);
    let open=item("open","Open dashboard")?;
    let full=item("full","Maximise dashboard")?;
    let quit=item("quit","Exit dashboard only")?;
    let sharing=item("sharing","Sharing unavailable")?;
    sharing.set_enabled(false)?;
    let stop=item("stop","Stop hub and exit…")?;
    let menu=Menu::with_items(app,&[&open,&full,&quit,&sharing,&stop])?;
    let Some(icon)=app.default_window_icon() else{return Ok(())};
    if let Some(window)=app.get_webview_window("main"){window.set_icon(icon.clone())?;}
    TrayIconBuilder::with_id("hostia").icon(icon.clone()).tooltip("Hostia dashboard")
        .menu(&menu).show_menu_on_left_click(false)
        .on_tray_icon_event(|tray,event|{
            if matches!(event,TrayIconEvent::Click{button:MouseButton::Left,button_state:MouseButtonState::Up,..}){
                show(tray.app_handle(),false)
            }
        }).on_menu_event(|app,event|match event.id().as_ref(){
            "open"=>show(app,false),
            "full"=>show(app,true),
            "quit"=>app.exit(0),
            "sharing"=>sharing_action(app),
            "stop"=>{
                use windows_sys::Win32::UI::WindowsAndMessaging::*;
                show(app,false);
                let hwnd=app.get_webview_window("main").and_then(|w|w.hwnd().ok()).map(|h|h.0).unwrap_or_default();
                let ask=|msg:&str,style:u32|{
                    let text:Vec<u16>=msg.encode_utf16().chain([0]).collect();
                    unsafe{MessageBoxW(hwnd,text.as_ptr(),windows_sys::w!("Hostia"),style)}
                };
                if ask("Stop this hub and exit? Everyone will disconnect. Wait for transfers to finish first. The hub will wait for any backup or check to finish.",MB_YESNO|MB_ICONQUESTION|MB_DEFBUTTON2)==IDYES{
                    if tray_event::signal("stop"){app.exit(0)}
                    else{ask("No matching hub responded. If it is running, press Ctrl+C in its console.",MB_OK|MB_ICONWARNING);}
                }
            }
            _=>{}
        }).build(app)?;
    app.manage(SharingTray{item:sharing,intent:Mutex::new(None)});
    if let Some(event)=tray_event::listen("open"){
        let handle=app.handle().clone();
        std::thread::spawn(move||while tray_event::triggered(&event,u32::MAX){show(&handle,false)});
    }
    Ok(())
}
fn main(){
    if tray_event::signal("open"){return}
    std::panic::set_hook(Box::new(|info|{
        log(&format!("Desktop panic at {:?}",info.location()));
    }));
    log("Desktop started");
    tauri::Builder::default()
        .manage(nearby::Recent::default())
        .invoke_handler(tauri::generate_handler![nearby::nearby_hubs,nearby::open_nearby,nearby::open_bookmark,nearby::download_windows,nearby::open_startup_settings,sharing_tray])
        .setup(|app|{
            if let Err(e)=install_tray(app){log(&format!("Tray unavailable: {e}"))}
            Ok(())
        })
        .on_window_event(|window,event|{
            if let tauri::WindowEvent::CloseRequested{api,..}=event{
                if window.app_handle().tray_by_id("hostia").is_some() && window.hide().is_ok(){
                    api.prevent_close();
                }
            }
        })
        .run(tauri::generate_context!()).expect("Desktop failed");
    log("Desktop exited");
}
