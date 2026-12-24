//! Android-only local import. No network route or account credentials.
use super::*;
use sha2::{Digest,Sha256};

fn store(db:&mut Connection,name:&str,bytes:&[u8])->Result<&'static str,Failure>{
    if !drive::valid(name) || name.trim()!=name || bytes.is_empty() || bytes.len()>32*1048576 ||
       !matches!(name.to_ascii_lowercase().rsplit('.').next(),Some("jpg"|"jpeg"|"webp"|"png")){
        return Ok("SKIP")
    }
    let digest=format!("{:x}",Sha256::digest(bytes));
    let tx=db.transaction().map_err(|_|INTERNAL)?;
    let Some(owner)=tx.query_row("SELECT user FROM owner WHERE id=1",[],|r|r.get::<_,String>(0)).optional().map_err(|_|INTERNAL)? else{return Ok("SETUP")};
    let existing=tx.query_row("SELECT id FROM folders WHERE creator=?1 AND name='Phone camera'",[&owner],|r|r.get::<_,i64>(0)).optional().map_err(|_|INTERNAL)?;
    let folder=if let Some(f)=existing{f}else{
        if tx.query_row("SELECT count(*) FROM folders",[],|r|r.get::<_,i64>(0)).map_err(|_|INTERNAL)?>=256{return Ok("FULL")}
        tx.execute("INSERT INTO folders(name,creator) VALUES('Phone camera',?1)",[&owner]).map_err(|_|INTERNAL)?;
        tx.last_insert_rowid()
    };
    if tx.query_row("SELECT EXISTS(SELECT 1 FROM grants WHERE folder=?1)",[folder],|r|r.get::<_,bool>(0)).map_err(|_|INTERNAL)?{return Ok("SHARED")}
    if tx.query_row("SELECT EXISTS(SELECT 1 FROM photo_hashes JOIN documents ON doc=id WHERE folder=?1 AND digest=?2)",params![folder,digest],|r|r.get::<_,bool>(0)).map_err(|_|INTERNAL)?{return Ok("DUPLICATE")}
    let (cap,used,count):(i64,i64,i64)=tx.query_row("SELECT cap,(SELECT coalesce(sum(size+coalesce(length(image),0)),0) FROM documents LEFT JOIN cinema_covers ON drive=1 AND video=documents.id WHERE folder=?1),(SELECT count(*) FROM documents) FROM folders WHERE id=?1",[folder],|r|Ok((r.get(0)?,r.get(1)?,r.get(2)?))).map_err(|_|INTERNAL)?;
    let len=bytes.len() as i64;
    if count>=4096 || (cap>0 && used+len>cap*1048576) || storage::used(&tx)?+len>storage::quota(&tx)?*1048576{return Ok("FULL")}
    tx.execute("INSERT INTO documents(folder,name,author,size,received) VALUES(?1,?2,?3,?4,?4)",params![folder,name,owner,len]).map_err(|_|INTERNAL)?;
    let id=tx.last_insert_rowid();
    for (i,part) in bytes.chunks(drive::CHUNK).enumerate(){
        tx.execute("INSERT INTO parts VALUES(?1,?2,?3)",params![id,i as i64,part]).map_err(|_|INTERNAL)?;
    }
    tx.execute("INSERT INTO photo_hashes VALUES(?1,?2)",params![id,digest]).map_err(|_|INTERNAL)?;
    tx.commit().map_err(|_|INTERNAL)?;
    Ok("SAVED")
}

#[cfg(target_os="android")]
pub fn listen(h:Shared)->std::io::Result<()>{
    use std::io::Read;
    let mut input=std::io::stdin().lock();
    loop{
        let mut header=[0;6];
        input.read_exact(&mut header)?;
        let n=u16::from_be_bytes([header[0],header[1]]) as usize;
        let size=u32::from_be_bytes(header[2..].try_into().unwrap()) as usize;
        if n>200||size>32*1048576{return Ok(())}
        let mut name=vec![0;n];
        let mut data=zeroize::Zeroizing::new(vec![0u8;size]);
        input.read_exact(&mut name)?;
        input.read_exact(&mut data)?;
        let status=match (std::str::from_utf8(&name),h.db.lock()){
            (Ok(name),Ok(mut db))=>store(&mut db,name,&data).unwrap_or("ERROR"),
            _=>"ERROR"
        };
        println!("IMPORT {status}");
    }
}

#[test]
fn local_camera_requires_owner_and_private_destination(){
    let mut db=Connection::open_in_memory().unwrap();
    init(&db).unwrap();
    assert_eq!(store(&mut db,"pic.jpg",b"test").unwrap(),"SETUP");
    db.execute("INSERT INTO owner VALUES(1,'Test','owner','test')",[]).unwrap();
    assert_eq!(store(&mut db,"pic.jpg",b"test").unwrap(),"SAVED");
    assert_eq!(store(&mut db,"other.jpg",b"test").unwrap(),"DUPLICATE");
    db.execute("INSERT INTO grants VALUES(1,'other',0)",[]).unwrap();
    assert_eq!(store(&mut db,"new.jpg",b"new").unwrap(),"SHARED");
    db.execute("DELETE FROM grants",[]).unwrap();
    db.execute("UPDATE folders SET cap=1",[]).unwrap();
    assert_eq!(store(&mut db,"new.jpg",&vec![1;1048576]).unwrap(),"FULL");
    assert_eq!(storage::used(&db).unwrap(),4);
}
