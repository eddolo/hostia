use rand::RngCore;
use super::*;
use std::{fs,io::Read,path::Path};
use rusqlite::{ffi,OpenFlags};
use zeroize::Zeroizing;

pub type Key=Arc<Zeroizing<String>>;
type ResultBox<T>=Result<T,Box<dyn std::error::Error>>;
const FAIL:&str="Cannot open the hub. Check the unlock passphrase and database. No new hub was created.";

pub fn protected(path:&Path)->std::io::Result<bool>{
    let mut f=fs::File::open(path)?;
    let mut header=[0u8;16];
    f.read_exact(&mut header)?;
    Ok(&header!=b"SQLite format 3\0")
}
pub fn key_connection(db:&Connection,key:&Key)->ResultBox<()> {
    let bytes=key.as_bytes();
    // SQLCipher takes a byte count, so the passphrase never enters an SQL statement.
    let size=i32::try_from(bytes.len())?;
    if size==0{return Err(FAIL.into())}
    let rc=unsafe{ffi::sqlite3_key(db.handle(),bytes.as_ptr().cast(),size)};
    if rc!=ffi::SQLITE_OK{return Err(FAIL.into())}
    let _:String=db.query_row("PRAGMA cipher_version",[],|r|r.get(0))?;
    db.query_row("SELECT count(*) FROM sqlite_master",[],|_|Ok(())).map_err(|_|FAIL)?;
    db.execute_batch("PRAGMA temp_store=MEMORY;")?;
    Ok(())
}
fn prompt(message:&str)->ResultBox<Key>{
    let value=Zeroizing::new(rpassword::prompt_password(message)?);
    Ok(Arc::new(value))
}
#[cfg(target_os="android")]
fn phone_key()->ResultBox<Key>{
    let mut line=Zeroizing::new(String::new());
    std::io::stdin().read_line(&mut line)?;
    if line.pop()!=Some('\n') || !(16..=128).contains(&line.chars().count()) || line.trim().is_empty() || line.contains(['\r','\0']) {
        return Err(FAIL.into())
    }
    Ok(Arc::new(line))
}

#[cfg(target_os="android")]
pub fn restore_phone(file: &Path) -> ResultBox<()> {
    let key = phone_key()?;
    let name = std::env::args().nth(2).ok_or(FAIL)?;
    if !name.starts_with("restore-") || !name.ends_with(".part")
        || !name.bytes().all(|c| c.is_ascii_alphanumeric() || c == b'-' || c == b'.') {
        return Err(FAIL.into());
    }
    // Android can expose the app directory through /data/user/0. Resolve
    // that parent before both SQLite opens, retaining NOFOLLOW on the file.
    let staged = file.parent().ok_or(FAIL)?.canonicalize()?.join(name);
    install_phone_backup(&staged, file, &key)
}

// The Android picker has copied the document to private storage. Only a
// verified, closed database can acquire the live name. Never overwrite it.
#[cfg(any(test, target_os="android"))]
fn install_phone_backup(staged: &Path, file: &Path, key: &Key) -> ResultBox<()> {
    install_backup(staged, file, Some(key), true)
}

// Restore only to a fresh child of the hub's own backup directory.
// The request never supplies a destination or a database to overwrite.
pub(crate) fn restore_separate(source:&Path,root:&Path,key:Option<&Key>,keep:bool)
    -> Result<(Inspection,Option<String>),Failure>
{
    let failed=(StatusCode::UNPROCESSABLE_ENTITY,"Could not restore a separate copy. Check free space, file integrity and permissions. The running hub was not replaced.");
    if !fs::symlink_metadata(root).is_ok_and(|m|m.is_dir()) {return Err(failed)}
    for suffix in ["-wal","-shm","-journal"] {
        let mut side=source.as_os_str().to_owned();
        side.push(suffix);
        if Path::new(&side).try_exists().map_err(|_|failed)? {return Err(failed)}
    }
    let dir=root.join(format!("Recovered-{}",pairing::random(12)));
    let builder=fs::DirBuilder::new();
    #[cfg(unix)]
    let mut builder=builder;
    #[cfg(unix)] {
        use std::os::unix::fs::DirBuilderExt;
        builder.mode(0o700);
    }
    builder.create(&dir).map_err(|_|failed)?;
    let staged=dir.join("restore-backup.part");
    let file=dir.join("hub.sqlite3");
    let result=(|| -> ResultBox<Inspection>{
        let mut input=fs::File::open(source)?;
        let size=input.metadata()?.len();
        let mut output=fs::File::create_new(&staged)?;
        if std::io::copy(&mut input.by_ref().take(size),&mut output)?!=size||input.metadata()?.len()!=size {
            return Err(FAIL.into())
        }
        output.sync_all()?;
        drop(output);
        install_backup(&staged,&file,key,key.is_some())?;
        inspect(&file,key)
    })();
    // Remove only known outputs, never recursively discard an unexpected file.
    let retain=keep&&result.is_ok();
    let mut clean=true;
    for name in ["restore-backup.part","hub.sqlite3"] {
        for suffix in ["-journal","-wal","-shm",""] {
            if retain&&name=="hub.sqlite3"&&suffix.is_empty(){continue}
            if let Err(e)=fs::remove_file(dir.join(format!("{name}{suffix}"))){
                if e.kind()!=std::io::ErrorKind::NotFound{clean=false}
            }
        }
    }
    if !retain&&fs::remove_dir(&dir).is_err(){clean=false}
    if !clean{return Err((StatusCode::INTERNAL_SERVER_ERROR,"Cleanup incomplete. Inspect the Recovered folder under Backups before retrying. The running hub was not replaced."))}
    Ok((result.map_err(|_|failed)?,retain.then(||dir.display().to_string())))
}

