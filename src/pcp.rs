//! Owner-initiated PCP v2 MAP, RFC 6887 sections 11 and 13.
use super::*;
use rand::RngCore;
use std::net::{Ipv4Addr as V4, IpAddr, SocketAddr, UdpSocket};
use internet::PORT;

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Request {router:V4, fingerprint:String, confirm:bool, #[serde(default)] renew:bool}

#[derive(Clone,Serialize)]
pub struct Status {router:V4, seconds:u64, failed:bool, renewals:u64}

pub struct Lease {
    socket:UdpSocket,
    packet:[u8;88],
    started:Instant,
    lifetime:Duration,
    router:V4,
    armed:bool,
}

const INVALID:Failure=(StatusCode::BAD_REQUEST,"Use the private gateway IPv4 on the selected hub subnet.");
const CHANGED:Failure=(StatusCode::CONFLICT,"Check your active direct session and refresh before trying again.");
const FAILED:Failure=(StatusCode::BAD_GATEWAY,"No matching PCP confirmation. Check the router for TCP 47834 before retrying. Direct access is still on.");

fn on_link(local:V4,router:V4,mask:V4)->bool {
    let hosts=!u32::from(mask);
    let id=u32::from(router)&hosts;
    local.is_private() && router.is_private() && router!=local && hosts>=3 && hosts!=u32::MAX
        && hosts&(hosts+1)==0 && id!=0 && id!=hosts && network::same(local,router,mask)
}

impl Lease {
    fn new(local:V4,router:SocketAddr,public:V4,guest:V4,seconds:u32)->Result<Self,Failure>{
        let socket=UdpSocket::bind((local,0)).map_err(|_|INVALID)?;
        socket.connect(router).map_err(|_|INVALID)?;
        socket.set_nonblocking(true).map_err(|_|INTERNAL)?;
        let mut p=[0u8;88];
        p[0]=2;
        p[1]=1;
        p[4..8].copy_from_slice(&seconds.to_be_bytes());
        p[8..24].copy_from_slice(&local.to_ipv6_mapped().octets());
        OsRng.fill_bytes(&mut p[24..36]);
        p[36]=6; // TCP
        p[40..42].copy_from_slice(&PORT.to_be_bytes());
        p[42..44].copy_from_slice(&PORT.to_be_bytes());
        p[44..60].copy_from_slice(&public.to_ipv6_mapped().octets());
        p[60]=2; // mandatory PREFER_FAILURE
        p[64..72].copy_from_slice(&[3,0,0,20,0,128,0,0]); // FILTER, exact host, any source port
        p[72..].copy_from_slice(&guest.to_ipv6_mapped().octets());
        let IpAddr::V4(router)=router.ip() else{return Err(INVALID)};
        Ok(Self{socket,packet:p,router,started:Instant::now(),lifetime:Duration::from_secs(seconds.into()),armed:false})
    }

    fn deletion(&self)->[u8;60]{
        let mut p=[0;60];
        p[..42].copy_from_slice(&self.packet[..42]);
        p[4..8].fill(0);
        p[54..56].fill(255); // unspecified IPv4-mapped external address
        p
    }
    async fn exchange(&mut self,remove:bool)->Result<(),Failure>{
        let io=tokio::net::UdpSocket::from_std(self.socket.try_clone().map_err(|_|INTERNAL)?).map_err(|_|INTERNAL)?;
        let delete=self.deletion();
        let request:&[u8]=if remove{&delete}else{&self.packet};
        io.send(request).await.map_err(|_|FAILED)?;
        self.armed=true;
        let mut buf=[0;1104];
        tokio::time::timeout(Duration::from_secs(3),async {
            loop {
                let n=io.recv(&mut buf).await.map_err(|_|FAILED)?;
                if n<60 || n>1100 || n%4!=0 || buf[..2]!=[2,129] || buf[24..42]!=self.packet[24..42]{continue}
                if buf[3]!=0 {
                    return Err((StatusCode::BAD_GATEWAY,"Router refused this PCP request. Check support for MAP, FILTER and PREFER_FAILURE, and inspect TCP 47834."))
                }
                let granted=u32::from_be_bytes(buf[4..8].try_into().unwrap());
                if remove {
                    if granted!=0 {continue}
                    self.armed=false;
                }else{
                    if buf[42..60]!=self.packet[42..60] || granted==0 {continue}
                    let duration=Duration::from_secs(granted.into());
                    if duration>self.lifetime || duration<=self.started.elapsed(){return Err(FAILED)}
                    self.lifetime=duration;
                }
                return Ok(())
            }
        }).await.map_err(|_|FAILED)?
    }
    pub async fn remove(mut self)->bool{self.exchange(true).await.is_ok()}
}

// Also covers cancelled requests, a lost response, session expiry and listener failure.
impl Drop for Lease {
    fn drop(&mut self){
        if self.armed {let _=self.socket.send(&self.deletion());}
    }
}

// A single task owns the socket. Closing the channel cancels a pending renewal
// before deletion, including when the listener exits without a dashboard request.
pub struct Forwarding {
    stop:tokio::sync::oneshot::Sender<()>,
    task:tokio::task::JoinHandle<bool>,
    state:tokio::sync::watch::Receiver<(Instant,Status)>,
}
impl Forwarding {
    pub fn status(&self)->Status{
        let (start,mut status)=self.state.borrow().clone();
        status.seconds=status.seconds.saturating_sub(start.elapsed().as_secs());
        status
    }
    pub async fn remove(self)->bool{
        let _=self.stop.send(());
        self.task.await.unwrap_or(false)
    }
    fn run(mut lease:Lease,renew:bool,valid:impl Fn(V4)->bool+Send+Sync+'static)->Self{
        let (stop,mut done)=tokio::sync::oneshot::channel();
        let mut status=Status{router:lease.router,seconds:lease.lifetime.as_secs(),failed:false,renewals:0};
        let (tx,state)=tokio::sync::watch::channel((lease.started,status.clone()));
        let task=tokio::spawn(async move{
            if renew {
                loop {
                    let delay=lease.lifetime.mul_f64(0.5+rand::random::<f64>()/8.0);
                    let remaining=delay.saturating_sub(lease.started.elapsed());
                    let renewal=async {
                        tokio::time::sleep(remaining).await;
                        if !valid(lease.router) || lease.started.elapsed()>=lease.lifetime{return Err(FAILED)}
                        lease.started=Instant::now();
                        lease.lifetime=Duration::from_secs(3600);
                        lease.exchange(false).await?;
                        if lease.lifetime<Duration::from_secs(60){return Err(FAILED)}
                        Ok(())
                    };
                    tokio::select!{
                        biased;
                        _=&mut done=>break,
                        result=renewal=>{
                            if result.is_err(){
                                status.failed=true;
                                status.seconds=0;
                                tx.send_replace((Instant::now(),status));
                                return lease.remove().await
                            }
                            status.seconds=lease.lifetime.as_secs();
                            status.renewals+=1;
                            tx.send_replace((lease.started,status.clone()));
                        }
                    }
                }
            }else{let _=done.await;}
            lease.remove().await
        });
        Self{stop,task,state}
    }
}

pub static BUSY:tokio::sync::Mutex<()>=tokio::sync::Mutex::const_new(());
pub async fn create(State(h):State<Shared>,headers:HeaderMap,Json(req):Json<Request>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    if !req.confirm{return Err(FORBIDDEN)}

    let _permit=BUSY.try_lock().map_err(|_|CHANGED)?;
    let (local,guest,public,seconds)={
        let guard=h.network.lock().map_err(|_|INTERNAL)?;
        let n=guard.as_ref().ok_or(CHANGED)?;
        let (IpAddr::V4(local),Some(IpAddr::V4(guest)))=(n.info.bind,n.info.guest) else{return Err(INVALID)};
        if n.info.tunnel.is_some() || n.info.vpn || n.info.paused || n.info.fingerprint!=req.fingerprint || n.lease.is_some(){return Err(CHANGED)}
        if n.info.guests.len()!=1 || req.renew!=n.info.persistent{return Err(CHANGED)}
        let seconds=n.scope.remaining().as_secs().saturating_sub(5).min(3600);
        if seconds<60{return Err((StatusCode::CONFLICT,"Less than 65 seconds remain. Start a new session first."))}
        (local,guest,n.public,seconds as u32)
    };
    let IpAddr::V4(public)=public else{return Err(INVALID)};
    if !network::adapters().iter().any(|a|a.ip==local && on_link(local,req.router,a.netmask)){return Err(INVALID)}
    let mut lease=Lease::new(local,(req.router,5351).into(),public,guest,seconds)?;
    lease.exchange(false).await?;
    let mut guard=h.network.lock().map_err(|_|INTERNAL)?;
    let n=guard.as_mut().ok_or(CHANGED)?;
    if n.info.paused || n.info.fingerprint!=req.fingerprint || n.scope.remaining().is_zero(){return Err(CHANGED)}
    if req.renew && lease.lifetime<Duration::from_secs(60){return Err(FAILED)}
    n.lease=Some(Forwarding::run(lease,req.renew,move |router|
        network::adapters().iter().any(|a|a.ip==local && on_link(local,router,a.netmask))
    ));
    Ok(StatusCode::NO_CONTENT)
}

#[cfg(test)]
mod tests{
    use super::*;
    #[test]
    fn gateway(){
        let ok=|r:&str|on_link(V4::new(192,168,1,2),r.parse().unwrap(),V4::new(255,255,255,0));
        assert!(ok("192.168.1.1"));
        for r in ["192.168.1.2","192.168.1.0","192.168.1.255","192.168.2.1","8.8.8.8"]{assert!(!ok(r))}
    }
    #[tokio::test]
    async fn renewal_and_stop(){
        for mode in 0..4 {
            let ip=V4::LOCALHOST;
            let mock=tokio::net::UdpSocket::bind((ip,0)).await.unwrap();
            let mut lease=Lease::new(ip,mock.local_addr().unwrap(),V4::new(1,2,3,4),V4::new(5,6,7,8),3600).unwrap();
            let packet=lease.packet;
            lease.lifetime=Duration::from_secs(120);
            lease.started-=Duration::from_secs(90);
            lease.armed=true;
            let mut handle=Forwarding::run(lease,mode!=3,|_|true);
            let exercise=async move{
                let mut b=[0;100];
                if mode!=3 {
                    let (n,peer)=mock.recv_from(&mut b).await.unwrap();
                    assert_eq!(&b[..n],&packet);
                    if mode!=2{
                        b[1]=129;
                        if mode==1{b[3]=5}
                        mock.send_to(&b[..60],peer).await.unwrap();
                        handle.state.changed().await.unwrap();
                        let status=handle.status();
                        assert_eq!(status.failed,mode==1);
                        if mode==0{assert!(status.seconds>3500);assert_eq!(status.renewals,1)}
                    }
                }
                let stop=tokio::spawn(handle.remove());
                let (n,peer)=mock.recv_from(&mut b).await.unwrap();
                assert_eq!(n,60);
                assert_eq!(&b[24..42],&packet[24..42]);
                assert_eq!(&b[4..8],&[0;4]);
                b[1]=129;
                mock.send_to(&b[..60],peer).await.unwrap();
                assert!(stop.await.unwrap());
            };
            tokio::time::timeout(Duration::from_secs(5),exercise).await.unwrap();
        }
    }
    #[tokio::test]
    async fn router(){
        for mode in 0..5{
            let ip=V4::LOCALHOST;
            let mock=tokio::net::UdpSocket::bind((ip,0)).await.unwrap();
            let mut lease=Lease::new(ip,mock.local_addr().unwrap(),V4::new(1,2,3,4),V4::new(5,6,7,8),120).unwrap();
            let server=async move{
                let mut b=[0u8;128];
                let (size,from)=mock.recv_from(&mut b).await.unwrap();
                assert_eq!(size,88);
                assert_eq!(&b[..8],&[2,1,0,0,0,0,0,120]);
                assert_eq!(&b[36..44],&[6,0,0,0,186,218,186,218]);
                assert_eq!(&b[60..72],&[2,0,0,0,3,0,0,20,0,128,0,0]);
                assert_eq!(&b[72..88],&V4::new(5,6,7,8).to_ipv6_mapped().octets());
                let mut reply=b;
                reply[1]=129;
                reply[8..24].fill(0);
                if mode==1{reply[3]=5}
                if mode==2{reply[7]=121}
                if mode==3{reply[24]^=1}
                mock.send_to(&reply[..60],from).await.unwrap();
                let mut d=[0;128];
                let (n,peer)=mock.recv_from(&mut d).await.unwrap();
                assert_eq!(peer,from);
                assert_eq!(n,60);
                assert_eq!(&d[4..8],&[0;4]);
                assert_eq!(&d[24..42],&b[24..42]);
                if mode==0{d[1]=129;mock.send_to(&d[..60],from).await.unwrap();}
            };
            let client=async move{
                let result=lease.exchange(false).await;
                assert_eq!(result.is_ok(),mode==0||mode==4);
                if mode==0{assert!(lease.remove().await)}
            };
            tokio::time::timeout(Duration::from_secs(6),async{tokio::join!(server,client);}).await.unwrap();
        }
    }
}
