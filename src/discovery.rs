use super::*;
use socket2::{Socket,Domain,Type};
use std::net::{SocketAddrV4,Ipv4Addr,UdpSocket};
use crate::beacon::{GROUP,PORT,PREFIX,valid_name};

const WINDOW:u64=600;
const FAILED:Failure=(StatusCode::SERVICE_UNAVAILABLE,"Cannot announce on this adapter. Check the connection or use the HTTPS address.");
const OFF:Failure=(StatusCode::CONFLICT,"Start network sharing first.");
pub struct Announcement {
    socket:UdpSocket,
    payload:String,
    name:String,
    start:Instant,
    failed:bool,
}
#[derive(Serialize)]
pub struct StatusInfo {seconds:u64,name:String,failed:bool}
#[derive(Deserialize)]
pub struct Change {name:Option<String>}

impl Announcement{
    fn new(ip:Ipv4Addr,name:String)->Result<Self,Failure>{
        let socket=Socket::new(Domain::IPV4,Type::DGRAM,None).map_err(|_|FAILED)?;
        socket.bind(&SocketAddrV4::new(ip,0).into()).map_err(|_|FAILED)?;
        socket.set_multicast_if_v4(&ip).map_err(|_|FAILED)?;
        socket.set_multicast_ttl_v4(1).map_err(|_|FAILED)?;
        socket.set_nonblocking(true).map_err(|_|FAILED)?;
        let payload=format!("{PREFIX}{name}");
        Ok(Self{socket:socket.into(),payload,name,start:Instant::now(),failed:false})
    }
    fn seconds(&self)->u64{WINDOW.saturating_sub(self.start.elapsed().as_secs())}
    fn send(&self)->std::io::Result<usize>{
        // Windows cannot route multicast on the loopback-only test interface.
        #[cfg(test)]
        if self.socket.local_addr()?.ip().is_loopback(){
            return self.socket.send_to(self.payload.as_bytes(),SocketAddrV4::new(Ipv4Addr::LOCALHOST,PORT))
        }
        self.socket.send_to(self.payload.as_bytes(),SocketAddrV4::new(GROUP,PORT))
    }
}
fn info(active:Option<&Announcement>)->Json<StatusInfo>{
    match active {
        Some(a)=>Json(StatusInfo{seconds:if a.failed{0}else{a.seconds()},name:a.name.clone(),failed:a.failed}),
        None=>Json(StatusInfo{seconds:0,name:String::new(),failed:false})
    }
}
pub async fn status(State(h):State<Shared>,headers:HeaderMap)->Result<Json<StatusInfo>,Failure>{
    owner(&h,&headers)?;
    let guard=h.network.lock().map_err(|_|INTERNAL)?;
    let n=guard.as_ref().ok_or(OFF)?;
    if n.info.guest.is_some(){return Err(FORBIDDEN)}
    Ok(info(n.announcement.as_ref()))
}
pub async fn change(State(h):State<Shared>,headers:HeaderMap,Json(c):Json<Change>)->Result<Json<StatusInfo>,Failure>{
    owner(&h,&headers)?;
    let mut guard=h.network.lock().map_err(|_|INTERNAL)?;
    let network=guard.as_mut().ok_or(OFF)?;
    if network.info.paused{return Err((StatusCode::CONFLICT,"Resume sharing before announcing this hub."))}
    let internet::Scope::Lan(ip,_)=network.scope else{return Err(FORBIDDEN)};
    let Some(name)=c.name else{
        network.announcement=None;
        return Ok(info(None))
    };
    let name=name.trim();
    if !valid_name(name){return Err((StatusCode::BAD_REQUEST,"Enter a visible name of 1–48 characters."))}
    let beacon=Announcement::new(ip,name.into())?;
    beacon.send().map_err(|_|FAILED)?;
    let generation=beacon.start;
    network.announcement=Some(beacon);
    let weak=Arc::downgrade(&h);
    tokio::spawn(async move{
        loop{
            tokio::time::sleep(Duration::from_millis(1200)).await;
            let Some(hub)=weak.upgrade() else{break};
            let Ok(mut guard)=hub.network.lock() else{break};
            let Some(net)=guard.as_mut() else{break};
            let Some(a)=net.announcement.as_mut() else{break};
            if a.start!=generation{break}
            if a.seconds()==0{net.announcement=None;break}
            if a.send().is_err(){a.failed=true;break}
        }
    });
    Ok(info(network.announcement.as_ref()))
}
#[cfg(test)]
mod tests{
    use super::*;
    #[test]
    fn announcement_is_bounded(){
        let mut a=Announcement::new(Ipv4Addr::LOCALHOST,"Test hub".into()).unwrap();
        assert_eq!(a.payload,"Hostia/1 Test hub");
        assert_eq!(a.socket.multicast_ttl_v4().unwrap(),1);
        a.start-=Duration::from_secs(601);
        assert_eq!(a.seconds(),0);
        assert!(!valid_name("a\nb"));
        assert!(!valid_name(&"x".repeat(49)));
    }
}
