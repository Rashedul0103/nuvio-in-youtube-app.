# Torrent Streaming Spikes & Verification Runbook (v3)

This guide tracks the device/CI validation gates required before turning P2P Torrents on by default or claiming full release parity.

> **Environment note:** This repository's web workspace runs Node.js only (no Android SDK, NDK, or emulator). Run these checks via GitHub Actions CI (`.github/workflows/android-build.yml`) and physical/emulated Android devices.

## Phase 0 — Validation Spikes

| Spike | Gate | Status | How to Verify |
| :--- | :--- | :--- | :--- |
| **S1 Storage allocation** | Blocks P1 sign-off | Pending device run | Add a 10 GB test torrent on internal storage; compare `stat -c '%b * %B'` vs `%s` after metadata + 50 MB downloaded. If sparse, flip `TorrentDevicePolicy.verifiedStorageMode = TorrentStorageMode.TRUE_SPARSE`. |
| **S2 Low-RAM soak** | Blocks P2 sign-off | Pending device run | Run a 60-minute soak on a 2 GB RAM emulator + one real low-RAM device with `totalMem` 2.5–3.5 GB. Check `adb shell dumpsys meminfo app.tubestream.nuvio.debug` for flat PSS and zero OOM/ANR. |
| **S3 Disk I/O backend** | Blocks P1 sign-off | Pending device run | Verify `libtorrent4j:2.1.0-39` POSIX disk I/O behavior with random offset writes + SHA-1 readbacks on Android 12, 14, and 15. |
| **S4 16 KB + API floor** | Blocks P1 sign-off | CI gate added | Inspect `Verify 16 KB ELF page alignment (Spike S4)` in `.github/workflows/android-build.yml` for **both** `ENABLE_PENCARIMOVIE=false` and `ENABLE_PENCARIMOVIE=true`. Test launch on Android 15 (16 KB) emulator and verify API 26–27 safely disables P2P without `UnsatisfiedLinkError`. |
| **S5 `fileIdx` & border pieces** | Blocks P2 sign-off | Pending device run | Test a 2-file torrent with `fileIdx=0`, `fileIdx=1`, and invalid `fileIdx=99`; verify boundary pieces do not stall or corrupt reads. |

## Verification Matrix (§11)

- [ ] Cold start on healthy swarm (≥ 20 seeders, 1080p ~3 GB): time to first frame `< 5 s`
- [ ] 10 rapid seeks on MP4 with trailing `moov`: p95 `< 2 s`, no stall `> 3 s`
- [ ] 10 rapid seeks on large MKV with `Cues`: p95 `< 2 s`, no stall `> 3 s`
- [ ] 30-min playback on healthy swarm: rebuffer count `< 1`
- [ ] Screen rotation & PiP enter/exit mid-stream: playback continues uninterrupted
- [ ] Cancel during metadata / prebuffer / stall: wait loop unblocks `< 500 ms`
- [ ] Exit player: zero peer traffic for 60 s after exit
- [ ] Low free space (`< required`): blocked with clear message + HTTP/Telegram fallback
- [ ] Disk fills (`ENOSPC`) mid-playback: graceful error card, zero crash
- [ ] Wi-Fi ↔ cellular switch mid-playback: profile updates cleanly, warning respected
- [ ] Post-session cache cleanup: actual bytes ≤ cap after trim
- [ ] Battery drain (1080p Wi-Fi, 1 hr): target `< 8%/hr` (record measured actual)

## Locked Defaults

- `Enable P2P Torrents`: **Off**
- `Post-session Cache Cleanup Cap`: **512 MB** (1.5 GB optional; 3 GB unlocked only after S1 confirms sparse + ≥ 4 GB free)
- `Warn Before Cellular P2P`: **On**
- `Keep Last Stream`: **Off**
- `Network Profile`: **Auto** (Wi-Fi / Cellular)
- `HTTP-first ranking`: Direct HTTP/Debrid and Telegram streams always sort above `torrent://stream/...`
