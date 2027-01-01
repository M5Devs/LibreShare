# LibreShare

LibreShare shares files between devices on a local network with no internet
connection. The phone creates a **Wi-Fi Direct** group (or uses the Wi-Fi
network both devices already share) and serves a small web app from an embedded
HTTP server, so Android, iOS, Windows and Linux devices can join and transfer
files in a browser.

The project ships two native Android front ends that share the same browser UI,
API and transfer protocol:

| App | Language / UI | Minimum Android | Notes |
| --- | --- | --- | --- |
| **LibreShare** (`:app`) | Kotlin, Jetpack Compose + Material 3 | Android 7.0 (API 24) | Uses the portable `shara-core` C++ engine through JNI. |
| **LibreShare Lite** (`:lite`) | Pure Java, classic XML Views | Android 4.0 (API 14) | No Kotlin, Compose, AndroidX or NDK; tiny APK for old devices. |

Both apps can create a Wi-Fi Direct group with `WifiP2pManager.createGroup()`
and serve the shared `app/src/main/assets/web/` UI from an embedded HTTP server.
The main app also has a **Same Wi-Fi (LAN)** mode that skips group creation and
uses its current LAN address. The previous Flutter/Dart implementation was
removed in favour of the platform APIs.

## Requirements

- Android 7.0 (API 24) or newer for **LibreShare**
- Android 4.0 (API 14) or newer for **LibreShare Lite**
- Wi-Fi Direct support on the host phone, or a shared Wi-Fi network for LAN mode
- JDK 17, Android SDK 35, NDK `27.0.12077973` and CMake `3.22.1` to build the
  main app
- Only JDK 17 and Android SDK 35 for `LibreShare Lite`; it deliberately does not
  use the NDK or `shara-core`
- A C++17 compiler and CMake for the portable `shara-core` tests

On Android 13+ allow notifications so the ongoing transfer notification and its
**Stop** action stay visible. On Android 7–9 grant storage permission if you want
completed uploads copied to `Downloads/LibreShare`. Camera access is requested
only when the QR scanner opens. Media access is requested lazily from the
**Media** tab and never blocks sharing. If Wi-Fi/Nearby, media or camera access
is permanently denied, LibreShare explains why and offers an **Open Settings**
button instead of looping through a permission prompt that can no longer appear.

## Build

```bash
# Main app (Kotlin/Compose + shara-core)
./gradlew :app:assembleDebug

# LibreShare Lite (pure Java, API 14+)
./gradlew :lite:assembleDebug

# Both APKs
./gradlew :app:assembleDebug :lite:assembleDebug
```

The APKs are written to `app/build/outputs/apk/debug/app-debug.apk` and
`lite/build/outputs/apk/debug/lite-debug.apk`. Gradle builds the main app's JNI
bridge and links the portable C++ core automatically; the Android SDK manager
packages for NDK/CMake can be installed with:

```bash
sdkmanager "cmake;3.22.1" "ndk;27.0.12077973"
```

The HTTP APIs are tested over real sockets. The main app uses Robolectric; Lite
uses plain JUnit with no Android runtime:

```bash
./gradlew :app:testDebugUnitTest :lite:testDebugUnitTest
```

The portable core is tested independently of Android:

```bash
cmake -S shara-core -B shara-core/build -DCMAKE_BUILD_TYPE=Release
cmake --build shara-core/build
ctest --test-dir shara-core/build --output-on-failure
```

Install either app on a device with:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r lite/build/outputs/apk/debug/lite-debug.apk
```

The two application IDs are different, so both can be installed side by side.

Release builds are not signed in CI; add a signing config before publishing.

## How it works

1. Choose **Wi-Fi Direct** or **Same Wi-Fi (LAN)**, then tap **Start sharing**.
   Wi-Fi Direct requests the permission needed by the running Android version
   (`ACCESS_FINE_LOCATION` on Android 7–12, `NEARBY_WIFI_DEVICES` on Android 13+)
   and calls `WifiP2pManager.createGroup()`, making the phone the group owner.
   LAN mode requests no Wi-Fi Direct permission and binds the server to the
   current Wi-Fi address.
2. For Wi-Fi Direct, the group SSID, passphrase and host address (usually
   `192.168.49.1`) appear in the app. Scan the join QR from another device, or
   copy the details. LAN mode shows the phone's current LAN address instead.
3. Open the web address in a browser (`http://192.168.49.1:8080` for a typical
   group). The web app QR opens it directly. The optional pairing QR logs the
   browser in with a short-lived token and no PIN entry.
