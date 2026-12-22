# SDM performance and reliability · 2026-12-22

## F081 · Local comparison

Xiaomi 11T Pro (2107113SG), Android 14, unplugged, Wi-Fi, one local HTTP range server, 32 MiB identical binary per run. ADM 14.0.44 and 1DM 21.0 were the versions offered to this phone by Google Play. SDM 0.2.86 release used adaptive mode with the existing 32-connection ceiling. Each app used its own download directory and configured concurrency. These are end-to-end app configurations, with no attempt to equalize thread counts.

Three measured runs in sequence for each app, 1DM then ADM then SDM. Competitor setup runs excluded. URLs had distinct file names. Times start at the host issuing the tap on the final download button. First byte is a proxy using the first payload write on the server after the tap (including any GET probe). ADB latency and app preparation are included. HEAD is excluded. Throughput uses the middle 80% of unique byte coverage on the server, merging overlapping range writes in 64 KiB samples. End is the server reaching full coverage. Device-side receipt timestamps and final filesystem flush are outside this measurement.

| App | Run | First write (ms) | Middle 80% (MiB/s) | Full coverage (s) | Estimated charge (mAh) |
|---|---:|---:|---:|---:|---:|
| 1DM | 1 | 394 | 10.28 | 3.80 | 0.30 |
| 1DM | 2 | 458 | 8.43 | 4.34 | 0.30 |
| 1DM | 3 | 382 | 11.66 | 3.72 | 0.40 |
| ADM | 1 | 685 | 14.03 | 2.97 | 0.10 |
| ADM | 2 | 609 | 14.53 | 2.85 | 0.10 |
| ADM | 3 | 597 | 15.92 | 2.73 | 0.10 |
| SDM | 1 | 476 | 13.88 | 3.69 | 0.91 |
| SDM | 2 | 374 | 16.06 | 3.26 | 0.82 |
| SDM | 3 | 467 | 11.32 | 3.70 | 0.83 |

All nine completed with zero final errors. SHA-256 matched across the nine outputs and six setup runs. The charge column is the difference in Android BatteryStats per-UID estimates before the tap and about 11 seconds later. The raw charge counter stayed fixed. Short samples, rounding, foreground time, background work, advertising, cache state and the order of runs limit the comparison. SDM had the highest estimated cost in these runs. Repeat with longer transfers and randomized order before drawing conclusions about battery life. No general speed ranking follows from one LAN.

The benchmark preceded a correction to the rate-limit expiration clock. The benchmark server sent no 429 or 503 responses.

## F082 and F083 · Transfer controls and reporting

Settings → Connections → Adaptive connections uses the configured count as a ceiling. Enabled by default for segmented HTTP. Existing part boundaries are preserved. Compare completed batches, grow from two streams on gains, fall back on a plateau or slowdown. HTTP 429 or 503 lowers the host ceiling for five minutes in the process. Retry eligibility remains with the existing retry policy. Turn adaptive mode off for fixed concurrency.

Download details → Download diagnostics reads persisted phase totals. The report is a snapshot. Queue, connection, receiving, automatic retry wait and copy times are separate. Manual retry waits and pauses are excluded. Historical completed records without observations show an unavailable message. Android shares a text snapshot and the panel copies the report returned by the phone. The same measured transfer showed 0.05 s queued, 0.01 s connecting, 3.44 s receiving, 0.05 s copying and zero retries in both interfaces. Changing the panel toggle and restoring it was verified against phone state.

## F084 · Isolated stress test

Build with `./gradlew -PsdmStress=true :app:assembleDebug :app:assembleDebugAndroidTest`. Install both debug APKs on the test phone. Confirm application IDs `com.espitman.sdm.stress` and `com.espitman.sdm.stress.test`. Run the following command.

```sh
adb shell am instrument -w -e class com.espitman.sdm.data.LibraryStressTest com.espitman.sdm.stress.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s SDMStress:I
```

The test checks the target package before creating a temporary database and deletes it in a finally block. It inserts 10,000 synthetic queued downloads using invalid domains. No real transfer is launched. The server binds to loopback and returns the app overview over HTTP. The panel metric covers snapshot generation, serialization and reading the response, excluding browser rendering and pairing. Search measures tab computation. Selection covers 5,000 IDs. Reordering moves the last row to the front.

Medians of three rounds in isolated runs before and after the changes. Managed heap is sampled at entry and exit, in MiB. Garbage collection can occur during each sample. These values do not measure peak RSS.

| Operation | Baseline ms | Final ms | Baseline heap in → out | Final heap in → out |
|---|---:|---:|---:|---:|
| Search | 126.6 | 77.7 | 18.3 → 19.9 | 18.3 → 18.9 |
| Selection | 23.2 | 34.3 | 19.9 → 20.2 | 18.9 → 19.2 |
| Reorder | 2021.2 | 1097.0 | 20.2 → 27.5 | 19.2 → 42.1 |
| Panel | 1971.4 | 2040.6 | 27.5 → 55.3 | 42.1 → 55.3 |

Search filters names once across tabs. Queue changes reuse a prepared statement for order metadata and avoid repeated scans. Bulk selection and panel response medians increased in this sample. Queue refresh and a full panel snapshot remain expensive at 10,000 rows.
