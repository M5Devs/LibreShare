# LibreShare

LibreShare shares files between devices on a local network with no internet
connection. The phone creates a **Wi-Fi Direct** group and serves a small web
app from an embedded HTTP server, so Android, iOS, Windows and Linux devices can
join the network and transfer files in a browser.

The project is now a **native Android app written in Kotlin** (Jetpack Compose +
Material 3). The previous Flutter/Dart implementation was removed in favour of
the platform APIs, which keeps the APK small and gives direct access to
`WifiP2pManager`.

## Requirements

- Android 7.0 (API 24) or newer
- Wi-Fi Direct support on the host phone
- JDK 17 and Android SDK 35 to build

On Android 13+ allow notifications so the ongoing transfer notification and its
**Stop** action stay visible. On Android 7–9 grant storage permission if you want
completed uploads copied to `Downloads/LibreShare`. Media access is requested
lazily from the **Media** tab and never blocks Wi-Fi Direct sharing.

## Build

```bash
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

The HTTP API has Robolectric tests that exercise the real server over a socket:

```bash
./gradlew testDebugUnitTest
```

Install it on a device with:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Release builds are not signed in CI; add a signing config before publishing.

## How it works

1. Tap **Start sharing**. The app requests the permission needed by the running
   Android version (`ACCESS_FINE_LOCATION` on Android 7–12,
   `NEARBY_WIFI_DEVICES` on Android 13+) and creates a Wi-Fi Direct group with
   `WifiP2pManager.createGroup()`, making the phone the group owner.
2. The group SSID, passphrase and host address (usually `192.168.49.1`) appear
   in the app. Copy them with the copy buttons, or scan one of the two QR codes:
   one joins the Wi-Fi network, the other opens the web app.
3. Join that Wi-Fi network from another device and open
   `http://192.168.49.1:8080` in a browser.
4. Enter the 6-digit PIN shown in the app, or request host approval if the
   **Approval** mode is selected. The browser then receives an HttpOnly session
   cookie and can use the file API.
5. The embedded server serves the bundled web UI from
   `app/src/main/assets/web/` and exposes the JSON API it uses.
6. `ShareForegroundService` keeps the group and server alive while the screen is
   off or the app is in the background, holding a partial wake lock and a
   high-performance Wi-Fi lock only while sharing. Its notification shows the
   SSID/URL, pending approval count and a **Stop** action.

The local web server starts and stops with the Wi-Fi Direct group. It can also
be toggled independently from the server switch.

The app also has three tabs:

- **Share** — connection details, QR codes, storage usage, access control,
  server controls and the shared file list.
- **Apps** — launchable installed apps with search and an optional system-app
  filter. Sharing copies the app's base APK into `SharedFileStore`; split APKs
  are marked and only the base APK is shared.
- **Media** — images, videos and audio from `MediaStore`, with category chips
  and multi-select sharing. Media permissions are requested only when this tab
  is opened, with a retry button and a system-picker fallback if denied.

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
**Disconnect all** actions. After five failed PIN attempts from one IP, that IP
is locked out for 60 seconds and receives `429 Too Many Requests`.

### HTTP API

The native server implements the endpoints used by the bundled web UI. Static
assets and `/api/ping` are public; all file, upload, download, ZIP, text and
storage endpoints require a session unless **Open** mode is selected.

| Method | Path | Purpose |
| --- | --- | --- |
| `GET` | `/`, `/manifest.json` | Web UI and PWA manifest |
| `GET` | `/api/ping` | Host name/health check (public) |
| `POST` | `/api/auth/pin` | Validate PIN and set session cookie |
| `POST` | `/api/auth/request-approval` | Request host approval |
| `GET` | `/api/auth/poll-approval` | Poll approval status |
| `POST` | `/api/auth/logout` | Revoke the current session |
| `GET` | `/api/storage` | Internal storage totals and free space |
| `GET` | `/api/files` | Shared file list |
| `GET` | `/api/download/{id}` | Download one file (supports `Range`) |
| `GET` | `/api/download-all` | Stream all files as a ZIP |
| `GET`/`POST` | `/api/text` | Read or update shared text |
| `POST` | `/api/upload/init` | Start a resumable upload |
| `GET` | `/api/upload/status` | Committed byte offset |
| `POST` | `/api/upload/chunk` | Upload a chunk (`X-Upload-Id`, `X-Chunk-Offset`, `X-Total-Bytes`) |
| `POST` | `/api/upload/cancel` | Cancel an upload |

Uploads are written at their declared offset, so the four parallel chunks the
web UI sends can arrive in any order, and an interrupted upload resumes from the
committed offset. Finished uploads are copied to `Downloads/LibreShare` using
`MediaStore.Downloads` on Android 10+ and the public Downloads directory plus
`MediaScannerConnection` on Android 7–9. The private copy is always kept, so a
failed export never loses the file or breaks downloads.

## Project layout

```
app/src/main/
├── assets/web/          Bundled browser UI (index.html, manifest, eruda)
├── java/com/m5devs/libreshare/
│   ├── MainActivity.kt           Compose navigation, permissions, QR codes
│   ├── MainViewModel.kt          Service binding, apps/media/storage state
│   ├── ShareForegroundService.kt Server/Wi-Fi lifecycle, locks, notification
│   ├── SharePermissions.kt       Per-API runtime permission sets
│   ├── auth/                     PIN/approval sessions, settings, rate limits
│   ├── apps/                     Installed app catalog + safe APK names
│   ├── media/                    MediaStore images/videos/audio repository
│   ├── storage/                  StatFs snapshot + byte formatting
│   ├── export/                   MediaStore/public Downloads export + naming
│   ├── qr/                       Wi-Fi QR payload and ZXing bitmap generation
│   ├── server/                   LocalWebServer + resumable SharedFileStore
│   ├── wifi/                     WifiDirectManager (WifiP2pManager + StateFlow)
│   └── ui/                       Material 3 theme and tab screens
└── AndroidManifest.xml           Wi-Fi Direct, service and storage permissions
```

## Notes and limitations

- **LibreShare Lite (API 14) is not part of this codebase.** Only the main app
  was migrated.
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

## License

GPL-3.0. See [LICENSE](LICENSE).