fn install_backup(staged: &Path, file: &Path, key: Option<&Key>, encrypted: bool) -> ResultBox<()> {
    if file.try_exists()? || inspect(staged, key)?.encrypted != encrypted {
        return Err(FAIL.into());
    }
    for suffix in ["-wal", "-journal", "-shm"] {
        if file.with_file_name(format!("hub.sqlite3{suffix}")).try_exists()? {
            return Err(FAIL.into());
        }
    }
    let resolved = staged.parent().ok_or(FAIL)?.canonicalize()?.join(staged.file_name().ok_or(FAIL)?);
    let db = Connection::open_with_flags(resolved,
        OpenFlags::SQLITE_OPEN_READ_WRITE | OpenFlags::SQLITE_OPEN_NOFOLLOW)?;
    if let Some(key) = key { key_connection(&db, key)?; }
    db.execute_batch("PRAGMA trusted_schema=OFF; PRAGMA journal_mode=DELETE;")?;
    crate::init(&db)?;
    db.execute_batch("PRAGMA secure_delete=ON; DELETE FROM local_devices; DELETE FROM home_viewers; DELETE FROM transfers; DELETE FROM owner_recovery;")?;
    db.close().map_err(|(_, error)| error)?;
    inspect(staged, key)?;
    fs::OpenOptions::new().write(true).open(staged)?.sync_all()?;
    #[cfg(any(target_os="android",target_os="linux"))]
    {
        // Android app storage disallows hard links. Use the kernel operation
        // directly because older Android C libraries lack a renameat2 wrapper.
        use std::{ffi::CString, os::unix::ffi::OsStrExt};
        let from = CString::new(staged.as_os_str().as_bytes())?;
        let to = CString::new(file.as_os_str().as_bytes())?;
        const NO_REPLACE: libc::c_uint = 1;
        // Both path strings stay alive for this call. Fail closed on older kernels.
        if unsafe { libc::syscall(libc::SYS_renameat2, libc::AT_FDCWD, from.as_ptr(),
                                  libc::AT_FDCWD, to.as_ptr(), NO_REPLACE) } != 0 {
            return Err(std::io::Error::last_os_error().into());
        }
    }
    #[cfg(not(any(target_os="android",target_os="linux")))]
    fs::hard_link(staged, file)?;
    Ok(())
}

