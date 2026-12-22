# Advanced torrents · SDM 0.2.86 (88)

The phone owns file choice, playback, limits, tracker validation and network policy. Open Download details → Torrent info → Torrent settings on the phone or Torrent details → Overview → Torrent settings in the web panel. The two network controls affect all torrents. Other options apply to the selected job. A zero sharing limit disables that limit. Upload totals include data sent before completion. Encryption policy applies to new connections.

## Connected Android and Chrome · 2026-12-22

Chrome used the web panel served by the release APK on a physical phone. Local HTTP and BitTorrent peers served generated fixtures. All three configuration tabs were exercised through Chrome after isolating their click targets from other navigation.

| Task | Results |
|---|---|
| F054 | Chrome reopened the private torrent with Skip, Low and High intact after restart. Restoring Extras.bin to Normal appeared on Android. Changing Notes.bin from Low to High on Android persisted in the panel during transfer. |
| F055 | Both clients decoded the incomplete 100-second MP4. Chrome resumed after seeking to 1 s. The phone enabled sequential mode and the panel read it back. Reader tests cover verified boundaries and restoring the previous mode after closing. |
| F056 | A separate 1 MiB cap stopped the transfer after 1,049,007 bytes uploaded. The native rate setting was 32,768 B/s and the receiver gained about 32 KiB/s. The native clock advanced by 1,000 per second. Fixed the policy to compare elapsed milliseconds with minutes. The corrected APK seeded from 12:21:03 to 12:22:03 for a one-minute limit. After resume, the 0.1 ratio job finished with 1,505,235 uploaded and 13,383,484 downloaded bytes. |
| F057 | Restoring a skipped file increased the selected size. Recheck and pause/resume retained 11,614,012 verified bytes. The local tracker logged both public announce paths after an in-flight change. All three final files matched their sources byte for byte. Private tracker editing was absent. Deliberate disk corruption was not tested. |
| F058 | Android downloaded v2-only, hybrid and v1 Web Seed samples over HTTP. Each of the three 1,049,007-byte files retrieved through the panel matched its source byte for byte. |
| F059 | Public and private tracker transfers worked. Native tests checked all three discovery-disable flags on private metadata. The public plaintext peer transferred data. Forced mode completed against a peer requiring a protocol encryption handshake. Restored 200 connections and Enabled. See the connected-device checks below. |

## F059 network checks · 2026-12-22

An isolated process on the physical Android phone loaded the release APK’s session settings and native library. Generated torrents used controlled peers, a local DHT responder and a local tracker. The probe recorded peer source flags and transferred bytes separately from the UI tests.

| Scenario | Observation |
|---|---|
| Public discovery | DHT source 2 and LSD source 8 each delivered 524,288 bytes. A tracker bridge advertised a separate seed via PeX. Source 4 delivered 393,216 bytes. LSD used a second process on the phone. External multicast delivery over Wi-Fi was inconclusive. |
| Shared connection limit | Four active jobs with a limit of two had two simultaneous connections. Increasing the limit to five admitted all four without restarting the jobs. |
| Private discovery | The bridge saw no private PeX extension. The local responder saw no private info-hash lookup. LSD announcements did not result in private discovery. |
| Unlisted inbound peer | Before the fix a direct inbound peer delivered 131,072 verified bytes without a tracker referral. With the fix the same test yielded zero bytes, while a parallel public transfer reached 327,680 bytes. The private payload reached 196,608 bytes when the tracker supplied the seed. |

The engine gates new inbound TCP and uTP connections at the shared session level while any private job is active. This also limits inbound reachability for public jobs during that time. Outbound connections remain available. After removal of the private job and re-enabling inbound connections, the public job accepted an incoming peer and verified 131,072 bytes. Discovery restrictions are per torrent.

## Compatibility matrix

The macOS arm64 probe used the project's jlibtorrent 2.0.12.9 version. Each payload was 524,361 bytes. A separate local generator produced the metadata and served HTTP ranges.

| Sample | Result | Follow-up |
|---|---|---|
| BitTorrent v2 only | Exact byte match and recheck passed via Web Seed. | Verify v2-only magnets and Android resume. Details now fall back to the v2 hash. |
| Hybrid | Both hash versions present. Exact byte match and recheck passed. | Exercise a v1-only peer and a v2-only peer separately. |
| Web Seed | v1 transfer via local HTTP 206 responses passed byte comparison and recheck. | Check remote HTTPS and interrupted servers. |

Run fixtures.py from an empty temporary directory with Python libtorrent installed. Keep it running while executing NativeProbe.java with arguments v2 hybrid webseed private from that directory. Include the compiled debug Kotlin classes, Kotlin standard library, Android SDK android.jar, jlibtorrent and matching platform-native jar on the Java classpath. The generator writes test files to the working directory. Use only its own loopback fixtures.
