//! Short-lived playback rooms. No media keys or account tokens leave the server.
use super::*;
use rand::Rng;
use std::collections::HashSet;

const CLOSED:Failure=(StatusCode::GONE,"Party ended or expired. Reopen the same video and join again.");
const BAD:Failure=(StatusCode::BAD_REQUEST,"Check the party code and open the same video.");
#[derive(Default)]
pub struct Rooms(HashMap<String,Room>,VecDeque<(Instant,String)>);
impl Rooms {
    // Keep guesses separate from the password budget. A new session for the
    // same account cannot reset this limit or interrupt normal party polling.
    fn lookup(&mut self,code:&str,user:&str)->Result<(i64,i64),Failure>{
        self.1.retain(|(at,_)|at.elapsed()<Duration::from_secs(60));
        if self.1.len()>=256||self.1.iter().filter(|(_,u)|u==user).count()>=8{return Err(LIMIT)}
        self.1.push_back((Instant::now(),user.to_owned()));
        let room=self.0.get(code).filter(|r|!r.blocked.contains(user)).ok_or(BAD)?;
        Ok(room.movie)
    }
}
struct Room{
    movie:(i64,i64), host:String, shared:bool,
    people:HashMap<String,Person>, blocked:HashSet<String>,
    messages:VecDeque<Message>,seq:u64,revision:u64,at:Instant,position:u64,playing:bool
}
struct Person {
    session:String,playback:String,id:String,user:String,last:Instant,sent:Option<Instant>,
    ticket:Option<(String,Instant)>,phone:Option<String>,voice:bool,quiet:bool,
    speaking:Option<Instant>,call_seen:Instant,signals:VecDeque<Signal>,device:String
}
#[derive(Serialize,Clone)]
struct Signal {from:String,data:String}
#[derive(Serialize,Clone)]
struct Message {id:u64,user:String,text:String}
#[derive(Serialize)]
struct Member {id:String,user:String,voice:bool,quiet:bool,speaking:bool}
#[derive(Deserialize,Default)]
#[serde(default)]
pub struct Input {
    action:String,code:String,phone:String,text:String,to:String,position:u64,playing:bool,
    revision:u64,device:String,speaking:bool
}
#[derive(Serialize,Default)]
pub struct Snapshot {
    code:String,me:String,host:String,shared:bool,position:u64,playing:bool,revision:u64,
    people:Vec<Member>,messages:Vec<Message>,signals:Vec<Signal>,
    ticket:String,phone:String,linked:bool
}
#[derive(Serialize)]
#[serde(untagged)]
pub enum Reply {
    State(Snapshot),
    Resolved{movie:cinema::Movie},
}
impl Room{
    fn pos(&self)->u64{
        self.position+if self.playing{self.at.elapsed().as_millis() as u64}else{0}
    }
    fn prune(&mut self,sessions:&HashMap<String,Principal>)->bool{
        self.people.retain(|_,p|p.last.elapsed().as_secs()<25&&sessions.get(&p.session).is_some_and(|s|
            s.live()&&s.playback.as_ref().is_some_and(|v|v.key==p.playback)));
        self.people.contains_key(&self.host)
    }
}
fn clean(h:&Hub,rooms:&mut Rooms)->Result<(),Failure>{
    let sessions=h.sessions.lock().map_err(|_|INTERNAL)?;
    rooms.0.retain(|_,room|room.prune(&sessions));
    Ok(())
}
fn person(h:&Hub,headers:&HeaderMap)->Result<(Person,(i64,i64)),Failure>{
    let p=principal(h,headers)?;
    let v=p.playback.as_ref().ok_or(BAD)?;
    let movie=cinema::party_movie(&*h.db.lock().map_err(|_|INTERNAL)?,&p,v)?;
    Ok((Person{session:token(headers).into(),playback:v.key.clone(),id:pairing::random(8),user:p.user,
        last:Instant::now(),sent:None,ticket:None,phone:None,voice:false,quiet:false,
        speaking:None,call_seen:Instant::now(),signals:VecDeque::new(),device:String::new()},movie))
}
fn resolve(h:&Hub,headers:&HeaderMap,code:&str,phone:&str)->Result<Json<Reply>,Failure>{
    if !phone.is_empty()||code.len()!=10||!code.bytes().all(|b|b.is_ascii_digit()){return Err(BAD)}
    let p=principal(h,headers).map_err(|_|BAD)?;
    // Drop the room/session locks before consulting the library or database.
    let movie={
        let mut rooms=h.parties.lock().map_err(|_|INTERNAL)?;
        clean(h,&mut rooms)?;
        rooms.lookup(code,&p.user)?
    };
    let db=h.db.lock().map_err(|_|INTERNAL)?;
    let movie=cinema::resolve_party_movie(&db,&p,movie).map_err(|_|BAD)?;
    Ok(Json(Reply::Resolved{movie}))
}
pub async fn update(State(h):State<Shared>,headers:HeaderMap,Json(input):Json<Input>)->Result<Json<Reply>,Failure>{
    if h.security.locked(){return Err(FORBIDDEN)}
    let Input{action,mut code,phone,text,to,position,playing,revision,device,speaking}=input;
    if action=="resolve"{return resolve(&h,&headers,&code,&phone)}
    let side=!phone.is_empty();
    if side && !headers.contains_key("x-hostia-lan"){return Err(FORBIDDEN)}
    if position>604800000||text.len()>24576||device.len()>64{return Err(BAD)}
    let joining=matches!(action.as_str(),"create"|"join");
    let account=if side{None}else if joining{Some(person(&h,&headers)?)}else{principal(&h,&headers)?;None};
    let mut rooms=h.parties.lock().map_err(|_|INTERNAL)?;
    clean(&h,&mut rooms)?;
    let mut result=Snapshot::default();
    if let Some((mut p,movie))=account{
        if rooms.0.values().any(|r|r.people.values().any(|x|x.session==p.session)){return Err((StatusCode::CONFLICT,"Leave your current party first."))}
        p.device=device.clone();
        if action=="create"{
            if rooms.0.len()>=16{return Err(LIMIT)}
            code=format!("{:010}",OsRng.gen_range(0..10_000_000_000u64));
            if rooms.0.contains_key(&code){return Err(LIMIT)}
            rooms.0.insert(code.clone(),Room{movie,host:p.id.clone(),shared:false,people:HashMap::new(),blocked:HashSet::new(),
                messages:VecDeque::new(),seq:0,revision:1,at:Instant::now(),position,playing});
            let weak=Arc::downgrade(&h);
            let key=code.clone();
            tokio::spawn(async move{
                loop{
                    tokio::time::sleep(Duration::from_secs(15)).await;
                    let Some(h)=weak.upgrade() else{break};
                    let Ok(mut rooms)=h.parties.lock() else{break};
                    if clean(&h,&mut rooms).is_err()||!rooms.0.contains_key(&key){break}
                }
            });
        }
        let r=rooms.0.get_mut(&code).ok_or(BAD)?;
        if movie!=r.movie||r.blocked.contains(&p.user){return Err(BAD)}
        if r.people.len()>=6{return Err(LIMIT)}
        r.people.insert(p.id.clone(),p);
    }
    let r=rooms.0.get_mut(&code).ok_or(CLOSED)?;
    for member in r.people.values_mut(){
        if member.call_seen.elapsed().as_secs()>12{member.voice=false;member.signals.clear();}
    }
    let me=r.people.values_mut().find(|p|if !side{p.session==token(&headers)}
        else if action=="claim"{p.ticket.as_ref().is_some_and(|(t,at)|t==&phone&&at.elapsed().as_secs()<90)}
        else{p.phone.as_ref()==Some(&phone)}).ok_or(FORBIDDEN)?;
    let id=me.id.clone();
    let host=id==r.host;
    if !side{me.last=Instant::now();}
    let channel=if side{"phone"}else{&device};
    match action.as_str(){
        "create"|"join" if !side=>{},
        "poll"=>{
            if me.voice&&me.device==channel{
                me.call_seen=Instant::now();
                if speaking{me.speaking=Some(Instant::now())}
            }
        }
        "leave" if !side=>{
            r.people.remove(&id);
            if host{rooms.0.remove(&code);}
            return Ok(Json(Reply::State(result)))
        }
        "pair" if !side=>{
            result.ticket=pairing::random(24);
            me.ticket=Some((result.ticket.clone(),Instant::now()));
        }
        "unpair"=>{
            me.ticket=None;me.phone=None;me.voice=false;me.signals.clear();
            if side{return Ok(Json(Reply::State(result)))}
        }
        "claim" if side=>{
            me.ticket=None;
            let secret=pairing::random(32);
            me.phone=Some(secret.clone());result.phone=secret;me.voice=false;me.signals.clear();
        }
        "sync" if host&&!side=>{
            if revision==r.revision{
                r.position=position;r.playing=playing;r.at=Instant::now();
            }
        }
        // A browser may still show the previous poll. Apply the requested
        // change to this room's clock without replacing unrelated state.
        "forward"|"rewind"|"play"|"pause" if host||r.shared=>{
            let now=r.pos();
            r.position=match action.as_str(){
                "forward"=>now.saturating_add(10000).min(604800000),
                "rewind"=>now.saturating_sub(10000),
                _=>now,
            };
            if matches!(action.as_str(),"play"|"pause"){r.playing=action=="play"}
            r.at=Instant::now();
            r.revision+=1;
        }
        "control" if host||r.shared=>{
            r.position=position;r.playing=playing;r.at=Instant::now();r.revision+=1;
        }
        "share" if host=>r.shared=!r.shared,
        "remove" if host&&to!=id=>{
            let old=r.people.remove(&to).ok_or(BAD)?;
            r.blocked.insert(old.user);
        }
        "mute" if host&&to!=id=>{
            let peer=r.people.get_mut(&to).ok_or(BAD)?;
            peer.quiet=!peer.quiet;peer.voice=false;peer.signals.clear();
        }
        "chat"=>{
            if text.trim().is_empty()||text.chars().count()>240||text.chars().any(char::is_control){return Err(BAD)}
            if me.sent.is_some_and(|t|t.elapsed().as_millis()<350){return Err(LIMIT)}
            me.sent=Some(Instant::now());r.seq+=1;
            r.messages.push_back(Message{id:r.seq,user:me.user.clone(),text:text.trim().into()});
            if r.messages.len()>30{r.messages.pop_front();}
        }
        "voice" if !me.quiet||!playing=>{
            me.voice=playing;me.call_seen=Instant::now();me.device=channel.into();me.signals.clear();
        }
        "signal" if me.voice&&me.device==channel&&to!=id=>{
            let peer=r.people.get_mut(&to).filter(|p|p.voice).ok_or(BAD)?;
            if peer.signals.len()>=12{return Err(LIMIT)}
            peer.signals.push_back(Signal{from:id.clone(),data:text});
        }
        _=>return Err(FORBIDDEN)
    }
    let me=r.people.get_mut(&id).ok_or(CLOSED)?;
    if action=="poll"&&me.device==channel{result.signals=me.signals.drain(..).collect();}
    result.linked=me.phone.is_some();
    result.me=id;result.host=r.host.clone();result.code=code;
    result.people=r.people.values().map(|p|Member{id:p.id.clone(),user:p.user.clone(),voice:p.voice,quiet:p.quiet,speaking:p.voice&&p.speaking.is_some_and(|t|t.elapsed().as_millis()<1700)}).collect();
    result.messages=r.messages.iter().cloned().collect();
    result.shared=r.shared;result.revision=r.revision;result.position=r.pos();result.playing=r.playing;
    Ok(Json(Reply::State(result)))
}

