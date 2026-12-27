use rand::RngCore;
use super::*;
use std::fs;
use zeroize::Zeroizing;
fn secret(s:&str)->Key{Arc::new(Zeroizing::new(s.to_owned()))}
fn read(path:&std::path::Path,k:&Key)->Connection{
    let db=Connection::open_with_flags(path,rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY).unwrap();
    key_connection(&db,k).unwrap();
    db
}
fn check_sample(db:&Connection){
    assert_eq!(db.query_row("SELECT live,draft FROM sites WHERE published=1",[],|r|Ok((r.get::<_,Vec<u8>>(0)?,r.get::<_,Vec<u8>>(1)?))).unwrap(),(b"live".to_vec(),b"draft".to_vec()));
    assert_eq!(db.query_row("SELECT body FROM messages",[],|r|r.get::<_,String>(0)).unwrap(),"saved chat");
    let row:(String,String,String,i64)=db.query_row("SELECT owner.user,people.role,files.name,settings.quota FROM owner,people,files,settings",[],|r|Ok((r.get(0)?,r.get(1)?,r.get(2)?,r.get(3)?))).unwrap();
    assert_eq!(row,("test-owner".into(),"viewer".into(),"sample.txt".into(),256));
    assert_eq!(db.query_row("SELECT data FROM files",[],|r|r.get::<_,Vec<u8>>(0)).unwrap(),b"sample backup content");
}
#[test]
fn upgrade_and_restore(){
    let dir=std::env::temp_dir().join(format!("hostia-test-{:016x}",OsRng.next_u64()));
    fs::create_dir(&dir).unwrap();
    let file=dir.join("hub.sqlite3");
    let key=secret("Données ' sample passphrase 17");
    let wrong=secret("wrong passphrase for test");
    let src=Connection::open(&file).unwrap();
    init(&src).unwrap();
    src.execute_batch("INSERT INTO owner VALUES(1,'Demo hub','test-owner','hash');
        INSERT INTO people(user,role,hash) VALUES('example','viewer','hash');
        UPDATE settings SET quota=256;
        INSERT INTO messages(room,sender,body,nonce) VALUES(1,'test-owner','saved chat','fixture');").unwrap();
    src.execute("INSERT INTO files(name,author,data) VALUES('sample.txt','test-owner',?1)",[b"sample backup content".as_slice()]).unwrap();
    src.execute("INSERT INTO sites(title,live,draft,published) VALUES('Example',?1,?2,1)",params![b"live".as_slice(),b"draft".as_slice()]).unwrap();
    drop(src);
    let backups=dir.join("Backups");
    crate::backups::snapshot(&backups,false,None).unwrap();
    migrate(&file,&key).unwrap();
    assert!(protected(&file).unwrap());
    assert!(migrate(&file,&key).is_err());
    let retry=Connection::open(&file).unwrap();
    assert!(key_connection(&retry,&wrong).is_err());
    drop(retry);
    check_sample(&read(&file,&key));
    let old=fs::read_dir(&dir).unwrap().flatten().find(|e|e.file_name().to_string_lossy().starts_with("before-protection-")).unwrap().path();
    assert!(!protected(&old).unwrap());
    check_sample(&Connection::open(old).unwrap());
    crate::backups::snapshot(&backups,false,Some(&key)).unwrap();
    fs::write(backups.join("daily.enabled"),b"1").unwrap();
    crate::backups::snapshot(&backups,true,Some(&key)).unwrap();
    let mut checked=0;
    for entry in fs::read_dir(&backups).unwrap().flatten(){
        let p=entry.path();
        if p.extension().is_some_and(|e|e=="sqlite3") && protected(&p).unwrap(){
            let bytes = fs::read(&p).unwrap();
            assert!(inspect(&p, None).is_err());
            assert!(inspect(&p, Some(&wrong)).is_err());
            let report = inspect(&p, Some(&key)).unwrap();
            assert!(report.encrypted);
            assert_eq!((report.users, report.files, report.documents), (1, 1, Some(0)));
            assert_eq!(fs::read(&p).unwrap(), bytes);
            if checked == 0 {
                assert!(restore_separate(&p,&backups,Some(&wrong),false).is_err());
                let (recovered,output)=restore_separate(&p,&backups,Some(&key),false).unwrap();
                assert!(recovered.encrypted && output.is_none());
                assert_eq!(fs::read(&p).unwrap(),bytes);
                let clean = dir.join("clean");
                fs::create_dir(&clean).unwrap();
                let live = clean.join("hub.sqlite3");
                let stage = clean.join("restore-test.part");
                fs::write(&stage, &bytes[..bytes.len()/2]).unwrap();
                assert!(install_phone_backup(&stage, &live, &key).is_err());
                fs::copy(&p, &stage).unwrap();
                assert!(install_phone_backup(&stage, &live, &wrong).is_err());
                assert!(!live.exists());
                let journal = clean.join("hub.sqlite3-journal");
                fs::write(&journal, b"pending").unwrap();
                assert!(install_phone_backup(&stage, &live, &key).is_err());
                fs::remove_file(journal).unwrap();
                install_phone_backup(&stage, &live, &key).unwrap();
                #[cfg(target_os="linux")]
                assert!(!stage.exists());
                #[cfg(not(target_os="linux"))]
                fs::remove_file(&stage).unwrap();
                check_sample(&read(&live, &key));
                let current = fs::read(&live).unwrap();
                fs::copy(&p, &stage).unwrap();
                assert!(install_phone_backup(&stage, &live, &key).is_err());
                assert_eq!(current, fs::read(&live).unwrap());
                assert_eq!(bytes, fs::read(&p).unwrap());
            }
            let restored=dir.join("restored.sqlite3");
            fs::copy(p,&restored).unwrap();
            check_sample(&read(&restored,&key));
            checked+=1;
        }
    }
    assert_eq!(checked,2);
    #[cfg(unix)]
    {
        let alias = dir.join("alias");
        std::os::unix::fs::symlink(&backups, &alias).unwrap();
        let real = fs::read_dir(&backups).unwrap().flatten().map(|e| e.path())
            .find(|p| p.extension().is_some_and(|e| e == "sqlite3")).unwrap();
        inspect(&alias.join(real.file_name().unwrap()), Some(&key)).unwrap();
        let shortcut = dir.join("shortcut.sqlite3");
        std::os::unix::fs::symlink(&real, &shortcut).unwrap();
        assert!(inspect(&shortcut, Some(&key)).is_err());
    }
    let fresh=dir.join("fresh.sqlite3");
    migrate(&fresh,&key).unwrap();
    let db=read(&fresh,&key);
    assert_eq!(db.query_row("SELECT count(*) FROM owner",[],|r|r.get::<_,i64>(0)).unwrap(),0);
    drop(db);
    fs::remove_dir_all(dir).unwrap();
}

#[test]
fn drive_parts_in_backups() {
    let dir = std::env::temp_dir().join(format!("hostia-parts-{:016x}", OsRng.next_u64()));
    fs::create_dir(&dir).unwrap();
    let file = dir.join("hub.sqlite3");
    let db = Connection::open(&file).unwrap();
    init(&db).unwrap();
    db.execute_batch("INSERT INTO owner VALUES(1,'Hub','owner','hash');
        INSERT INTO folders(name,creator) VALUES('Trip','owner');
        INSERT INTO documents(folder,name,author,size,received) VALUES
            (1,'done','owner',1048579,1048579),
            (1,'partial','owner',1048579,1048576),
            (1,'starting','owner',5,0);
        INSERT INTO parts VALUES(1,0,zeroblob(1048576)),(1,1,x'010203'),(2,0,zeroblob(1048576));").unwrap();
    assert_eq!(inspect(&file,None).unwrap().documents,Some(1));
    let backups = dir.join("Backups");
    crate::backups::snapshot(&backups,false,None).unwrap();
    for damage in [
        "DELETE FROM parts WHERE doc=1 AND part=0",
        "UPDATE parts SET part=2 WHERE doc=1 AND part=1",
        "UPDATE parts SET bytes=x'01' WHERE doc=1 AND part=1",
        "UPDATE documents SET received=1 WHERE id=2",
        "UPDATE documents SET folder=42 WHERE id=1",
        "DELETE FROM documents WHERE id=1",
        "DROP TABLE documents",
    ] {
        let broken = dir.join("broken.sqlite3");
        fs::copy(&file,&broken).unwrap();
        let copy = Connection::open(&broken).unwrap();
        copy.execute(damage,[]).unwrap();
        assert_eq!(copy.query_row("PRAGMA integrity_check",[],|r|r.get::<_,String>(0)).unwrap(),"ok");
        drop(copy);
        assert!(inspect(&broken,None).is_err(),"{damage}");
        assert!(install_backup(&broken,&dir.join("restored"),None,false).is_err());
        assert!(!dir.join("restored").exists());
        fs::remove_file(broken).unwrap();
    }
    db.execute("DELETE FROM parts WHERE doc=2",[]).unwrap();
    let error = crate::backups::snapshot(&backups,false,None).unwrap_err();
    assert!(error.1.contains("Drive records"));
    assert_eq!(fs::read_dir(&backups).unwrap().count(),1);
    drop(db);
    fs::remove_dir_all(dir).unwrap();
}
