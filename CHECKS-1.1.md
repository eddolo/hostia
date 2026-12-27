# 1.1 release checks

Candidate 4c492ca passed all three workflows. Windows checks included plain and encrypted 1.0 upgrades, backup recovery, a current-user install over 1.0, shortcut targets, uninstall with preserved files, offline Help, saved logins and browser app flows. The [final main run](https://github.com/eddolo/hostia/actions/runs/52030028253) also passed the extended recovery and Chat tests, including notification of a new direct message and clearing the marker on opening that thread. The [Windows, Linux and TV checks](https://github.com/eddolo/hostia/actions/runs/52028211570), [Linux and Docker upgrades](https://github.com/eddolo/hostia/actions/runs/52028214236) and [Mac preview upgrades](https://github.com/eddolo/hostia/actions/runs/52028216933) use disposable data. The Android upgrade described below was repeated with the final signed package. The emulator also uninstalled the test server. ARM builds were checked inside the package only.

## Delivery and rollback

The [Pages deployment](https://github.com/eddolo/hostia/actions/runs/52030026399) passed. All 19 public assets across both GitHub releases matched their staged SHA-256 values. The hosted home, guide, TV page, APK, TV checksum and update feed matched the published sources. The maintenance tool archived three older downloads and found zero superseded files on a second check.

On Windows, an isolated plain 1.0 profile was copied while stopped. After upgrading the working profile to 1.1 and uploading an additional file, 1.0 reopened the separate pre-upgrade copy. Viewer grants, playback position, watchlist and original shared bytes survived. The later upload was absent from the earlier copy as expected. This was a server test on loopback, separate from a manual desktop rollback.

## Internal review

Reviewed local recovery and role restrictions, session and invitation revocation, media and file access, Cast permissions, backup exclusions, credential logging and package verification. Tests include pairing.py, recovery.py, backups.py and the browser suites. The extended Windows recovery test also checked kit retirement, removal of a simulated trusted TV record and rejection of the old desktop device ID immediately and after restart. The PC login test checks eligibility for a challenge. It does not simulate hardware authentication.

Updated the database dependencies and checked time conversions for remembered devices. Cargo audit reported no known vulnerabilities in the final hub and desktop lockfiles. Maintenance warnings remain for paste, chrono and proc-macro-error. Dependency checks cannot establish that a service is safe to expose to the internet. No independent review was performed.

On Windows, tests/interruption.py used a disposable server compiled for port 49231. After two abrupt process stops and a simulated failed database write, the retried Drive transfer matched the original bytes. An over-quota transfer was refused. This does not reproduce physical power loss or disk failure.

## Final server measurements

Repeated the server-only part of the benchmark below with 4c492ca. Three fresh profiles per build. Median launch time was 478 ms on 1.0 versus 467 ms on 1.1. Median scan time rose from 70 to 80 ms and working set rose from 12.20 to 19.68 MiB. Both reported 0% median idle CPU over five seconds. The first 1.0 launch took 1.49 seconds. These short runs vary with caching and background load. Search and playback numbers below are from the earlier browser run.

The TV receiver and CastTimingTest.java are unchanged from 1.0. The Java 17 fixture passed with a 100 ms audio buffer releasing the picture at 100 ms, and a 40 ms packet following 60 ms of queued sound releasing at 100 ms. This tests scheduling only. Physical Fire TV sound and picture sync, remote control, real camera pairing, phone sleep and Wi-Fi loss, interactive Mac launch and a complete manual rollback remain open.

## Account access

Windows tests used disposable profiles on port 49231. The local owner could replace and redeem a kit. A viewer could neither create a kit nor reset someone else's password. The tests checked rejection of old credentials, a double submission, viewer-only revocation, loss of saved approvals, failed writes, two-step login and reopening after restart. A forced write failure revealed that a spare code could be consumed before the password change committed. Both changes now share a transaction. The same spare code succeeded on retry and failed after redemption. Restores discard saved logins and the kit. See tests/recovery.py, tests/pairing.py and tests/backups.py.

The owner form and People flow ran at desktop width. Kit display, recovery and password change also ran at 365 px. The web app tests used separate accounts to check partial upload privacy, retry after interruption, folder access after revocation, restricted photo albums, private chat, draft visibility, unpublishing and disabled accounts. An isolated Edge run at 1280 and 390 px checked Cinema playback, subtitles, conversion, seeking and the Music folder filter. Simulated Cast input checked source switching and packet order. These tests do not measure receiver timing.

## Package checks

The [Linux and Docker upgrade](https://github.com/eddolo/hostia/actions/runs/52024914188) and [both Mac preview architectures](https://github.com/eddolo/hostia/actions/runs/52024915428) passed at 1931037. The Windows development dependency esbuild was updated to 0.28.2. npm audit reported zero findings in the root and TV browser dependency trees after the update.

## Upgrade and restart

The [Linux and Docker checks](https://github.com/eddolo/hostia/actions/runs/52026135570) and [Mac preview builds](https://github.com/eddolo/hostia/actions/runs/52026132432) passed at c6e2efe. A disposable x86-64 Android emulator installed the signed 1.0.0 server, created an encrypted hub via Open dashboard and Chrome, then upgraded to the signed 1.1 development build. It rejected an incorrect storage phrase. The original account and chat message survived the update. Owner recovery revoked the old session and a forced process stop preserved the replacement credentials and message. The ARMv7 and ARM64 native files were built and compared with the packaged files. No physical Android device was available.

## Early performance measurements

Windows, isolated builds of c4b1db6 and 1931037 with only the loopback port changed for testing. Three fresh profiles per build on the same machine in alternating order. Medians from tests/performance.cjs using Node 22, Chromium headless shell, Python psutil and 200 four-second VP8 WebM files. Cold file cache and background load were uncontrolled.

| Measurement | 1.0 | 1.1 development |
| --- | ---: | ---: |
| Launch to listening, ms | 427.25 | 447.92 |
| Idle process CPU, five seconds, % | 0.3 | 0.0 |
| Working set, MiB | 12.29 | 11.68 |
| Rescan including polling, ms | 76.14 | 84.13 |
| Search to visible button, ms | 14.09 | 12.88 |
| Play click to advancing video, ms | 57.70 | 51.50 |

The playback probe observes a decoded video with an advancing clock. Physical display latency and Cast audio sync require separate measurements. This small sample cannot establish a speedup. No physical Fire TV or Android phone was connected during these checks.

