# 1.1 development checks

## Account access

Windows tests used disposable profiles on port 49231. The local owner could replace and redeem a kit. A viewer could neither create a kit nor reset someone else's password. The tests checked rejection of old credentials, a double submission, viewer-only revocation, loss of saved approvals, failed writes, two-step login and reopening after restart. A forced write failure revealed that a spare code could be consumed before the password change committed. Both changes now share a transaction. The same spare code succeeded on retry and failed after redemption. Restores discard saved logins and the kit. See tests/recovery.py, tests/pairing.py and tests/backups.py.

The owner form and People flow ran at desktop width. Kit display, recovery and password change also ran at 365 px. The web app tests used separate accounts to check partial upload privacy, retry after interruption, folder access after revocation, restricted photo albums, private chat, draft visibility, unpublishing and disabled accounts. An isolated Edge run at 1280 and 390 px checked Cinema playback, subtitles, conversion, seeking and the Music folder filter. Simulated Cast input checked source switching and packet order. These tests do not measure receiver timing.

## Package checks

The [Linux and Docker upgrade](https://github.com/eddolo/hostia/actions/runs/52024914188) and [both Mac preview architectures](https://github.com/eddolo/hostia/actions/runs/52024915428) passed at 1931037. Final packages need another run. The Windows development dependency esbuild was updated to 0.28.2. npm audit reported zero findings in the root and TV browser dependency trees after the update. This does not cover native dependencies.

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

