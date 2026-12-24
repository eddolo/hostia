//! Opt-in restrictions for the server process. The dashboard stays separate.
use std::{io, os::windows::io::{FromRawHandle, OwnedHandle}, ptr::null};
use windows_sys::Win32::System::{JobObjects::*, Threading::*};

pub fn enable() -> io::Result<OwnedHandle> {
    let mut limits = JOBOBJECT_EXTENDED_LIMIT_INFORMATION::default();
    limits.BasicLimitInformation.LimitFlags =
        JOB_OBJECT_LIMIT_ACTIVE_PROCESS | JOB_OBJECT_LIMIT_PROCESS_MEMORY;
    limits.BasicLimitInformation.ActiveProcessLimit = 1;
    limits.ProcessMemoryLimit = 512 * 1024 * 1024;

    // All policy structs below are one DWORD. No handles are inherited.
    unsafe {
        let raw = CreateJobObjectW(null(), null());
        if raw.is_null() {
            return Err(io::Error::last_os_error());
        }
        let job = OwnedHandle::from_raw_handle(raw);
        if SetInformationJobObject(
            raw,
            JobObjectExtendedLimitInformation,
            (&limits as *const JOBOBJECT_EXTENDED_LIMIT_INFORMATION).cast(),
            size_of_val(&limits) as u32,
        ) == 0 || AssignProcessToJobObject(raw, GetCurrentProcess()) == 0 {
            return Err(io::Error::last_os_error());
        }
        for (policy, flags) in [
            (ProcessChildProcessPolicy, 1u32),
            (ProcessDynamicCodePolicy, 1),
            (ProcessExtensionPointDisablePolicy, 1),
            (ProcessImageLoadPolicy, 7), // No remote or low-integrity images, prefer System32.
        ] {
            if SetProcessMitigationPolicy(policy, (&flags as *const u32).cast(), size_of_val(&flags)) == 0 {
                return Err(io::Error::last_os_error());
            }
        }
        eprintln!("Hardened Windows hub: child processes blocked, 512 MiB commit limit.");
        Ok(job)
    }
}
