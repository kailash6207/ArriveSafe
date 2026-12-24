# ArriveSafe security audit and release verification

Scope: the Android app in `app/`, including its manifest, dependencies, resources, and packaged release. The new `server/` directory contains the Live voice relay. The app has no iOS, desktop, or web client.

## 1. Vulnerability report

| Finding | What inspection exposed before the change | Treatment |
| --- | --- | --- |
| High: Gemini Live key handling | DEX revealed the private `gemini_api_key` preference, the Gemini SDK host and `BidiGenerateContent?key=`, and the key-entry field. The actual user-entered value was in the device's plaintext preference XML, not hardcoded in the APK. A backup or local data exposure could reveal it. | The app drops the old key during migration. Only the server receives `GEMINI_API_KEY`; the app sends a short-lived bearer to its own relay. Revoke and replace any Google AI Studio key previously entered into an old app, including keys that may survive in historical backups. |
| High: plaintext private trip data | One preferences file, `ArriveSafePrefs`, was opened directly by `ArriveSafeViewModel`, `ArrivalService`, `ArrivalWatchdogReceiver`, `GeofenceBroadcastReceiver`, `ArrivalAlertHelper`, and `SmsSender`. Decompilation revealed keys including `last_phone`, `last_phone_2`, `all_phones`, `last_contact`, `last_dest_name`, `last_lat`, `last_lon`, `last_message`, `last_resolved_address`, `voice_aliases_json`, bookmarked destinations, and trip/timestamp data. Values were visible to anyone with access to the app data or an eligible backup. | Shared access now uses `SecurePreferences` (`EncryptedSharedPreferences`, hardware-backed Android Keystore AES key). Migration copies existing values, then clears the original file after a successful encrypted commit. Android backups and shared-preference transfers are disabled; a device without a hardware-backed key cannot open the app's storage. Sessions and passwords are kept in memory only. |
| High: public geofence receiver | Manifest inspection showed `GeofenceBroadcastReceiver` as exported, and DEX exposed its intent parsing and SMS handling. | The receiver is private; Play services still receives an explicit, app-created `PendingIntent`. Watchdog, SMS status receiver, and service remain private. The launcher is exported intentionally; the dependency's Profile Installer receiver requires `android.permission.DUMP`. |
| Medium: personal information in logs and saved UI state | Compiled log statements contained templates for precise GPS, contact candidates and numbers, dictated text, and outbound SMS bodies. The destination editor also used a saved-state text value. | Removed or redacted the sensitive payload logging and removed destination text from saved instance state. R8 removes application logging in release. Sent SMS and its system notifications are still handled by Android and the carrier. |
| Medium: untrusted network content | The map WebView allowed external navigation while exposing a JavaScript bridge; Leaflet was CDN-loaded without an integrity hash. The short Maps URL resolver followed unvalidated redirect destinations and accepted HTTP. | Platform cleartext ban, explicit modern TLS for app HTTP/WebSocket calls, HTTPS Maps redirect allowlist, WebView navigation and content restrictions, and subresource integrity for Leaflet. The first-party relay supports optional SPKI pinning. WebView tiles and Android geocoding use their platform TLS stacks. |
| Medium: unenforced Live access and client-controlled configuration | Anyone with a Gemini key could configure a model and open the WebSocket from the client; there was no backend account or entitlement check. App settings exposed identifiers such as `is_active`, `was_outside`, `trip_sms_sent`, `notify_already_there`, and `include_maps_link`. No local PIN checks, admin roles, paid-feature checks, or local authentication database were found. | The relay assigns the Live model, checks its own permission at login, on each upgrade and while streaming, and validates permitted frames and tool calls. The remaining trip/SMS switches are local user preferences or state, not security entitlements. Live-triggered SMS and monitoring start now require confirmation on the phone. |
| Low: release metadata | R8 was off. An APK exposed unobfuscated application symbols, method names, and public map/CDN/OSM/Esri endpoints. The package identifier, Android component metadata, UI strings, sample/map search aliases, and protocol names are not secrets. | R8 shrinking and obfuscation are enabled. Keep rules cover the map bridge only where reflection requires them. General Android/library metadata and native symbols required for loading can remain. Keep R8 mapping outside publicly distributed artifacts. |

