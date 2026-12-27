# Hostia 2.0 development checks

## Fresh Windows profile performance · 27 December 2026

The [benchmark](tests/performance.cjs) used a separate Windows data folder per run, loopback port 49231, 200 generated 320 × 180 WebM videos, a five-second process CPU sample and Chromium headless shell. Both executables were isolated test packages. These results describe the hub on one PC. They do not measure the desktop window, unlocking an encrypted profile, large libraries, Wi-Fi, hardware TV playback or Cast latency.

Startup ends at the hub ready message. Scan ends when the catalog reports all 200 files after a refresh. Search is the median of five searches until the matching button appears. Playback measures Play to a running video with nonzero dimensions and elapsed time. Times include browser automation overhead.

| Build in run order | Startup ms | Scan ms | Idle CPU % | RSS MiB | Search ms | Playback ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 1.1.0 | 834.71 | 48.16 | 0 | 19.70 | 11.55 | 47.4 |
| 1.2 development | 589.52 | 65.81 | 0 | 19.38 | 10.13 | 35.6 |
| 1.2 development | 76.84 | 43.95 | 0.3 | 19.41 | 11.11 | 45.9 |
| 1.1.0 | 387.63 | 66.75 | 0 | 19.68 | 9.87 | 47.2 |
| 1.1.0 | 390.20 | 66.23 | 0 | 19.73 | 11.04 | 37.8 |
| 1.2 development | 74.25 | 68.24 | 0 | 19.39 | 14.43 | 52.4 |

Median startup fell from 390.20 to 76.84 ms. Both builds had a slower first run. Median search was 11.04 and 11.11 ms respectively. With three samples per build the small differences in search and playback do not establish a trend. Repeat with the release candidate on each supported platform.

### Before batching database setup

| Build in run order | Startup ms | Scan ms | Idle CPU % | RSS MiB | Search ms | Playback ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 1.1.0 | 417.22 | 44.31 | 0 | 19.65 | 10.20 | 50.4 |
| 8dddaf4 | 479.59 | 40.03 | 0 | 19.32 | 9.67 | 40.2 |
| 8dddaf4 | 479.58 | 43.03 | 0.3 | 19.38 | 10.22 | 43.9 |
| 1.1.0 | 388.10 | 41.57 | 0 | 19.69 | 10.75 | 47.3 |
| 1.1.0 | 564.96 | 46.77 | 0 | 19.72 | 11.51 | 50.1 |
| 8dddaf4 | 470.69 | 43.82 | 0 | 19.23 | 10.74 | 48.7 |

The initial 1.2 median was 479.58 ms. The hub now commits schema setup and backfills together. The schema_failure_preserves_existing_data test injects an incompatible Sites view, checks that earlier changes rolled back and verifies a retry preserves an existing row. The serial Windows package suite passed 28 hub and three desktop tests. One interactive browser fixture was excluded.