4. Otherwise enter the 6-digit PIN, or request host approval if the **Approval**
   mode is selected. Lite supports the PIN/Open toggle only and reports approval
   as disabled. The browser then receives an HttpOnly session cookie.
5. The **Connect to sender** card scans a LibreShare QR with CameraX and ZXing,
   accepts a manual `host:port` address, pings `/api/ping`, and opens the peer in
   the browser. **Nearby devices** uses Android NSD (mDNS) to list peers on the
   same Wi-Fi network.
6. The embedded server serves the bundled web UI from
   `app/src/main/assets/web/` and exposes the JSON API it uses. The UI is
   responsive and dependency-free: phones get a tabbed Transfers/Chat layout,
   while tablets and desktops from 768 px use a two-pane split. Chat history,
   pinned messages and display preferences are kept in the browser's local
   storage; the host still receives text through the existing `/api/text` API.
7. `ShareForegroundService` keeps the group and server alive while the screen is
   off or the app is in the background, holding a partial wake lock and a
   high-performance Wi-Fi lock only while sharing. Its notification shows the
   SSID/URL, pending approval count and a **Stop** action. Lite uses the smaller
   pure-Java `LiteShareService` for the same screen-off protection and ongoing
   notification, with an API 14-safe notification builder and a guarded data-sync
   foreground-service type.

The local web server starts and stops with the group in Wi-Fi Direct mode. LAN
mode starts it directly. It can also be toggled independently from the server
switch.

### Shara transfer engine

The **Shara** card in the Share tab controls the segmented transfer engine. The
implementation lives in the top-level `shara-core/` directory as a portable
C++17 library with a C ABI and **no Android, Kotlin or JNI dependencies**. The
Android app reaches it through a thin `app/src/main/cpp/shara_jni.cpp` bridge.
`LibreShare Lite` does not link this NDK bridge: it keeps API 14 support with
small pure-Java CRC32 and SHA-256 helpers instead.

`shara-core` provides:

- device-profile auto-tuning (`AUTO`, `ECO`, `BALANCED`, `TURBO`, `CUSTOM`) for
  parallel stream count, chunk size and buffer size;
- segment planning with inclusive byte ranges;
- self-contained CRC32 and SHA-256, including streaming SHA-256;
- a thread-safe scheduler with out-of-order completion, exponential-backoff
  retries (up to three attempts), pause/resume/cancel, resume from completed
  segments, live throughput and ETA.

The app exposes the resolved configuration at `GET /api/shara/config`. The
bundled web UI loads it after authentication and adopts the recommended
concurrency, chunk size and verification flag; it works fully offline with no
CDN or third-party JavaScript. Upload chunks include an `X-Chunk-CRC32` header
when verification is enabled. The server validates it with the native core and
returns `422 Unprocessable Entity` without committing a mismatched chunk; the
browser retries only that chunk with backoff and shows a CRC/SHA-256 integrity
indicator. When verification is enabled, the final chunk response also contains
a `sha256` field for the completed file, and range downloads return an
`X-Chunk-CRC32` header so the transfer runner can verify every piece before the
scheduler accepts it.

The web CRC32 helper is a small table-driven IEEE 802.3 implementation in
`app/src/main/assets/web/crc32.js`. Its known-vector test can be run without a
browser:

```bash
node app/src/test/js/crc32.test.js
```

Interrupted `SharaTransferRunner` downloads can be resumed across app restarts.
Each transfer keeps an atomic `.shara.state` JSON record under
`files/shara-transfers/` containing the source URL, destination, total/chunk
size, verification flag, expected SHA-256, completed segment CRCs, remote
ETag/size and timestamps. State is written to a temp file, fsynced and renamed
after each segment; a new runner loads it, validates the partial file, remote
ETag/size and configuration, then seeds the native scheduler with the completed
segments so they are never downloaded again. A changed remote file or
incompatible configuration restarts cleanly. `SharaTransferManager` exposes
`listResumableTransfers()`, `resumeTransfer(id)` and `discardTransfer(id)` for UI
wiring.

