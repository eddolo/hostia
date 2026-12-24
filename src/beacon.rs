use std::net::Ipv4Addr;
pub const GROUP:Ipv4Addr=Ipv4Addr::new(239,255,47,83);
pub const PORT:u16=47833;
pub const PREFIX:&str="Hostia/1 ";
pub fn valid_name(name:&str)->bool {
    !name.trim().is_empty() && name.chars().count()<=48 &&
    !name.chars().any(|c|c.is_control()||matches!(c,'\u{202a}'..='\u{202e}'|'\u{2066}'..='\u{2069}'))
}
