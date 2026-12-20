# Background download validation

## SDM-F037 · Xiaomi device check · 2026-12-21

SDM 0.2.86 (88), release build of ba0cf5e signed locally with the existing development key. Xiaomi 2107113SG, Android 14, V816.0.22.0.UKDMIXM. Release assembly, vital lint and 1,015 release unit tests passed. No public release was published.

The phone downloaded two independent 24 MiB random files from the LAN, one over HTTP with byte ranges and a stable ETag, the other from a private BitTorrent peer. The queue limit was two. A third 2 MiB HTTP file started in manual pause. All figures below are bytes reported by the phone, in HTTP and torrent order.

| Check | Observation |
| --- | --- |
| Home | 589,824 and 524,288 advanced to 1,056,768 and 1,048,576 while minimized. |
| Screen off | During 15 seconds in Dozing, 1,384,448 and 1,376,256 advanced to 2,637,824 and 2,818,048. The data sync foreground service held the transfer lock. |
| Wi-Fi → LTE → offline → Wi-Fi | With Wi-Fi only enabled, LTE connected and the transfer service and lock disappeared. The panel service remained. Both transfers resumed on Wi-Fi and reached 4,038,656 and 4,784,128. |
| Battery policy | With the configured 89% limit, simulated unplugged 87% paused both. They stayed paused at 93% and resumed on restoring power. On a second pass they held at 4,489,216 and 5,177,344 then advanced at 94% unplugged, confirming the five-point recovery margin. |
| Process loss | Force-stop released the lock. After explicit relaunch PID 29752 changed to 31686. Progress went from 7,151,616 and 8,323,072 to 8,791,464 and 9,568,256. The third file remained paused. This checks recovery on launch. Automatic sticky restart after an OEM kill remains a separate condition. |
| Manual pause | Pausing both active files released the lock. Across a simulated 87% → 95% battery cycle they stayed at 9,003,008 and 9,699,328 until explicitly resumed. |
| Direct disconnection | On the first attempt HTTP was already retrying a connection. After increasing the test server's listen backlog and sharing its bandwidth across 32 connections, a second run began with both active. Android reported no default network for the outage sample. On reconnection, 9,748,976 and 10,289,152 advanced to 11,283,280 and 11,993,088 without user intervention. |
| Queue handoff | With both slots busy at 01:08:47 the third item was queued at zero. At 01:09:21 the torrent was complete and the third file had received 262,144 bytes while the first HTTP transfer was still finishing. |
| Idle | All three files completed. The transfer lock was released at 01:09:25.789 and the data sync service stopped. Only the independently enabled web panel remained. |

### File integrity

Each saved payload was compared byte for byte with its source. All three comparisons passed. The torrent payload was inside its destination directory.

| File | Bytes | SHA-256 |
| --- | ---: | --- |
| F037-http.bin | 25165824 | db68df21ef2f247fc7880754a146b6122ccd8070a1f7ae42938aec88e55bc1c3 |
| F037-next.bin | 2097152 | 58bee13aef08e34f1efeb8f3b48dec23f7ebab20bbc8d457ac3d02cac25880e2 |
| F037-peer.bin | 25165824 | c69aa75fd0980170ad8033bcd7c60ee8221400f8220a53f6f6d90ca334670f56 |

Battery simulation was reset and Wi-Fi and mobile data were restored. Only the three test records and their payloads were removed. The original download IDs and states and the settings snapshot matched the baseline. The temporary panel session was revoked. Battery drain and prolonged idle were not measured.

## Historical regression · 2026-11-04

User reports minimizing SDM stops an active download after a short time and displays “Next in queue”. Exact device cause has not been reproduced; only another user's emulator is connected and was not used, per request.

Confirmed code weaknesses: the foreground download service returned START_NOT_STICKY, process recovery was only triggered by MainActivity/boot, and active CPU protection depended on the retired keepActive setting, which is forced false. Those are implementation findings, not proof of the OEM event causing the report.

Changes in 0.2.82 (84): accepted foreground service starts return START_STICKY; a null-intent Android restart invokes the shared once-per-process interruption recovery before queue observation. Recovered queued starts keep the service alive while their start commands are dispatched. Manual pauses, finished downloads, blocked folder mutations and future schedules do not create idle keep-alive work. A bounded, renewable PARTIAL_WAKE_LOCK is now automatic for CONNECTING/DOWNLOADING and released when no transfer remains active or service teardown begins. No keep-active option or always-on behavior is restored.

Validation: 912 release unit tests, zero failures/errors/skips; release assembly and lint pass. New tests cover recovered queue dispatch without Activity startup, shared recovery gate, saved bytes/manual pause, scheduled idle service shutdown and active-transfer CPU protection/release. Existing timeout renewal and teardown decision tests continue to pass. This does not prove physical service restart/minimize/screen-off behavior.

APK signature verified with the existing development key. Desktop candidate: /Users/espitman/Desktop/APKs/SDM-0.2.82.apk. SHA-256: a2b5aed1b7d3b95bd257db2a2fa02e9eb7fdaa4f18d1888c4c56230ce0bcd4be.

Physical acceptance was pending at the time of this earlier report. Version 0.2.82 was not installed or published as the latest GitHub release, pending that device check. The public latest release remains 0.2.81.