The source scan found no literal provider keys, passwords, PINs, private keys, database URLs, or private access tokens in the audited Android app. The public map services in use do not require an embedded SDK key. If Google Maps SDK is added later, set its key through a local Gradle/CI input, restrict it to that API and the package `com.example.myapplication`, and associate the signing fingerprint format required by that provider (Google's Android API-key restrictions commonly ask for **SHA-1**, not SHA-256). `apksigner verify --print-certs` prints both; use the Play **app-signing** certificate for Play-distributed builds. Keep debug and production keys separate.

The decompilable `last_radius`, `arrival_sound_vibrate`, `voice_reply_enabled`, `include_time`, `include_battery`, `include_maps_link`, and `notify_already_there` identifiers represent user settings. `is_active`, `was_outside`, `trip_sms_sent`, and `last_arrival_sms_time` represent trip state. Bookmarks and contact aliases are stored under `saved_places_json` and `voice_aliases_json`. Their identifiers may still appear in DEX; the values on disk are encrypted.

## 2. Hardened Android client

- `SecurePreferences.kt` centralizes preference migration and encryption. The initially detected legacy key name can remain visible in DEX because installed upgrades need to remove it.
- `LiveBackend.kt`, `GeminiLiveClient.kt`, `ArriveSafeViewModel.kt`, and `AssistantBottomSheet.kt` implement sign-in and authenticated WSS. Sign-in data is held only in memory; the session expires after 15 minutes. Raw recipient phone numbers and exact coordinates are excluded from dedicated tool result fields. User-provided speech, typed messages and destination/contact labels used in Live voice are still processed by the relay and Google.
- `LocationHelper.kt`, `MapPickerDialog.kt`, the manifest and `res/xml/network_security_config.xml` enforce network restrictions. Tile/geocoding providers necessarily receive map requests and search information.

## 3. Deploy the Live voice relay

`server/server.mjs` serves TLS directly and binds to `127.0.0.1:8443` by default. It is a **single-account, single-process** deployment with in-memory sessions, request limits and one concurrent Live stream. Do not put multiple replicas behind a load balancer without replacing in-memory sessions, limits and live accounting with shared controls. Session state is invalidated when the process restarts. Protect the deployment with provider billing limits. Do not log bearer headers, credentials, audio, chat or upstream request URLs at the edge.

```powershell
Set-Location D:\ArriveSafe\server
npm.cmd ci --ignore-scripts
npm.cmd test
npm.cmd audit --omit=dev
```

Provision the account using a unique password of at most 72 UTF-8 bytes. For a local operator, this PowerShell command prompts without echo and sends the password over stdin to bcrypt; store only the resulting hash:

```powershell
$pw = Read-Host "Live voice account password" -AsSecureString
$previousOutputEncoding = $OutputEncoding
try {
    $OutputEncoding = [System.Text.UTF8Encoding]::new($false)
    [System.Net.NetworkCredential]::new("", $pw).Password | node .\hash-password.mjs
} finally {
    $OutputEncoding = $previousOutputEncoding
    Remove-Variable pw
}
```

Set these **server-side environment variables** with your deployment's secret manager:

| Variable | Value |
| --- | --- |
| `ARRIVESAFE_USER` | Login username |
| `ARRIVESAFE_PASSWORD_HASH` | The salted bcrypt hash above; preserve `$` characters verbatim |
| `GEMINI_API_KEY` | A fresh provider key restricted to the Gemini API |
| `GEMINI_LIVE_MODEL` | Provider model resource, e.g. `models/gemini-2.5-flash-native-audio-preview-12-2025` if available for the account |
| `GEMINI_CHAT_MODEL` | Optional text model resource, e.g. `models/gemini-2.5-flash` if available for the account. Omit to disable AI chat. |
| `LIVE_VOICE_ENABLED` | Set to `true` to grant this account Live access |
| `TLS_CERT_FILE`, `TLS_KEY_FILE` | Full certificate chain and private key, outside source and APK, for the HTTPS hostname |
| `HOST`, `PORT` | Bind address and port appropriate for your TLS deployment |

Run `npm.cmd start`. Endpoints: `POST /v1/session` authenticates, `GET /v1/session` returns current permissions, `DELETE /v1/session` revokes the token and closes its stream, and `WSS /v1/live` checks credentials and permission before connecting to Gemini. Sign-in attempts, payload sizes and rates, connection duration and concurrent streams are bounded. No arbitrary provider URLs or client setup frames are accepted. Offline trip monitoring and direct phone SMS don't require an account.

Text chat uses authenticated `POST /v1/chat`. Sign in through the assistant's account menu, then turn on **AI chat** to share recent chat text with Gemini. The client removes recognized phone numbers and coordinates; other text, such as place names, can still be shared. The text model has no tools to send SMS or modify trips. Recent chat is separately kept in the app's encrypted storage and can be deleted with **Clear Chat**.

## 4. Build and sign a release

In `app/build.gradle.kts`, `isMinifyEnabled = true` enables R8 and `isShrinkResources = true` removes unused resources. `app/proguard-rules.pro` strips release logging, renames source-file metadata, and keeps annotated methods used by Leaflet's bridge.

```powershell
Set-Location D:\ArriveSafe
$env:JAVA_HOME = 'D:\.gradle\jdks\eclipse_adoptium-21-amd64-windows.2'
$env:GRADLE_USER_HOME = 'D:\.gradle'
.\gradlew.bat testDebugUnitTest assembleRelease '-ParriveSafeBackendUrl=https://voice.example.com'
```

Use your actual TLS hostname. With no backend property, the APK builds and runs offline features, but Live voice is unavailable. The URL is public configuration. For optional pinning add `'-ParriveSafeBackendPins=sha256/<active-base64>,sha256/<backup-base64>'` with two different real SPKI hashes. Compute a pin from each approved certificate with `openssl x509 -in cert.pem -pubkey -noout | openssl pkey -pubin -outform DER | openssl dgst -sha256 -binary | openssl base64 -A` in a binary-safe shell. Deploy a backup pin before rotating keys; don't pin public map services or a hostname whose rotation you don't control.

Gradle emits `app/build/outputs/apk/release/app-release-unsigned.apk`. Sign using the established release/signing workflow (signing credentials never enter the Gradle properties above). For a locally distributed APK, `apksigner sign --ks /path/to/release.jks --out app-release.apk app/build/outputs/apk/release/app-release-unsigned.apk`, then `apksigner verify --verbose --print-certs app-release.apk`. A device already using a debug-signed APK needs an update with the same signing identity to preserve data.

## 5. Verify the compiled APK

Windows PowerShell (no decompiler installation required for the first pass):

```powershell
Set-Location D:\ArriveSafe
$apk = (Resolve-Path 'app\build\outputs\apk\release\app-release-unsigned.apk').Path
$sdk = "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.1.0"
$out = Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString())
Add-Type -AssemblyName System.IO.Compression.FileSystem
[IO.Compression.ZipFile]::ExtractToDirectory($apk, $out)
$pattern = 'AIza[0-9A-Za-z_-]{30,}|sk-(proj-)?[0-9A-Za-z_-]{20,}|AKIA[A-Z0-9]{16}|BEGIN [A-Z ]*PRIVATE KEY|generativelanguage\.googleapis\.com|BidiGenerateContent\?key='
Get-ChildItem $out -Filter 'classes*.dex' | ForEach-Object {
    $dex = [Text.Encoding]::ASCII.GetString([IO.File]::ReadAllBytes($_.FullName))
    if ($dex -cmatch $pattern) { throw "Unexpected credential or direct upstream endpoint in $($_.Name)" }
    if ($env:GEMINI_API_KEY -and $dex.Contains($env:GEMINI_API_KEY)) { throw "Provider key found in $($_.Name)" }
}
& "$sdk\aapt2.exe" dump xmltree --file AndroidManifest.xml $apk |
    Select-String 'allowBackup|usesCleartextTraffic|debuggable|exported|GeofenceBroadcastReceiver'
Get-ChildItem (Join-Path $out 'lib') -Filter '*.so' -Recurse | ForEach-Object {
    $elf = [Text.Encoding]::ASCII.GetString([IO.File]::ReadAllBytes($_.FullName))
    if ($elf -cmatch '\.(debug_[a-z_]+|zdebug_[a-z_]+|symtab)\x00') { throw "Unexpected debug section in $($_.FullName)" }
}
```

Run from the project root in Bash/WSL with `unzip`, GNU `strings`, `rg`, `readelf` and `jadx` installed:

```bash
APK=app/build/outputs/apk/release/app-release-unsigned.apk
OUT=$(mktemp -d)
unzip -q "$APK" -d "$OUT"
for dex in "$OUT"/classes*.dex; do strings -a "$dex"; done > "$OUT/dex-strings.txt"
rg -l 'AIza[[:alnum:]_-]{30,}|sk-(proj-)?[[:alnum:]_-]{20,}|AKIA[A-Z0-9]{16}|BEGIN [A-Z ]*PRIVATE KEY|postgres(ql)?://|mongodb(\+srv)?://|BidiGenerateContent\?key=|generativelanguage\.googleapis\.com' "$OUT/dex-strings.txt"
# Expect no hit. Also search for values specific to your deployment without printing them:
if [ -n "${GEMINI_API_KEY:-}" ]; then
  printf '%s\n' "$GEMINI_API_KEY" | rg -qF -f - "$OUT/dex-strings.txt" && exit 1
fi
jadx -d "$OUT/jadx" "$APK"
rg -n 'usesCleartextTraffic|networkSecurityConfig|allowBackup|GeofenceBroadcastReceiver|debuggable' "$OUT/jadx/resources/AndroidManifest.xml"
rg -n ' -> ' app/build/outputs/mapping/release/mapping.txt | head
find "$OUT/lib" -name '*.so' -exec sh -c 'echo "$1"; readelf -SW "$1" | grep -E "\.debug_|\.zdebug_|\.symtab" || true' sh {} \;
unzip -Z1 "$APK" | rg '(mapping\.txt|\.map$|\.env|\.pem|\.key$)'
```

The manifest should show cleartext and backups disabled, the geofence receiver unexported, and no `debuggable=true`. The APK should not package the R8 mapping, deployment keys, or environment file. Native `.dynsym` and Android/Compose protocol names can remain. `strings`/regex scans and obfuscation do not prove absence of every credential or make a client impossible to reverse engineer; server-side authorization and keeping server credentials out of all build inputs are the actual trust boundary. Retest geofence/SMS on a real phone and test Google upstream access with a deployed relay before distributing a production update.

The verified unsigned build passed release lint and 21 Android unit tests. Its packaged DEX contained no matches for the credential/upstream checks above, and none of its four packaged native libraries contained `.debug_*` or `.symtab` sections. Three relay tests and a loopback TLS integration test with a mock Gemini upstream passed. The production relay and a phone upgrade were not verified.
