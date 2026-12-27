use super::*;
use std::{net::{IpAddr,Ipv4Addr},time::SystemTime,io,future::{ready,Ready}};
use tokio::net::TcpStream;

pub const PORT:u16=47834;
pub const WINDOW:Duration=Duration::from_secs(3600);
#[derive(Clone,Copy)]
pub enum Scope {
    Lan(Ipv4Addr,Ipv4Addr),
    Persistent{guest:IpAddr},
    Direct{guest:IpAddr,start:Instant,wall:SystemTime}
}
impl Scope {
    pub fn direct(guest:IpAddr)->Self{
        Self::Direct{guest,start:Instant::now(),wall:SystemTime::now()}
    }
    pub fn guest(self)->Option<IpAddr>{
        match self {Self::Direct{guest,..}|Self::Persistent{guest}=>Some(guest),_=>None}
    }
    pub fn remaining(self)->Duration{
        match self {
            Self::Direct{start,wall,..}=>WINDOW.saturating_sub(start.elapsed().max(wall.elapsed().unwrap_or(WINDOW))),
            _=>Duration::MAX
        }
    }
    pub fn allows(self,ip:IpAddr)->bool {
        match (self,ip) {
            (Self::Lan(local,mask),IpAddr::V4(client))=>network::same(local,client,mask),
            (Self::Persistent{guest},_)=>ip==guest,
            (Self::Direct{guest,..},_)=>ip==guest&&!self.remaining().is_zero(),
            _=>false
        }
    }
}
// Drop disallowed peers before the TLS handshake. No proxy headers are trusted.
#[derive(Clone)]
pub struct Gate(pub std::sync::Weak<Hub>,pub String);
impl Gate {
    fn admitted(&self,n:&network::Network,ip:IpAddr)->bool{
        !n.info.paused && n.info.fingerprint==self.1 && if n.info.guest.is_some(){
            !n.scope.remaining().is_zero() && n.info.guests.iter().any(|g|g.ip==ip)
        }else{n.scope.allows(ip)}
    }
    pub fn allows(&self,ip:IpAddr)->bool{
        self.0.upgrade().is_some_and(|h|h.network.lock().is_ok_and(|net|net.as_ref().is_some_and(|n|self.admitted(n,ip))))
    }
    fn admit(&self,stream:TcpStream)->io::Result<GuestStream>{
        let ip=stream.peer_addr()?.ip();
        let h=self.0.upgrade().ok_or(io::ErrorKind::PermissionDenied)?;
        let guard=h.network.lock().map_err(|_|io::ErrorKind::PermissionDenied)?;
        let n=guard.as_ref().filter(|n|self.admitted(n,ip)).ok_or(io::ErrorKind::PermissionDenied)?;
        // Subscribe under the admission lock. notify_waiters reaches existing
        // subscriptions even before the first poll, including during TLS setup.
        Ok(GuestStream{stream,interrupt:Box::pin(n.interrupt.clone().notified_owned())})
    }
}
impl<S> axum_server::accept::Accept<TcpStream,S> for Gate{
    type Stream=GuestStream;
    type Service=S;
    type Future=Ready<io::Result<(GuestStream,S)>>;
    fn accept(&self,stream:TcpStream,service:S)->Self::Future{
        ready(self.admit(stream).map(|stream|(stream,service)))
    }
}

// Checking admission alone would let a large response finish after a pause.
// Each connection has its own notification so an immediate resume cannot
// revive an old response. Clients must make a new, authorised TLS connection.
use std::{pin::Pin,task::{Context,Poll}};
use tokio::io::{AsyncRead,AsyncWrite,ReadBuf};
pub struct GuestStream {
    stream:TcpStream,
    interrupt:Pin<Box<tokio::sync::futures::OwnedNotified>>,
}
impl GuestStream {
    fn socket(&mut self,cx:&mut Context<'_>)->io::Result<Pin<&mut TcpStream>>{
        if self.interrupt.as_mut().poll(cx).is_ready(){return Err(io::ErrorKind::ConnectionAborted.into())}
        Ok(Pin::new(&mut self.stream))
    }
}
impl AsyncRead for GuestStream {
    fn poll_read(mut self:Pin<&mut Self>,cx:&mut Context<'_>,buf:&mut ReadBuf<'_>)->Poll<io::Result<()>>{
        self.socket(cx)?.poll_read(cx,buf)
    }
}
impl AsyncWrite for GuestStream {
    fn poll_write(mut self:Pin<&mut Self>,cx:&mut Context<'_>,buf:&[u8])->Poll<io::Result<usize>>{
        self.socket(cx)?.poll_write(cx,buf)
    }
    fn is_write_vectored(&self)->bool{self.stream.is_write_vectored()}
    fn poll_write_vectored(mut self:Pin<&mut Self>,cx:&mut Context<'_>,bufs:&[io::IoSlice<'_>])->Poll<io::Result<usize>>{
        self.socket(cx)?.poll_write_vectored(cx,bufs)
    }
    fn poll_flush(mut self:Pin<&mut Self>,cx:&mut Context<'_>)->Poll<io::Result<()>>{
        self.socket(cx)?.poll_flush(cx)
    }
    fn poll_shutdown(mut self:Pin<&mut Self>,cx:&mut Context<'_>)->Poll<io::Result<()>>{
        Pin::new(&mut self.stream).poll_shutdown(cx)
    }
}

