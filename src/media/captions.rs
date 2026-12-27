//! Associate each sidecar with one video in the same directory. Never infer a title
//! by prefix or pick a release at random when multiple years are present.
use super::{Index,cinema,HashMap};

fn stem(name:&str)->String{name.rsplit_once('.').unwrap().0.to_lowercase()}
fn without_year(title:&str)->&str{
    if let Some((base,year))=title.strip_suffix(')').and_then(|s|s.rsplit_once(" (")){
        if year.len()==4&&year.bytes().all(|b|b.is_ascii_digit()){return base}
    }
    title
}
fn language(tag:&str)->bool{
    let (code,region)=tag.split_once('-').unwrap_or((tag,""));
    (2..=3).contains(&code.len())&&(!tag.contains('-')||(2..=4).contains(&region.len()))&&
        code.bytes().chain(region.bytes()).all(|c|c.is_ascii_alphabetic())
}
fn bases(stem:&str)->Vec<&str>{
    let mut base=stem;
    let mut out=vec![base];
    if let Some((s,"forced"|"sdh"|"cc"))=base.rsplit_once('.') {
        base=s;
        out.push(s);
    }
    if let Some((s,lang))=base.rsplit_once('.') {
        if language(lang){base=s;out.push(s)}
    }
    // Common exports such as "Coast (ENG Subs)-en.srt".
    if let Some((s,lang))=base.rsplit_once('-'){
        if language(lang){base=s;out.push(s)}
    }
    if let Some((s,lang))=base.strip_suffix(" subs)").and_then(|s|s.rsplit_once(" (")){
        if language(lang){out.push(s)}
    }
    out
}
pub(super) fn link(index:&mut Index){
    let mut exact=HashMap::new();
    let mut releases=HashMap::new();
    for e in index.entries.values().filter(|e|!e.caption&&!cinema::audio(&e.name)){
        let name=stem(&e.name);
        for (map,key) in [(&mut exact,name.as_str()),(&mut releases,without_year(&name))]{
            map.entry((e.folder.clone(),key.to_string())).and_modify(|entry|*entry=None).or_insert(Some(e.id));
        }
    }
    index.entries.retain(|_,e|{
        if !e.caption{return true}
        let name=stem(&e.name);
        let candidates=bases(&name);
        for title in &candidates{
            if let Some(id)=exact.get(&(e.folder.clone(),title.to_string())){
                e.video_id=*id;
                return id.is_some()
            }
        }
        let title=*candidates.last().unwrap();
        if candidates.len()>1&&!title.is_empty()&&without_year(title)==title{
            e.video_id=releases.get(&(e.folder.clone(),title.to_owned())).copied().flatten();
        }
        e.video_id.is_some()
    });
}