#[cfg(target_os="android")]
pub fn phone(path:&Path)->ResultBox<(Connection,Option<Key>)>{
    let key=phone_key()?;
    if !path.try_exists()? { migrate(path,&key)?; }
    if !protected(path)? { return Err(FAIL.into()) }
    let db=Connection::open_with_flags(path,OpenFlags::SQLITE_OPEN_READ_WRITE)?;
    key_connection(&db,&key)?;
    db.query_row("SELECT count(*) FROM owner",[],|_|Ok(())).map_err(|_|FAIL)?;
    Ok((db,Some(key)))
}
#[cfg(not(target_os="android"))]
pub fn open(path:&Path)->ResultBox<(Connection,Option<Key>)>{
    if !path.try_exists()? || !protected(path)?{
        return Ok((Connection::open(path)?,None))
    }
    open_encrypted(path)
}
#[cfg(not(target_os="android"))]
pub fn open_encrypted(path:&Path)->ResultBox<(Connection,Option<Key>)>{
    println!("Hostia is locked. Typing is hidden. Enter the hub passphrase, not your account password.");
    #[cfg(windows)]
    let key=if std::env::args().nth(1).as_deref()==Some("--desktop"){
        use std::io::{BufRead,Write};
        let mut out=std::io::stdout().lock();
        writeln!(out,"HOSTIA_UNLOCK")?;
        out.flush()?;
        let mut value=Zeroizing::new(String::new());
        std::io::stdin().lock().take(2049).read_line(&mut value)?;
        if value.pop()!=Some('\n') || value.contains(['\r','\0']) || value.is_empty(){return Err(FAIL.into())}
        Arc::new(value)
    }else{prompt("Unlock hub: ")?};
    #[cfg(not(windows))]
    let key=prompt("Unlock hub: ")?;
    let db=Connection::open_with_flags(path,OpenFlags::SQLITE_OPEN_READ_WRITE)?;
    key_connection(&db,&key)?;
    db.query_row("SELECT count(*) FROM owner",[],|_|Ok(())).map_err(|_|FAIL)?;
    Ok((db,Some(key)))
}
pub fn protect(path:&Path)->ResultBox<()>{
    if path.try_exists()? {
        if protected(path)?{return Err("Already protected or unreadable. Start the hub normally to unlock.".into())}
        let db=Connection::open_with_flags(path,OpenFlags::SQLITE_OPEN_READ_ONLY)?;
        let hash:Option<String>=db.query_row("SELECT hash FROM owner WHERE id=1",[],|r|r.get(0)).optional()?;
        if let Some(hash)=hash {
            let pass=prompt("Current owner account password: ")?;
            let hash=PasswordHash::new(&hash).map_err(|_|"Cannot read the owner record.")?;
            Argon2::default().verify_password(pass.as_bytes(),&hash).map_err(|_|"Owner password incorrect.")?;
        }
    }
    println!("Save a separate 16-128 character unlock passphrase in a password manager.");
    println!("You will need it on every startup and for all future backups. No reset is available.");
    println!("Existing backups and the original rollback copy will remain unencrypted.");
    let key=prompt("New hub passphrase: ")?;
    if !(16..=128).contains(&key.chars().count()) || key.trim().is_empty() || key.contains('\0'){
        return Err("Invalid passphrase length or contents.".into())
    }
    if key!=prompt("Repeat hub passphrase: ")?{return Err("Passphrases did not match.".into())}
    migrate(path,&key)?;
    println!("Protection verified. Start the hub normally to unlock your hub.");
    Ok(())
}
fn migrate(path:&Path,key:&Key)->ResultBox<()>{
    let dir=path.parent().ok_or("Missing data folder")?;
    let staging=dir.join(format!("protect-{:016x}.partial",OsRng.next_u64()));
    let original=path.try_exists()?;
    if original&&protected(path)?{return Err("Cannot convert an encrypted database twice.".into())}
    fs::File::create_new(&staging)?;
    let result=(||->ResultBox<()>{
        if original {
            let src=Connection::open_with_flags(path,OpenFlags::SQLITE_OPEN_READ_WRITE)?;
            src.execute_batch("PRAGMA temp_store=MEMORY;")?;
            let check:String=src.query_row("PRAGMA integrity_check",[],|r|r.get(0))?;
            if check!="ok"{return Err("Source integrity check failed.".into())}
            src.execute("ATTACH DATABASE ?1 AS secured KEY ?2",params![staging.to_str().ok_or("Invalid path")?,key.as_str()])?;
            src.query_row("SELECT sqlcipher_export('secured')",[],|_|Ok(()))?;
            src.execute_batch("DETACH DATABASE secured;")?;
            src.close().map_err(|(_,e)|e)?;
        }else{
            let db=Connection::open(&staging)?;
            key_connection(&db,key)?;
            init(&db)?;
            db.close().map_err(|(_,e)|e)?;
        }
        if !protected(&staging)?{return Err("Could not verify encrypted storage.".into())}
        let verify=Connection::open_with_flags(&staging,OpenFlags::SQLITE_OPEN_READ_WRITE)?;
        key_connection(&verify,key)?;
        let check:String=verify.query_row("PRAGMA integrity_check",[],|r|r.get(0))?;
        if check!="ok"{return Err("Converted database failed integrity check.".into())}
        verify.query_row("SELECT count(*) FROM owner",[],|_|Ok(()))?;
        verify.close().map_err(|(_,e)|e)?;
        if original{
            for suffix in ["hub.sqlite3-wal","hub.sqlite3-shm","hub.sqlite3-journal"]{
                if dir.join(suffix).try_exists()?{return Err("SQLite side files remain. Stop all hubs, reopen normally and shut down cleanly; do not delete side files.".into())}
            }
            let saved=dir.join(format!("before-protection-{:016x}.sqlite3",OsRng.next_u64()));
            fs::hard_link(path,&saved)?;
            println!("Move this plaintext rollback copy to protected storage after verifying your hub:\n{}",saved.display());
        }else if path.try_exists()?{return Err("A database appeared during setup. Restart Hostia.".into())}
        fs::rename(&staging,path)?;
        Ok(())
    })();
    if result.is_err(){let _=fs::remove_file(&staging);}
    result
}