#[tokio::test]
async fn pause_invalidates_an_existing_transfer_before_the_next_write(){
    use tokio::io::{AsyncReadExt,AsyncWriteExt};
    let listener=tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let mut client=TcpStream::connect(listener.local_addr().unwrap()).await.unwrap();
    let (stream,_)=listener.accept().await.unwrap();
    let interrupt=Arc::new(tokio::sync::Notify::new());
    let mut old=GuestStream{stream,interrupt:Box::pin(interrupt.clone().notified_owned())};
    old.write_all(b"first").await.unwrap();
    let mut bytes=[0;5];
    client.read_exact(&mut bytes).await.unwrap();
    assert_eq!(&bytes,b"first");
    interrupt.notify_waiters();
    let mut fresh=Box::pin(interrupt.clone().notified_owned());
    assert_eq!(old.write_all(b"later").await.unwrap_err().kind(),io::ErrorKind::ConnectionAborted);
    assert!(futures_util::FutureExt::now_or_never(fresh.as_mut()).is_none());
    drop(old);
    assert_eq!(client.read(&mut bytes).await.unwrap(),0);
}

fn shared(ip:Ipv4Addr)->bool{matches!(ip.octets(),[100,64..=127,_,_])}
// Conservative candidates only. An address alone cannot establish reachability.
fn candidate(ip:IpAddr)->bool{
    match ip {
        IpAddr::V4(v)=>!v.is_private()&&!v.is_loopback()&&!v.is_link_local()&&!v.is_documentation()&&!shared(v)
            && !matches!(v.octets(),[0|224..=255,_,_,_]|[192,0,0,_]|[192,88,99,_]|[198,18..=19,_,_]),
        IpAddr::V6(v)=>{
            let [a,b,..]=v.segments();
            (0x2000..=0x3fff).contains(&a)&&!matches!((a,b),(0x2001,0..=0x1ff|0xdb8)|(0x2002,_)|(0x3fff,0..=0xfff))
        }
    }
}
fn private(ip:IpAddr)->bool{matches!(ip,IpAddr::V4(v) if v.is_private())}
fn addresses()->Result<Vec<IpAddr>,Failure>{
    let mut ips=if_addrs::get_if_addrs().map_err(|_|INTERNAL)?.into_iter().map(|a|a.ip())
        .filter(|ip|candidate(*ip)||private(*ip)||matches!(ip,IpAddr::V4(v) if shared(*v))).collect::<Vec<_>>();
    ips.sort();ips.dedup();Ok(ips)
}
#[derive(Serialize)]
pub struct Adapter{ip:IpAddr,kind:&'static str}
pub async fn list(State(h):State<Shared>,headers:HeaderMap)->Result<Json<Vec<Adapter>>,Failure>{
    owner(&h,&headers)?;
    Ok(Json(addresses()?.into_iter().map(|ip|Adapter{ip,kind:if private(ip){"Private IPv4"}else if !candidate(ip){"Shared IPv4"}else if ip.is_ipv4(){"Public IPv4 candidate"}else{"Global IPv6 candidate"}}).collect()))
}
#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Destination {guest:IpAddr}

// A UDP connect selects a source address using the OS routing table.
// No datagram is written and the socket is dropped immediately.
fn source(guest:IpAddr,local:&[IpAddr])->Result<IpAddr,Failure>{
    if !candidate(guest)||local.contains(&guest){
        return Err((StatusCode::BAD_REQUEST,"Enter the guest’s public IP on another network."))
    }
    let fail=|_|(StatusCode::BAD_REQUEST,"No matching route. Check your connection, VPN and IP version or select an adapter manually.");
    let socket=std::net::UdpSocket::bind(if guest.is_ipv4(){"0.0.0.0:0"}else{"[::]:0"}).map_err(fail)?;
    socket.connect((guest,PORT)).map_err(fail)?;
    let ip=socket.local_addr().map_err(fail)?.ip();
    if !local.contains(&ip){return Err((StatusCode::BAD_REQUEST,"No supported source address. Refresh addresses or select an adapter manually."))}
    Ok(ip)
}
pub async fn adapter(State(h):State<Shared>,headers:HeaderMap,Json(d):Json<Destination>)->Result<Json<IpAddr>,Failure>{
    owner(&h,&headers)?;
    source(d.guest,&addresses()?).map(Json)
}

// Bind and release without listening. Start still performs its own bind.
fn available(ip:IpAddr,port:u16)->Result<(),Failure>{
    use socket2::{Socket,Domain,Type,Protocol};
    let addr=std::net::SocketAddr::new(ip,port);
    let socket=Socket::new(Domain::for_address(addr),Type::STREAM,Some(Protocol::TCP)).map_err(|_|INTERNAL)?;
    socket.bind(&addr.into()).map_err(|e|(StatusCode::CONFLICT,match e.kind(){
        io::ErrorKind::AddrInUse=>"TCP 47834 is busy. Check for another running hub or service, then check the route again.",
        io::ErrorKind::PermissionDenied=>"The system denied TCP 47834. Check local port restrictions with your administrator.",
        _=>"Could not bind TCP 47834. Refresh addresses and check the adapter."
    }))
}
#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Plan{#[serde(default)] viewer:bool,ip:IpAddr,wan:Option<IpAddr>,guest:Option<IpAddr>,#[serde(default)] persistent:bool,start:bool}
#[derive(Serialize)]
pub struct Report{message:&'static str,public:IpAddr,forward:bool}
fn assess(plan:&Plan,local:&[IpAddr])->Result<Report,Failure>{
    let reject=|s|Err((StatusCode::BAD_REQUEST,s));
    if !local.contains(&plan.ip){return reject("This adapter changed. Refresh the address list.")}
    let forward=private(plan.ip);
    let public=if forward {
        let Some(w)=plan.wan else{return reject("Enter your router’s Internet or WAN IPv4 address.")};
        if !w.is_ipv4(){return reject("Use a WAN IPv4 address or select a global IPv6 adapter.")}
        w
    }else{plan.ip};
    if matches!(public,IpAddr::V4(v) if shared(v)){
        return reject("Shared IPv4 address (100.64–100.127). CGNAT is likely. Ask your provider about a public IPv4 address or use global IPv6.")
    }
    if private(public){return reject("Private WAN address. Another router or provider NAT is upstream. Check the outer router or ask your provider.")}
    if !candidate(public){return reject("This address is reserved or unsuitable for direct access.")}
    if let Some(peer)=plan.guest{
        if !candidate(peer)||peer.is_ipv4()!=public.is_ipv4()||peer==public||local.contains(&peer){
            return reject("Use the guest’s public IP on another network, with the same IP version as the hub.")
        }
    }else if plan.start{return reject("A single guest public address is required.")}
    Ok(Report{public,forward,message:if forward{"Possible IPv4 route through your router."}else{"Possible direct route on this adapter."}})
}
pub async fn check(State(h):State<Shared>,headers:HeaderMap,Json(plan):Json<Plan>)->Result<Json<Report>,Failure>{
    owner(&h,&headers)?;
    let report=assess(&plan,&addresses()?)?;
    if !plan.start{available(plan.ip,PORT)?;}
    if plan.start{
        let guest=plan.guest.ok_or(FORBIDDEN)?;
        let scope=if plan.persistent{Scope::Persistent{guest}}else{Scope::direct(guest)};
        network::listen(h,plan.ip,report.public,scope,PORT,true,plan.viewer).await?;
    }
    Ok(Json(report))
}
#[cfg(test)]
mod tests{
    use super::*;
    fn ip(s:&str)->IpAddr{s.parse().unwrap()}
    #[test]
    fn port_and_guest_checks(){
        let ip=ip("127.0.0.1");
        assert!(source(ip,&[]).is_err());
        let public="1.1.1.1".parse().unwrap();
        assert!(source(public,&[public]).is_err());
        let listener=std::net::TcpListener::bind((ip,0)).unwrap();
        let port=listener.local_addr().unwrap().port();
        assert_eq!(available(ip,port).unwrap_err().0,StatusCode::CONFLICT);
        drop(listener);
        available(ip,port).unwrap();
        std::net::TcpListener::bind((ip,port)).unwrap();
    }
    #[test]
    fn classification(){
        for s in ["0.0.0.0","100.64.0.0","100.127.255.255","169.254.0.2","10.2.3.4","192.0.2.2","198.18.0.2","224.1.2.3","::1","::ffff:192.0.2.1","2001:db8::4","3fff::2","fc00::1","fe80::1"]{
            assert!(!candidate(ip(s)),"{s}")
        }
        let local=[ip("192.168.0.8"),ip("2606:4700::1111")];
        let mut p=Plan{viewer:false,ip:local[0],wan:None,guest:None,persistent:false,start:false};
        for wan in [None,Some(ip("100.70.1.1")),Some(ip("10.1.1.1"))] {p.wan=wan;assert!(assess(&p,&local).is_err())}
        p.wan=Some(ip("8.8.8.8"));assert!(assess(&p,&local).unwrap().forward);
        p.start=true;assert!(assess(&p,&local).is_err());
        p.guest=Some(ip("1.1.1.1"));assert!(assess(&p,&local).is_ok());
        p.ip=local[1];p.wan=None;assert!(assess(&p,&local).is_err());
        p.guest=Some(ip("2001:4860:4860::8888"));assert!(!assess(&p,&local).unwrap().forward);
        let guest=p.guest.unwrap();
        let persistent=Scope::Persistent{guest};
        assert_eq!(persistent.remaining(),Duration::MAX);
        assert!(persistent.allows(guest));
        assert!(!persistent.allows(local[1]));
        assert!(Scope::direct(guest).allows(guest));
        assert!(!Scope::direct(guest).allows(local[1]));
        assert!(!Scope::Direct{guest,start:Instant::now(),wall:SystemTime::now()-WINDOW}.allows(guest));
    }
}

#[derive(Clone,Serialize)]
pub struct Guest {pub ip:IpAddr,pub viewer:bool}
#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Change {fingerprint:String,ip:IpAddr,action:String,viewer:bool}

pub fn source_ip(headers:&HeaderMap)->Option<IpAddr>{
    headers.get("x-hostia-source")?.to_str().ok()?.parse().ok()
}

pub async fn change(State(h):State<Shared>,headers:HeaderMap,Json(input):Json<Change>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    let _guard=pcp::BUSY.try_lock().map_err(|_|(StatusCode::CONFLICT,"Wait for the forwarding request to finish."))?;
    let mut net=h.network.lock().map_err(|_|INTERNAL)?;
    let changed=(StatusCode::CONFLICT,"Direct access changed. Refresh the list.");
    let n=net.as_mut().filter(|n|n.info.fingerprint==input.fingerprint && n.info.guest.is_some() && !n.scope.remaining().is_zero()).ok_or(changed)?;
    let guests=&mut n.info.guests;
    let index=guests.iter().position(|g|g.ip==input.ip);
    if input.action=="add"{
        if n.lease.is_some(){return Err((StatusCode::CONFLICT,"Stop direct access and restart without automatic forwarding first."))}
        if guests.len()>=8{return Err((StatusCode::CONFLICT,"Up to eight addresses are supported."))}
        if index.is_some(){return Err((StatusCode::CONFLICT,"That guest address is already allowed."))}
        let allowed=candidate(input.ip) && input.ip.is_ipv4()==n.public.is_ipv4() && input.ip!=n.public && !addresses()?.contains(&input.ip);
        #[cfg(test)]
        let allowed=allowed || (n.info.bind.is_loopback() && input.ip=="127.0.0.2".parse::<IpAddr>().unwrap());
        if !allowed{return Err((StatusCode::BAD_REQUEST,"Enter a different public guest address of the same IP version as the hub."))}
        guests.push(Guest{ip:input.ip,viewer:input.viewer});
    }else{
        let i=index.ok_or(changed)?;
        match input.action.as_str(){
            "remove" if guests.len()>1=>{guests.remove(i);n.info.guest=Some(guests[0].ip);}
            "remove"=>return Err((StatusCode::CONFLICT,"Use Stop direct access to remove the last address.")),
            "permission" if guests[i].viewer!=input.viewer=>guests[i].viewer=input.viewer,
            _=>return Err(changed)
        }
        n.registry.forget_ip(input.ip);
        n.tv.forget_ip(input.ip);
        h.sessions.lock().map_err(|_|INTERNAL)?.retain(|_,p|p.ip!=Some(input.ip));
    }
    Ok(StatusCode::NO_CONTENT)
}
