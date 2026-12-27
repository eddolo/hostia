use crate::beacon::{GROUP,PORT,PREFIX,valid_name};
use socket2::{Domain,Socket,Type};
use std::{collections::BTreeMap,net::{Ipv4Addr,SocketAddr,SocketAddrV4,UdpSocket},sync::Mutex,time::{Duration,Instant}};
use tauri::State;
use if_addrs::{IfAddr,Ifv4Addr};

#[derive(Default)]
pub struct Recent(Mutex<Option<(Instant,Vec<Ipv4Addr>)>>);
#[derive(serde::Serialize)]
pub struct Found {name:String,ip:Ipv4Addr}
fn eligible(a:Ipv4Addr,b:Ipv4Addr,mask:Ipv4Addr)->bool{
    let bits=u32::from(mask);
    a.is_private() && b.is_private() && a!=b && bits!=0 &&
    u32::from(a)&bits==u32::from(b)&bits &&
    (bits.count_ones()>=31 || !matches!(u32::from(b)&!bits,0) && u32::from(b)&!bits!=!bits)
}
fn packet(bytes:&[u8])->Option<String>{
    let name=std::str::from_utf8(bytes).ok()?.strip_prefix(PREFIX)?;
    valid_name(name).then(||name.trim().to_string())
}
fn adapters()->Vec<Ifv4Addr>{
    if_addrs::get_if_addrs().unwrap_or_default().into_iter().filter_map(|i|match i.addr{
        IfAddr::V4(a) if a.ip.is_private() && !a.netmask.is_unspecified()=>Some(a),
        _=>None
    }).collect()
}
fn can_open(ip:Ipv4Addr,nets:&[Ifv4Addr])->bool{
    !nets.iter().any(|a|a.ip==ip)&&nets.iter().any(|a|eligible(a.ip,ip,a.netmask))
}
fn listen()->Result<Vec<Found>,String>{
    let nets=adapters();
    if nets.is_empty(){return Err("Connect to a private IPv4 network first.".into())}
    let err=|_:std::io::Error|"Could not listen on UDP 47833. Use the address or QR code from the owner.".to_string();
    let socket=Socket::new(Domain::IPV4,Type::DGRAM,None).map_err(err)?;
    socket.set_reuse_address(true).map_err(err)?;
    socket.bind(&SocketAddrV4::new(Ipv4Addr::UNSPECIFIED,PORT).into()).map_err(err)?;
    let socket:UdpSocket=socket.into();
    let joined:Vec<_>=nets.iter().filter(|a|socket.join_multicast_v4(&GROUP,&a.ip).is_ok()).collect();
    if joined.is_empty(){return Err("No adapter could receive local announcements.".into())}
    socket.set_read_timeout(Some(Duration::from_millis(240))).map_err(err)?;
    collect(&socket,&nets,Duration::from_secs(4))
}
fn collect(socket:&UdpSocket,nets:&[Ifv4Addr],duration:Duration)->Result<Vec<Found>,String>{
    let mut found=BTreeMap::new();
    let start=Instant::now();
    let mut buf=[0u8;512];
    while start.elapsed()<duration&&found.len()<64{
        match socket.recv_from(&mut buf){
            Ok((size,SocketAddr::V4(from)))=>{
                let ip=*from.ip();
                let accept=can_open(ip,nets);
                #[cfg(test)]
                let accept=accept || (nets.is_empty() && ip.is_loopback());
                if !accept{continue}
                if let Some(name)=packet(&buf[..size]){found.entry(ip).or_insert(name);}
            },
            Ok(_)=>continue,
            Err(e) if e.raw_os_error()==Some(10040)=>continue,
            Err(e) if matches!(e.kind(),std::io::ErrorKind::TimedOut|std::io::ErrorKind::WouldBlock|std::io::ErrorKind::Interrupted)=>continue,
            Err(_)=>return Err("Could not receive announcements. Try again.".into())
        }
    }
    Ok(found.into_iter().map(|(ip,name)|Found{ip,name}).collect())
}
#[tauri::command]
pub async fn nearby_hubs(state:State<'_,Recent>)->Result<Vec<Found>,String>{
    let hubs=tauri::async_runtime::spawn_blocking(listen).await.map_err(|_|"Listening stopped.")??;
    *state.0.lock().map_err(|_|"Restart the desktop app.")?=Some((Instant::now(),hubs.iter().map(|v|v.ip).collect()));
    Ok(hubs)
}
#[tauri::command]
pub fn open_nearby(ip:Ipv4Addr,state:State<'_,Recent>)->Result<(),String>{
    let recent=state.0.lock().map_err(|_|"Restart the desktop app.")?;
    if !recent.as_ref().is_some_and(|(at,ips)|at.elapsed()<Duration::from_secs(60)&&ips.contains(&ip))||!can_open(ip,&adapters()){
        return Err("This result expired or the network changed. Listen again.".into())
    }
    // Never accept a URL, port, command or path from an announcement or renderer.
    let url:Vec<u16>=format!("https://{ip}:47832/\0").encode_utf16().collect();
    launch(&url)
}

