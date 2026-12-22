# Advanced torrents · SDM 0.2.86 (88)

The phone owns file choice, playback, limits, tracker validation and network policy. Open Download details → Torrent info → Torrent settings on the phone or Torrent details → Overview → Torrent settings in the web panel. The two network controls affect all torrents. Other options apply to the selected job. A zero sharing limit disables that limit. Upload totals include data sent before completion. Encryption policy applies to new connections.

## Local verification · 2026-12-22

| Task | Evidence | Still to check on Android |
|---|---|---|
| F054 | Legacy defaults and priority round trip tested. Native file priority changed from 7 to 1 after a real transfer. | Live multi-file changes, reopening and synchronization with the panel. |
| F055 | Preview reader stopped at the verified piece boundary and returned the expected bytes. Tested closing playback and switching sequential mode off. | Actual decoding, seeking and interruptions on both clients. The fixture uses synthetic bytes, not playable video. |
| F056 | Inclusive thresholds and invalid inputs tested. The native handle reported the requested 32 KiB/s limit. | Measure actual upload throughput and stop conditions across pause and resume. |
| F057 | Recheck preserved all bytes of three downloaded samples. Unit tests cover selection and tracker input. | Change a running transfer, replace a live public tracker and recheck damaged data. Private tracker editing is unavailable. |
| F058 | See matrix below. | Repeat with the Android native binary. |
| F059 | All three encryption policies and the peer limit mapped to native settings. All three discovery-disable flags were present on a private transfer. | Exercise actual encrypted and plaintext peers, connection counts, public discovery and private isolation. |

## Compatibility matrix

The macOS arm64 probe used the project's jlibtorrent 2.0.12.9 version. Each payload was 524,361 bytes. A separate local generator produced the metadata and served HTTP ranges.

| Sample | Result | Follow-up |
|---|---|---|
| BitTorrent v2 only | Exact byte match and recheck passed via Web Seed. | Verify v2-only magnets and Android resume. Details now fall back to the v2 hash. |
| Hybrid | Both hash versions present. Exact byte match and recheck passed. | Exercise a v1-only peer and a v2-only peer separately. |
| Web Seed | v1 transfer via local HTTP 206 responses passed byte comparison and recheck. | Check remote HTTPS and interrupted servers. |

Run fixtures.py from an empty temporary directory with Python libtorrent installed. Keep it running while executing NativeProbe.java with arguments v2 hybrid webseed private from that directory. Include the compiled debug Kotlin classes, Kotlin standard library, Android SDK android.jar, jlibtorrent and matching platform-native jar on the Java classpath. The generator writes test files to the working directory. Use only its own loopback fixtures.