#[cfg(test)]
mod resolution {
    use super::*;
    use serde_json::{json,to_value};
    fn viewer(h:&Hub,user:&str)->HeaderMap{
        let mut headers=HeaderMap::new();
        headers.insert(header::AUTHORIZATION,format!("Bearer {user}").parse().unwrap());
        headers.insert("x-hostia-media-route","1".parse().unwrap());
        h.sessions.lock().unwrap().insert(user.into(),Principal{
            media_only:false,until:None,timer:timeouts::Timer::new(Default::default()),trusted:false,
            audio:None,playback:None,seen:Instant::now(),ip:None,user:user.into(),role:"viewer".into(),
            created:Instant::now(),browser:None,remote:false,
        });
        headers
    }
    #[tokio::test]
    async fn lookup_checks_access_without_joining_or_changing_playback(){
        let db=Connection::open_in_memory().unwrap();
        init(&db).unwrap();
        db.execute("INSERT INTO files(name,author,data) VALUES('clip.mp4','owner',x'01'),('other.mp4','owner',x'02')",[]).unwrap();
        let h=Arc::new(Hub{
            parties:Mutex::default(),security:security::Guard::load(&db).unwrap(),key:None,
            started:Instant::now(),db:Mutex::new(db),network:Mutex::default(),
            sessions:Mutex::default(),attempts:Mutex::default(),busy:Arc::new(tokio::sync::Semaphore::new(1)),
        });
        let host=viewer(&h,"host");
        let guest=viewer(&h,"guest");
        for (headers,id) in [(&host,1),(&guest,2)]{
            let movie=serde_json::from_value(json!({"source":"files","id":id})).unwrap();
            let _=cinema::open(State(h.clone()),headers.clone(),Json(movie)).await.unwrap();
        }
        let created=update(State(h.clone()),host,Json(Input{action:"create".into(),..Input::default()})).await.unwrap();
        let initial=to_value(created.0).unwrap();
        let code=initial["code"].as_str().unwrap();
        let old_key=principal(&h,&guest).unwrap().playback.unwrap().key;
        let result=update(State(h.clone()),guest.clone(),Json(Input{
            action:"resolve".into(),code:code.into(),..Input::default()
        })).await.unwrap();
        assert_eq!(to_value(result.0).unwrap(),json!({"movie":{"source":"files","id":1}}));
        assert_eq!(principal(&h,&guest).unwrap().playback.unwrap().key,old_key);
        assert_eq!(h.parties.lock().unwrap().0[code].people.len(),1);
        assert_eq!(resolve(&h,&HeaderMap::new(),code,"").err(),Some(BAD));
        assert_eq!(resolve(&h,&guest,code,"phone-ticket").err(),Some(BAD));
        assert_eq!(resolve(&h,&guest,"123","").err(),Some(BAD));
        let wrong=if code=="0000000000"{"0000000001"}else{"0000000000"};
        assert_eq!(resolve(&h,&guest,wrong,"").err(),Some(BAD));
        let restricted=viewer(&h,"restricted");
        h.sessions.lock().unwrap().get_mut("restricted").unwrap().media_only=true;
        assert_eq!(resolve(&h,&restricted,code,"").err(),Some(BAD));
        h.parties.lock().unwrap().0.get_mut(code).unwrap().blocked.insert("guest".into());
        assert_eq!(resolve(&h,&guest,code,"").err(),Some(BAD));
        h.sessions.lock().unwrap().remove("host");
        assert_eq!(resolve(&h,&guest,code,"").err(),Some(BAD));
        assert!(h.parties.lock().unwrap().0.is_empty());
    }
    #[test]
    fn code_guesses_are_limited_per_viewer(){
        let mut rooms=Rooms::default();
        for _ in 0..8{assert_eq!(rooms.lookup("0000000000","guest"),Err(BAD));}
        assert_eq!(rooms.lookup("0000000000","guest"),Err(LIMIT));
        assert_eq!(rooms.lookup("0000000000","other"),Err(BAD));
    }
}
