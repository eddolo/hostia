use std::{env,fs,io,path::PathBuf};

#[cfg(windows)]
pub fn prepare() -> io::Result<PathBuf> {
    if let Some(dir)=existing_root()?{return Ok(dir)}
    let dir=PathBuf::from(env::var_os("LOCALAPPDATA").ok_or_else(||io::Error::other("LOCALAPPDATA missing"))?).join("Hostia");
    fs::create_dir_all(&dir)?;
    Ok(dir)
}

#[cfg(unix)]
fn resolve(data:Option<PathBuf>,home:Option<PathBuf>)->io::Result<PathBuf>{
    let base=data.filter(|p|p.is_absolute()).or_else(||
        home.filter(|p|p.is_absolute()).map(|p|p.join(".local/share"))
    ).ok_or_else(||io::Error::other("Set HOME or XDG_DATA_HOME to an absolute path."))?;
    Ok(base.join("hostia"))
}

#[cfg(unix)]
pub fn prepare()->io::Result<PathBuf>{
    use std::os::unix::fs::{DirBuilderExt,PermissionsExt};
    #[cfg(target_os="linux")]
    let dir=match existing_root()?{Some(dir)=>dir,None=>resolve(env::var_os("XDG_DATA_HOME").map(Into::into),env::var_os("HOME").map(Into::into))?};
    #[cfg(not(target_os="linux"))]
    let dir=resolve(env::var_os("XDG_DATA_HOME").map(Into::into),env::var_os("HOME").map(Into::into))?;
    fs::DirBuilder::new().recursive(true).mode(0o700).create(&dir)?;
    let info=fs::symlink_metadata(&dir)?;
    if !info.is_dir() || info.permissions().mode() & 0o077 != 0 {
        return Err(io::Error::other(format!("Use a private data directory (mode 700) at {}",dir.display())))
    }
    Ok(dir)
}

#[cfg(all(unix,test))]
#[test]
fn unix_locations(){
    let home=Some(PathBuf::from("/home/test"));
    assert_eq!(resolve(Some("/data".into()),home.clone()).unwrap(),PathBuf::from("/data/hostia"));
    assert_eq!(resolve(Some("relative".into()),home).unwrap(),PathBuf::from("/home/test/.local/share/hostia"));
    assert!(resolve(None,None).is_err());
}

#[cfg(any(windows,target_os="linux"))]
fn existing_root()->io::Result<Option<PathBuf>>{
    let Some(root)=env::var_os("HOSTIA_DATA_DIR") else{return Ok(None)};
    let dir=PathBuf::from(root);
    if !dir.is_absolute() || !dir.join("hub.sqlite3").is_file() || !fs::symlink_metadata(&dir)?.is_dir(){
        return Err(io::Error::other("HOSTIA_DATA_DIR requires an absolute folder containing an existing hub.sqlite3. Verify the drive."))
    }
    Ok(Some(dir))
}