#[cfg(test)]
#[path="vault_tests.rs"]
mod tests;

#[cfg(not(target_os="android"))]
pub fn check_interrupted(file: &Path) -> ResultBox<()> {
    if !file.try_exists()? && file.with_file_name("restore-backup.part").try_exists()? {
        return Err("Interrupted restore. Keep the original backup. Move the incomplete data folder aside and retry Restore backup before starting a hub.".into())
    }
    Ok(())
}

#[cfg(not(target_os="android"))]
pub fn restore_saved(file: &Path) -> ResultBox<()> {
    use std::io::{self, Write};
    let dir = file.parent().ok_or(FAIL)?;
    check_interrupted(file)?;
    if fs::read_dir(dir)?.next().transpose()?.is_some() {
        return Err("Restore needs an empty data folder. Preserve the whole existing folder and use a fresh profile.".into())
    }
    let source = match std::env::args_os().nth(2) {
        Some(path) => std::path::PathBuf::from(path),
        None => {
            println!("Paste the full path of a trusted completed .sqlite3 backup.");
            let mut input = String::new();
            io::stdin().read_line(&mut input)?;
            input.trim().trim_matches('"').into()
        }
    };
    if !source.is_absolute() || source.extension().is_none_or(|ext| ext != "sqlite3")
        || !fs::symlink_metadata(&source)?.is_file() {
        return Err("Choose a regular .sqlite3 file using its absolute path.".into())
    }
    for suffix in ["-wal", "-shm", "-journal"] {
        let mut side = source.as_os_str().to_owned();
        side.push(suffix);
        if Path::new(&side).try_exists()? {
            return Err("Database side files found. Select a completed backup from Backups.".into())
        }
    }
    let mut input = fs::File::open(&source)?;
    let size = input.metadata()?.len();
    let staged = dir.join("restore-backup.part");
    let mut output = fs::File::create_new(&staged)?;
    let result = (move || -> ResultBox<()> {
        if io::copy(&mut input, &mut output)? != size || input.metadata()?.len() != size {
            return Err("Backup changed during restore. Keep it unchanged and retry.".into())
        }
        output.sync_all()?;
        drop(output);
        let encrypted = protected(&staged)?;
        let key = if encrypted { Some(prompt("Backup passphrase (typing is hidden): ")?) } else { None };
        let report = inspect(&staged, key.as_ref())?;
        println!("Verified {} backup with one owner, {} other accounts and {} shared files.",
            if encrypted {"encrypted"} else {"UNENCRYPTED"}, report.users, report.files);
        println!("Type RESTORE to install this copy into {}. Press Enter to cancel.", dir.display());
        io::stdout().flush()?;
        let mut confirmation = String::new();
        io::stdin().read_line(&mut confirmation)?;
        if confirmation.trim() != "RESTORE" { return Err("Restore cancelled.".into()) }
        for entry in fs::read_dir(dir)? {
            if entry?.path() != staged { return Err("Data folder changed. Restore cancelled.".into()) }
        }
        install_backup(&staged, file, key.as_ref(), encrypted)?;
        println!("Restore complete. Start Hostia and verify your accounts and files before enabling sharing.");
        Ok(())
    })();
    for suffix in ["-journal","-shm","-wal",""] {
        let part = dir.join(format!("restore-backup.part{suffix}"));
        if let Err(e) = fs::remove_file(&part) {
            if e.kind() != io::ErrorKind::NotFound { eprintln!("Could not clean up {}. Preserve the folder and inspect it before retrying.",part.display()); }
        }
    }
    result
}

