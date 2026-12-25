use super::*;

#[derive(Clone,Copy,Debug,Serialize,Deserialize,PartialEq,Eq)]
#[serde(rename_all="lowercase")]
pub enum Mode { Never, Idle, Fixed }

#[derive(Clone,Copy,Debug,Serialize,Deserialize,PartialEq,Eq)]
pub struct Limit { mode:Mode, minutes:u32 }

#[derive(Clone,Copy,Debug,Serialize,Deserialize,PartialEq,Eq)]
pub struct Settings { pub owner:Limit, pub sharing:Limit }

impl Default for Limit {
    fn default()->Self{Self{mode:Mode::Never,minutes:60}}
}
impl Limit {
    pub fn never(&self)->bool{self.mode==Mode::Never}
    fn valid(self)->bool{(1..=525600).contains(&self.minutes)}
}
#[derive(Clone)]
pub struct Timer { limit:Limit, since:Instant }
impl Timer {
    pub fn new(limit:Limit)->Self{Self{limit,since:Instant::now()}}
    pub fn live(&self)->bool {
        self.limit.mode==Mode::Never||self.since.elapsed()<Duration::from_secs(u64::from(self.limit.minutes)*60)
    }
    pub fn touch(&mut self){
        if self.limit.mode==Mode::Idle&&self.live(){self.since=Instant::now()}
    }
    fn update(&mut self,limit:Limit){
        if self.limit!=limit{*self=Self::new(limit)}
    }
}
pub fn load(db:&Connection)->Result<Settings,Failure>{
    let raw:Option<String>=db.query_row("SELECT data FROM timeouts WHERE id=1",[],|r|r.get(0))
        .optional().map_err(|_|INTERNAL)?;
    match raw{
        Some(json)=>serde_json::from_str(&json).map_err(|_|INTERNAL),
        None=>Ok(Settings{owner:Limit::default(),sharing:Limit::default()})
    }
}
pub async fn read(State(h):State<Shared>,headers:HeaderMap)->Result<Json<Settings>,Failure>{
    owner(&h,&headers)?;
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    Ok(Json(load(&db)?))
}
pub async fn save(State(h):State<Shared>,headers:HeaderMap,Json(settings):Json<Settings>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    if !settings.owner.valid()||!settings.sharing.valid(){
        return Err((StatusCode::BAD_REQUEST,"Choose 1 to 525600 whole minutes."))
    }
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let mut net=h.network.lock().map_err(|_|INTERNAL)?;
    let mut sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    sessions.retain(|_,p|p.live());
    if !sessions.get(token(&headers)).is_some_and(|p|!p.remote&&p.role=="owner"){return Err(FORBIDDEN)}
    if !settings.owner.never(){db.execute("DELETE FROM local_devices",[]).map_err(|_|INTERNAL)?;}
    db.execute("INSERT OR REPLACE INTO timeouts VALUES(1,?1)",[serde_json::to_string(&settings).map_err(|_|INTERNAL)?]).map_err(|_|INTERNAL)?;
    for p in sessions.values_mut().filter(|p|!p.remote&&p.role=="owner"){p.timer.update(settings.owner)}
    if let Some(n)=net.as_mut().filter(|n|n.timer.live()){n.timer.update(settings.sharing)}
    Ok(StatusCode::NO_CONTENT)
}
// Only explicit activity messages reset idle timers. Status and library polling never call this.
pub async fn activity(State(h):State<Shared>,headers:HeaderMap)->Result<StatusCode,Failure>{
    let mut net=h.network.lock().map_err(|_|INTERNAL)?;
    let mut sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    let p=sessions.get_mut(token(&headers)).filter(|p|p.live()&&p.ip==internet::source_ip(&headers)
        &&p.remote==headers.contains_key("x-hostia-lan")).ok_or(FORBIDDEN)?;
    if !p.remote&&p.role=="owner"{p.timer.touch()}
    if let Some(n)=net.as_mut(){n.timer.touch()}
    Ok(StatusCode::NO_CONTENT)
}
pub fn monitor(h:&Shared,id:String){
    let weak=Arc::downgrade(h);
    tokio::spawn(async move{
        loop{
            tokio::time::sleep(Duration::from_secs(1)).await;
            let Some(h)=weak.upgrade() else{return};
            let lease={
                let Ok(db)=h.db.lock() else{return};
                let Ok(mut net)=h.network.lock() else{return};
                let Some(n)=net.as_ref().filter(|n|n.info.fingerprint==id) else{return};
                if n.timer.live(){continue}
                let _=pairing::clear(&db);
                let lease=net.take().and_then(network::shutdown);
                if let Ok(mut sessions)=h.sessions.lock(){sessions.retain(|_,p|!p.remote)}
                lease
            };
            if let Some(lease)=lease{let _=lease.remove().await;}
            return
        }
    });
}
#[test]
fn idle_fixed_and_never(){
    let mut t=Timer::new(Limit::default());
    t.since-=Duration::from_secs(86400);
    assert!(t.live());
    t.update(Limit{mode:Mode::Idle,minutes:1});
    t.since-=Duration::from_secs(55);
    t.touch();
    assert!(t.since.elapsed().as_secs()<5);
    t.since-=Duration::from_secs(61);
    t.touch();
    assert!(!t.live());
    t.update(Limit{mode:Mode::Fixed,minutes:1});
    t.since-=Duration::from_secs(55);
    t.touch();
    t.update(t.limit);
    t.since-=Duration::from_secs(6);
    assert!(!t.live());
}
