//! A paired receiver can only send input to an owner-started, disposable browser.
use super::*;
use std::{io::{Read,Write},process::{Command,Stdio},sync::mpsc};

pub(super) struct Control {
    pub tx:mpsc::SyncSender<Input>,
    pub pulse:Instant,
}
#[derive(Serialize,Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Input {
    action:String,
    #[serde(default)] x:u16,
    #[serde(default)] y:u16,
    #[serde(default)] text:String,
}
impl Input {
    fn valid(&self)->bool{
        self.x<1280 && self.y<720 && self.text.len()<=2048 &&
        !self.text.chars().any(char::is_control) &&
        matches!(self.action.as_str(),"click"|"context"|"type"|"go"|"back"|"forward"|"enter"|"erase"|"play"|"up"|"down"|"new"|"next"|"close"|"bookmark"|"saved"|"fullscreen"|"reload"|"move"|"hide"|"search"|"previous10"|"next10"|"mute")
    }
}
fn engine()->Option<(std::path::PathBuf,std::path::PathBuf)>{
    let p=std::env::current_exe().ok()?.parent()?.join("TV-Browser");
    let node=p.join(if cfg!(windows){"node.exe"}else{"node"});
    let js=p.join("browser.cjs");
    (node.is_file()&&js.is_file()).then_some((node,js))
}
pub fn available()->bool{engine().is_some()}

pub async fn input(State(h):State<Shared>,headers:HeaderMap,Path(code):Path<String>,Json(value):Json<Input>)->Result<StatusCode,Failure>{
    if !value.valid(){return Err((StatusCode::BAD_REQUEST,"Unsupported TV action."))}
    access(&h,&headers,true,|rooms|{
        let room=rooms.0.get_mut(&code).ok_or(GONE)?;
        if room.tv!=token(&headers){return Err(FORBIDDEN)}
        if let Some(remote)=room.remote.as_mut(){
            remote.push(value.action,value.x,value.y,value.text)?;
            return Ok(StatusCode::NO_CONTENT)
        }
        if matches!(value.action.as_str(),"move"|"hide"|"search"|"previous10"|"next10"|"mute"){return Err(FORBIDDEN)}
        room.control.as_ref().ok_or(GONE)?.tx.try_send(value).map_err(|_|LIMIT)?;
        Ok(StatusCode::NO_CONTENT)
    })
}
pub async fn pulse(State(h):State<Shared>,headers:HeaderMap,Path(code):Path<String>)->Result<StatusCode,Failure>{
    access(&h,&headers,false,|rooms|{
        let room=rooms.0.get_mut(&code).ok_or(GONE)?;
        if room.sender.as_deref()!=Some(token(&headers)){return Err(FORBIDDEN)}
        room.control.as_mut().ok_or(GONE)?.pulse=Instant::now();
        Ok(StatusCode::NO_CONTENT)
    })
}
pub async fn start(State(h):State<Shared>,headers:HeaderMap,Path(code):Path<String>)->Result<StatusCode,Failure>{
    owner(&h,&headers)?;
    let (node,script)=engine().ok_or((StatusCode::SERVICE_UNAVAILABLE,"Install the TV Browser files beside the hub."))?;
    let (tx,rx)=mpsc::sync_channel(16);
    access(&h,&headers,false,|rooms|{
        if rooms.0.values().any(|r|r.control.is_some()){return Err((StatusCode::CONFLICT,"A TV browser is already open."))}
        let room=rooms.0.get_mut(&code).ok_or(GONE)?;
        if !room.interactive || room.sender.is_some(){return Err(FORBIDDEN)}
        room.sender=Some(token(&headers).into());
        room.control=Some(Control{tx,pulse:Instant::now()});
        Ok(())
    })?;
    std::thread::spawn(move||{
        let mut command=Command::new(node);
        command.current_dir(script.parent().unwrap()).arg(script).stdin(Stdio::piped()).stdout(Stdio::piped()).stderr(Stdio::null()).env_clear();
        for name in ["SystemRoot","TEMP","TMP","USERPROFILE","LOCALAPPDATA","ProgramFiles","ProgramFiles(x86)","PATH","HOME","LANG"]{
            if let Some(v)=std::env::var_os(name){command.env(name,v);}
        }
        #[cfg(windows)] {use std::os::windows::process::CommandExt;command.creation_flags(0x08000000);}
        if let Ok(mut child)=command.spawn(){
            let mut output=child.stdout.take().unwrap();
            let mut pipe=child.stdin.take().unwrap();
            let mut last=Instant::now();
            loop {
                let mut size=[0;4];
                if output.read_exact(&mut size).is_err(){break}
                let len=u32::from_be_bytes(size) as usize;
                if !(3..=1048576).contains(&len){break}
                let mut image=vec![0;len];
                if output.read_exact(&mut image).is_err()||!image.starts_with(&[255,216,255]){break}
                let result=access(&h,&headers,false,|rooms|{
                    let r=rooms.0.get_mut(&code).ok_or(GONE)?;
                    if r.sender.as_deref()!=Some(token(&headers))||r.control.as_ref().is_none_or(|c|c.pulse.elapsed().as_secs()>15){return Err(GONE)}
                    r.frame=Some((Instant::now(),Bytes::from(image)));
                    Ok(())
                });
                if result.is_err(){break}
                let actions:Vec<_>=rx.try_iter().take(8).collect();
                if !actions.is_empty(){last=Instant::now()}
                if last.elapsed().as_secs()>1800||serde_json::to_writer(&mut pipe,&actions).is_err()||pipe.write_all(b"\n").is_err(){break}
            }
            drop(pipe);
            for _ in 0..20{if matches!(child.try_wait(),Ok(Some(_))){break}std::thread::sleep(Duration::from_millis(100));}
            let _=child.kill();let _=child.wait();
        }
        if let Ok(mut network)=h.network.lock(){if let Some(n)=network.as_mut(){n.cast.0.remove(&code);}}
    });
    Ok(StatusCode::NO_CONTENT)
}
#[cfg(test)]
mod tests{
    use super::*;
    #[test]fn bounded_tv_controls(){
        let mut i=Input{action:"click".into(),x:1279,y:719,text:String::new()};
        assert!(i.valid());i.y=720;assert!(!i.valid());i.y=0;i.action="script".into();assert!(!i.valid());
        i.action="go".into();i.text="x".repeat(2049);assert!(!i.valid());
    }
}