pub fn check_saved()->ResultBox<()>{
    println!("Paste the full path of a completed .sqlite3 backup and press Enter.");
    let mut input=String::new();
    std::io::stdin().read_line(&mut input)?;
    let file=Path::new(input.trim().trim_matches('"'));
    if file.extension().and_then(|s|s.to_str())!=Some("sqlite3")||!file.is_file(){
        return Err("Select a completed .sqlite3 file, not a folder or partial copy.".into())
    }
    let key = if protected(file)? {
        Some(prompt("Backup passphrase (typing is hidden): ")?)
    } else { None };
    let Inspection { encrypted, users, files, documents } = inspect(file, key.as_ref())?;
    if let Some(count) = documents {
        println!("{count} completed Drive files outside the recycle bin.");
    }
    println!("Integrity check passed. {}. Owner present, {} other accounts, {} shared files.",
        if encrypted {"Encrypted"}else{"Unencrypted"},users,files);
    println!("No restore was performed. Confirm the contents in a separate test profile before relying on the copy.");
    Ok(())
}

#[derive(Serialize)]
pub struct Inspection {
    encrypted: bool,
    users: i64,
    files: i64,
    documents: Option<i64>,
}

// SQLite integrity_check verifies the database structure, but a missing
// upload part is still valid SQL. Check each saved prefix, including trash.
// The (doc,part) primary key makes count + bounds sufficient for continuity.
pub(crate) fn check_drive(db: &Connection) -> ResultBox<()> {
    let invalid: bool = db.query_row(
        "SELECT EXISTS(
            SELECT 1 FROM documents d LEFT JOIN folders f ON d.folder=f.id
            WHERE f.id IS NULL OR typeof(d.size)!='integer' OR typeof(d.received)!='integer'
               OR d.size<1 OR d.received<0 OR d.received>d.size
               OR (d.received<d.size AND d.received%?1!=0)
               OR (SELECT count(*) FROM parts WHERE doc=d.id)
                    != d.received/?1 + (d.received%?1!=0)
        ) OR EXISTS(
            SELECT 1 FROM parts p LEFT JOIN documents d ON p.doc=d.id
            WHERE d.id IS NULL OR typeof(p.part)!='integer' OR p.part<0
               OR p.part>=d.received/?1 + (d.received%?1!=0)
               OR typeof(p.bytes)!='blob' OR length(p.bytes)!=min(?1,d.received-p.part*?1)
        )", [crate::drive::CHUNK as i64], |r| r.get(0))?;
    if invalid {
        return Err("Drive records are incomplete. Keep the original and check another backup.".into());
    }
    Ok(())
}

pub fn inspect(file: &Path, key: Option<&Key>) -> ResultBox<Inspection> {
    // macOS temp folders can start at /var, an alias of /private/var.
    // Resolve the parent only. Never resolve a link in place of the backup.
    let parent = file.parent().filter(|p| !p.as_os_str().is_empty()).unwrap_or(Path::new("."));
    let path = parent.canonicalize()?.join(file.file_name().ok_or(FAIL)?);
    if !fs::symlink_metadata(&path)?.is_file() { return Err(FAIL.into()); }
    let encrypted = protected(&path)?;
    let db = Connection::open_with_flags(&path,
        OpenFlags::SQLITE_OPEN_READ_ONLY | OpenFlags::SQLITE_OPEN_NOFOLLOW)?;
    if encrypted { key_connection(&db, key.ok_or(FAIL)?)?; }
    db.execute_batch("PRAGMA trusted_schema=OFF; PRAGMA query_only=ON; BEGIN;")?;
    let result:String=db.query_row("PRAGMA integrity_check",[],|r|r.get(0))?;
    if result!="ok"{return Err("Integrity check failed. Do not restore this copy.".into())}
    let (owners,users,files):(i64,i64,i64)=db.query_row(
        "SELECT (SELECT count(*) FROM owner),(SELECT count(*) FROM people),(SELECT count(*) FROM files)",[],
        |r|Ok((r.get(0)?,r.get(1)?,r.get(2)?)))?;
    if owners!=1{return Err("No single Hostia owner found. Check that this is the correct backup.".into())}
    let drive:bool=db.query_row("SELECT EXISTS(SELECT 1 FROM sqlite_master WHERE type='table' AND name='documents')",[],|r|r.get(0))?;
    if !drive && db.table_exists(None, "parts")? {
        return Err("Drive records are incomplete. Keep the original and check another backup.".into());
    }
    let documents = if drive {
        check_drive(&db)?;
        Some(db.query_row("SELECT count(*) FROM documents WHERE trash=0 AND received=size", [], |r| r.get(0))?)
    } else { None };
    Ok(Inspection { encrypted, users, files, documents })
}