#[tauri::command]
pub fn open_bookmark(ip:std::net::IpAddr,port:u16)->Result<(),String>{
    use windows_sys::Win32::UI::WindowsAndMessaging::{MessageBoxW,MB_YESNO,MB_ICONQUESTION,MB_DEFBUTTON2,IDYES};
    if !matches!(port,47832|47834)||ip.is_unspecified()||ip.is_multicast(){
        return Err("Invalid hub address.".into())
    }
    let dest=std::net::SocketAddr::new(ip,port);
    let title:Vec<u16>="Hostia · Open hub\0".encode_utf16().collect();
    let prompt:Vec<u16>=format!("Open https://{dest}/ in your browser?\nOnly continue if you trust this address.\0").encode_utf16().collect();
    // Keep the display and launch strings derived from the same typed socket address.
    if unsafe{MessageBoxW(std::ptr::null_mut(),prompt.as_ptr(),title.as_ptr(),MB_YESNO|MB_ICONQUESTION|MB_DEFBUTTON2)}!=IDYES{return Ok(())}
    launch(&format!("https://{dest}/\0").encode_utf16().collect::<Vec<_>>())
}
// The renderer supplies only three numeric components. No arbitrary URL or file path.
fn windows_package(version:&str,setup:bool)->Result<String,String>{
    if version.split('.').count()!=3 || !version.split('.').all(|n|
        (1..=5).contains(&n.len()) && (n=="0" || !n.starts_with('0')) && n.bytes().all(|b|b.is_ascii_digit())){
        return Err("Invalid release version.".into())
    }
    let suffix=if setup{"Setup.exe"}else{"Windows.zip"};
    Ok(format!("https://github.com/eddolo/hostia/releases/download/v{version}/Hostia-{version}-{suffix}"))
}

#[tauri::command]
pub fn open_startup_settings()->Result<(),String>{
    launch(&"ms-settings:startupapps\0".encode_utf16().collect::<Vec<_>>())
        .map_err(|_|"Open Windows Settings, then Apps → Startup.".to_owned())
}

#[tauri::command]
pub fn download_windows(version:String,setup:bool)->Result<(),String>{
    let url=windows_package(&version,setup)?;
    launch(&format!("{url}\0").encode_utf16().collect::<Vec<_>>())
}

#[test]
fn windows_update_destination(){
    assert_eq!(windows_package("1.1.0",true).unwrap(),"https://github.com/eddolo/hostia/releases/download/v1.1.0/Hostia-1.1.0-Setup.exe");
    assert_eq!(windows_package("1.0.0",false).unwrap(),"https://github.com/eddolo/hostia/releases/download/v1.0.0/Hostia-1.0.0-Windows.zip");
    for bad in ["", "0..1", "1.2", "1.02.3", "1.2.3/other", "1.0.0?x", "1.0.0\0", "1.2.3.4"]{
        assert!(windows_package(bad,false).is_err()&&windows_package(bad,true).is_err());
    }
}

fn launch(url:&[u16])->Result<(),String>{
    let verb:Vec<u16>="open\0".encode_utf16().collect();
    let result=unsafe{windows_sys::Win32::UI::Shell::ShellExecuteW(std::ptr::null_mut(),verb.as_ptr(),url.as_ptr(),std::ptr::null(),std::ptr::null(),1)};
    if result as isize<=32{return Err("Could not launch your browser. Copy the address instead.".into())}
    Ok(())
}

#[cfg(test)]
mod tests{
    use super::*;
    #[test]
    fn receives_and_groups_announcements(){
        let receiver=UdpSocket::bind((Ipv4Addr::LOCALHOST,0)).unwrap();
        receiver.set_read_timeout(Some(Duration::from_millis(50))).unwrap();
        let sender=UdpSocket::bind((Ipv4Addr::LOCALHOST,0)).unwrap();
        let dest=receiver.local_addr().unwrap();
        for payload in ["Other/1 Fake","Hostia/1 Studio","Hostia/1 Studio"]{
            sender.send_to(payload.as_bytes(),dest).unwrap();
        }
        let found=collect(&receiver,&[],Duration::from_millis(300)).unwrap();
        assert_eq!(found.len(),1);
        assert_eq!(found[0].ip,Ipv4Addr::LOCALHOST);
        assert_eq!(found[0].name,"Studio");
    }
    #[test]
    fn only_adjacent_private_hosts(){
        let a=Ipv4Addr::new(192,168,0,8);
        let m=Ipv4Addr::new(255,255,255,0);
        assert!(eligible(a,Ipv4Addr::new(192,168,0,5),m));
        for b in [a,Ipv4Addr::LOCALHOST,Ipv4Addr::new(192,168,1,9),Ipv4Addr::new(192,168,0,255),Ipv4Addr::new(8,8,8,8)]{
            assert!(!eligible(a,b,m))
        }
        assert_eq!(packet(b"Hostia/1 Studio").unwrap(),"Studio");
        for b in [b"".as_slice(),b"Hostia/1 ",b"Hostia/1 ab\ncd",b"Hostia/1 \xff",b"Other/1 demo"]{
            assert!(packet(b).is_none())
        }
    }
}