**Run loopback self-test** stages a temporary 16 MiB payload, downloads it with
multiple concurrent HTTP range requests through `SharaTransferRunner`, compares
the SHA-256 digest with the original, and removes the temporary shared file and
cache files afterwards. The result shows throughput, stream/chunk counts, the
SHA-256 digest and **Integrity PASS/FAIL**.

The app also has three tabs:

- **Share** — connection details, QR codes, storage usage, access control,
  server controls and the shared file list. The status header uses a lightweight
  pulsing radar while sharing is active and a calm static ring when idle.
- **Apps** — launchable installed apps with search and an optional system-app
  filter. Sharing copies the app's base APK into `SharedFileStore`; split APKs
  are marked and only the base APK is shared.
- **Media** — images, videos and audio from `MediaStore`, with category chips,
  multi-select sharing, and a compact grid/list toggle. Image and video
  thumbnails use pure Android `ContentResolver`/`MediaStore` APIs with a small
  bounded in-memory LRU cache; audio and failed decodes fall back to category
  icons. Media permissions are requested only when this tab is opened, with a
  retry button and a system-picker fallback if denied.

### Access control

The **Security** card in the Share tab controls who can use the web API:

- **PIN** (default) — a random 6-digit PIN is generated for each server session.
  Entering it creates an HttpOnly session. The PIN can be copied or regenerated;
  regenerating invalidates every existing session.
- **Approval** — a browser submits a join request with its device label, IP and
  User-Agent. The request appears in the app (and in the foreground notification)
  until the host taps **Approve** or **Deny**.
- **Open** — no authentication. Anyone on the network can access shared files;
  use this only when the network itself is trusted.

Session tokens are 32 random bytes encoded as URL-safe Base64. They are accepted
as an `HttpOnly; SameSite=Lax` cookie or as `Authorization: Bearer <token>`.
Active sessions show their client label and IP, with individual disconnect and
**Disconnect all** actions; sessions expire after 24 hours. After five failed PIN
attempts from one IP, that IP is locked out for 60 seconds and receives
`429 Too Many Requests` with a `Retry-After` header. LibreShare Lite implements
the same per-IP lockout, 24-hour session expiry and **Disconnect all** action.
The optional pairing QR carries a separate short-lived token (5 minutes, bounded
count) that is revoked by PIN regeneration, auth-mode changes, **Disconnect all**,
or server stop.

### HTTP API

The native server implements the endpoints used by the bundled web UI. Static
assets and `/api/ping` are public; all file, upload, download, ZIP, text and
storage endpoints require a session unless **Open** mode is selected.

| Method | Path | Purpose |
| --- | --- | --- |
| `GET` | `/`, `/manifest.json` | Web UI and PWA manifest |
| `GET` | `/?t={token}` | Pairing QR login; sets a session cookie and redirects to `/` |
| `GET` | `/api/ping` | Host name/health check (public) |
| `POST` | `/api/auth/pin` | Validate PIN and set session cookie |
| `POST` | `/api/auth/request-approval` | Request host approval |
| `GET` | `/api/auth/poll-approval` | Poll approval status |
| `POST` | `/api/auth/logout` | Revoke the current session |
| `GET` | `/api/storage` | Internal storage totals and free space |
| `GET` | `/api/shara/config` | Resolved Shara preset, concurrency, chunk size and verification flag |
| `GET` | `/api/files` | Shared file list |
| `GET` | `/api/download/{id}` | Download one file (supports `Range`) |
| `GET` | `/api/download-all` | Stream all files as a ZIP |
| `GET`/`POST` | `/api/text` | Read or update shared text |
| `POST` | `/api/upload/init` | Start a resumable upload |
| `GET` | `/api/upload/status` | Committed byte offset |
| `POST` | `/api/upload/chunk` | Upload a chunk (`X-Upload-Id`, `X-Chunk-Offset`, `X-Total-Bytes`, optional `X-Chunk-CRC32`) |
| `POST` | `/api/upload/cancel` | Cancel an upload |

Uploads are written at their declared offset, so the four parallel chunks the
web UI sends can arrive in any order, and an interrupted upload resumes from the
committed offset. Finished uploads are copied to `Downloads/LibreShare` using
`MediaStore.Downloads` on Android 10+ and the public Downloads directory plus
`MediaScannerConnection` on Android 7–9. The private copy is always kept, so a
failed export never loses the file or breaks downloads.

## Project layout

```
shara-core/              Portable C++17 Shara core (C ABI, no Android deps)
├── include/              Public C headers
├── src/                  Auto-tuner, scheduler, CRC32, SHA-256
└── tests/                Host CTest suite

app/src/main/
├── assets/web/          Bundled browser UI (index.html, crc32.js, manifest, eruda)
├── cpp/                 JNI bridge + CMake integration for shara-core
├── java/com/m5devs/libreshare/
│   ├── MainActivity.kt           Compose navigation, permissions, QR codes
│   ├── MainViewModel.kt          Service binding, apps/media/storage state
│   ├── shara/                    Native wrapper, runner, resume state, self-test
│   ├── ShareForegroundService.kt Server/Wi-Fi lifecycle, locks, notification
│   ├── SharePermissions.kt       Per-API runtime permission sets
│   ├── auth/                     PIN/approval sessions, settings, rate limits
│   ├── apps/                     Installed app catalog + safe APK names
│   ├── media/                    MediaStore images/videos/audio repository
│   ├── storage/                  StatFs snapshot + byte formatting
│   ├── export/                   MediaStore/public Downloads export + naming
│   ├── qr/                       QR payload parser, Wi-Fi payload, ZXing bitmaps
│   ├── network/                  Network mode, LAN address helper, peer ping
│   ├── discovery/                NsdPeerManager (mDNS advertising/discovery)
│   ├── server/                   LocalWebServer + resumable SharedFileStore
│   ├── wifi/                     WifiDirectManager (WifiP2pManager + StateFlow)
│   └── ui/                       Material 3 theme, tab screens, QR scanner
└── AndroidManifest.xml           Wi-Fi Direct, service and storage permissions

lite/src/main/
├── java/com/.../lite/            Pure-Java Lite activity, Wi-Fi Direct, server,
│                                  file store, CRC32 and optional Downloads export
├── res/                          Classic XML layout, strings and Holo theme
└── AndroidManifest.xml           API 14 permissions, no AndroidX/Compose
```

## Notes and limitations

- **LibreShare Lite** is a separate pure-Java app for Android 4.0+. It does not
  link `shara-core` because NDK 27 no longer supports `minSdk < 21`; CRC32 and
  SHA-256 use small Java implementations instead. The shared web UI is reused
  directly from `app/src/main/assets/web/`; no browser assets are duplicated.
- Lite keeps its PIN and sessions in memory; upload staging, resumable state and
  the file index persist under the private `files/share/` directory. It has no
  foreground service or approval mode, and uses the conservative config
  `concurrency: 2`, `chunkSizeBytes: 2097152`.
- The foreground service uses the `dataSync` type. Android 15+ may impose a
  time limit on `dataSync` foreground services; very long transfers should be
  watched in that version.
- Session state is held in memory for the lifetime of the sharing service. The
  selected auth mode is persisted, but PINs and sessions are intentionally
  regenerated when the service starts again.
- `eruda.min.js` is only served from debug builds.
- Files received over HTTP are staged under the app's private `files/share/`
  directory while uploading. Completed uploads are also copied to
  `Downloads/LibreShare`; the private copy remains the source used by the server
  for listings, range requests and ZIP downloads. Files added through
  **Add files** stay private.
- On Android 10+ the export uses `MediaStore.Downloads`; no storage permission
  is required. Android 7–9 requires `WRITE_EXTERNAL_STORAGE`, requested when
  sharing starts.
- The app catalog uses a narrow `<queries>` declaration for launcher activities
  instead of broad package visibility. Split APKs are not reconstructed; only
  the base APK is copied and the row explains this.
- The Shara self-test requires the local web server to be running and uses an
  in-process loopback session; it is not exposed as an HTTP endpoint. The test
  temporarily adds a file to the shared list and removes it when finished.

## License

GPL-3.0. See [LICENSE](LICENSE).
