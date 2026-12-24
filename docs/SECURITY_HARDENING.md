# Assistant integration and security hardening

**Implementation branch:** `fix/assistant-security-hardening`  
**Base:** `work/android-backend-interop`  
**Research/implementation date:** 24 December 2026  
**Status:** Implemented changes are committed; CI is the build/test authority. Physical-device testing has not yet been performed.  
**Scope:** Android client only. LanternKB was inspected across all branches for backup/authentication patterns but was not modified.

---

## 1. Summary

This pass makes the Android Assistant entry point less misleading, reduces credential exposure, protects saved API keys at rest, and blocks unencrypted requests to public hosts.

It intentionally does **not** claim that Lantern is now a full agent or a complete replacement for Google Assistant. The current work provides a clearer, accessible voice-interaction entry surface and a safer route into the existing chat/voice experience. A persistent assistant session, screen-context ingestion and general LLM tool execution remain future work.

### Changes in this branch

- Accessible `VoiceInteractionSession` surface with explicit **Open Lantern chat** and **Dismiss** actions.
- One-use, time-limited in-process token required before an Assist invocation can trigger optional auto-listening.
- Repeated Assist launches routed to the existing chat activity through `onNewIntent`.
- API keys masked in the server settings UI and the server-settings window protected by `FLAG_SECURE`.
- Plain JSON settings export strips active and saved-server credentials.
- Old plaintext JSON backups are sanitised on import; old keys in the file are ignored.
- Existing local credentials are preserved only for a saved-server URL that matches a profile already on the receiving device.
- Active and saved-server API keys are encrypted at rest using AES-GCM with an Android Keystore key.
- Legacy plaintext preference keys are migrated to encrypted values as they are read.
- Android cloud backup and device-to-device transfer exclude `shared_prefs/settings.xml`, which contains credentials.
- All public cleartext HTTP endpoints are blocked, whether or not a Bearer key is configured.
- API credentials are scoped to exact normalized server URLs. A newly discovered host, same-port listener, or DHCP/IP-change reconnect cannot inherit a previous endpoint key; only an exact saved profile can supply it.
- Manual URL edits clear the pending API-key field, and a credential-free settings import that changes the active URL clears the active key.
- Incoming images from exported `ACTION_SEND` entry points are attached for review and no longer auto-submitted; the user must press Send.
- Text received through `ACTION_SEND` is populated into the composer and waits for user action.
- Private/local HTTP remains supported for local inference servers but is explicitly warned as unencrypted.
- Automatic redirects are disabled for HTTP probes and the OkHttp chat client to prevent HTTPS-to-HTTP downgrade/redirect leakage.
- Numeric look-alikes such as a public hostname beginning with `192.168.1.5.` and integer/hex IPv4 aliases are not treated as private LAN hosts.
- Model generation and TTS now use separate foreground services: the generation component declares only `dataSync`, while the speech component declares only `mediaPlayback`. Each has its own notification and start/stop lifecycle.
- Android 15+ `Service.onTimeout(startId, fgsType)` is handled for `dataSync`: the current OkHttp generation call is cancelled, locks are released, and the generation service calls `stopSelf()` immediately. The independent speech service is not part of that timeout path and can continue to represent active TTS playback.
- Partial CPU wake locks are bounded to six-hour leases. Wi-Fi locks are used only on API 26–33, where high-performance mode can keep the radio active with the screen off; API 34+ remaps that mode to foreground-only low-latency behavior, so Lantern does not acquire an ineffective Wi-Fi lock there.
- Chat streaming now has a five-minute per-read idle timeout plus stream-activity tracking. Liveness probes are deferred while bytes are actively arriving, so long reasoning streams are not interrupted by unnecessary model-list polls.
- A data-sync timeout is always honored for the foreground-service type; it cancels the active generation and does not rely on an Activity start ID to decide whether the system deadline still applies.
- CPU and Wi-Fi wake locks use six-hour maximum leases as a fail-safe; the Wi-Fi lock is held only during generation.
- The assistant entry surface uses density-independent padding and 56 dp actions for consistent touch targets.
- Focused tests cover credential redaction, local credential retention, credential encryption/tampering, Assist launch tokens and transport policy.

---

## 2. Assistant integration: what it does now

The manifest already declares `ACTION_ASSIST`, `VoiceInteractionService` and `VoiceInteractionSessionService`. The prior session immediately launched the normal Activity and hid itself, with no session UI.

The new session presents a native Android view with:

- A heading identifying Lantern.
- A short statement that Lantern is ready and will not read the current screen automatically.
- An explicit **Open Lantern chat** button.
- A **Dismiss** button.

Opening chat uses `VoiceInteractionSession.startVoiceActivity()`. The launched intent carries a random, one-use capability token issued by Lantern's session. The Activity consumes the token once, with a 30-second lifetime. A third-party application that sends an ordinary explicit `ACTION_ASSIST` intent cannot supply that random token and therefore cannot force the app's optional auto-listening setting to launch the microphone.

Repeated valid Assist launches update the existing Activity through `onNewIntent()` and route the current UI to chat instead of silently creating a second conversation window.

### Intentional privacy boundary

This pass does not implement automatic screen scraping. Lantern does not read the current foreground application's screen or forward its `AssistStructure`/content to an inference server. The session says so explicitly.

The full Android assistant work still outstanding is:

- A session/controller that owns a live turn independently of the Activity lifecycle.
- A persistent in-session response surface instead of handing off to the full chat Activity.
- Explicit, user-visible consent for any future screen-context feature.
- Direct Actions and a typed tool registry.
- Model tool-call streaming and validated action execution.
- A complete recognition state machine for cancellation, no-speech, provider errors, timeout and privacy disclosure.
- Session process-death recovery and instrumentation tests on supported Android versions.

The current integration is now an honest accessible hand-off, not a full autonomous assistant. The auto-start voice setting remains opt-in.

---

## 3. Credential storage and export

### Before this change

The active API key was stored in the `settings` SharedPreferences file. Saved server profiles serialized their keys into the `saved_servers` JSON preference. The plaintext JSON export copied both values, including each saved server's key. This meant a normal human-readable settings export could contain bearer credentials.

### New at-rest storage

`CredentialVault` encrypts each non-empty active or saved-server API key using:

- Android Keystore AES key, 256-bit.
- AES/GCM/NoPadding.
- 96-bit random IV.
- 128-bit GCM authentication tag.
- Versioned storage prefix and authenticated additional data.
- A fresh IV for each encryption.

The Keystore key is not included in Android backup. Encrypted preference values are therefore device-bound; copying only the ciphertext to another installation does not make the original API key available there.

Old plaintext preference values are read as plaintext once, encrypted, and committed back to SharedPreferences. If an encrypted value cannot be authenticated (for example, the Keystore key is missing/reset), Lantern clears that unusable key rather than sending ciphertext or crashing the chat path. The user must re-enter that credential.

### Human-readable JSON transfer

The JSON format remains a *settings-transfer convenience*, not the full backup format.

- Export omits the active key.
- Export recursively removes key, API-key, token, authorization, password, secret and credential fields from saved-server JSON.
- Import of older JSON backups ignores embedded secrets.
- A matching key already present locally is retained only when the imported saved-server URL matches the existing server URL.
- If an imported settings file changes the active server URL, the active top-level key is cleared. A key is never carried from the previous active endpoint to a new URL.
- New or unmatched server profiles import without credentials.
- Other safe settings and optional text-only history remain supported.

This ensures credentials are not smuggled into old backup files and prevents a downloaded JSON backup from injecting someone else's server key.

### Android OS backup

The manifest now uses both legacy full-backup rules and Android 12+ data-extraction rules to exclude:
- `shared_prefs/settings.xml`, which contains API keys and ordinary app settings.
- The entire SQLite database domain, including `lantern.db`, which contains conversation prompts, replies and attachment metadata.
- The app-private `files/attachments/` directory, which contains image and audio payloads.

These exclusions apply to cloud backup and device-to-device transfer. Conversations and attachments therefore remain local unless the user explicitly exports them through Lantern. The manual JSON export can include text-only conversation history, but it does not include binary attachments. The full encrypted ZIP/SQLite/attachment archive is not yet integrated into the UI, so there is currently no one-click portable full backup. This is a deliberate privacy trade-off until that authenticated archive/restore path is complete.

---

## 4. Network transport security

Lantern needs HTTP support for local Ollama and other LAN-only inference servers, many of which do not offer HTTPS. Removing all cleartext support would break legitimate home-LAN use cases, so the code now applies an address policy and an endpoint-bound credential policy.

### Permitted over HTTP

- Loopback.
- RFC1918 IPv4 private ranges.
- IPv4 link-local.
- IPv6 loopback, link-local, site-local and unique-local.
- `localhost`, `.localhost`, `.local` and `.home.arpa` names. Bare single-label names are deliberately rejected because resolver search domains could map them to public hosts; use a `.local` name or private IP address.

These are still **unencrypted** connections. Other devices able to observe the LAN may see prompts, attachments and Bearer keys. The UI warns users and recommends HTTPS.

### Blocked over HTTP

A public fully qualified host is blocked before a request is sent, regardless of whether an API key is configured. This avoids leaking prompts and image/audio payloads, not merely the Authorization header.

HTTPS endpoints remain allowed.

### Endpoint-bound credentials

The active API key is not a general app-wide password. It belongs to the server URL it was entered for.

- Selecting a discovered server resolves a credential only from a saved profile with that exact normalized URL, or from the active key if the URL is unchanged.
- Editing a manual server URL clears the pending key field.
- A new host on the same port does not receive the old host's key.
- Automatic reconnect after an IP/host change tries the new endpoint without the old credential unless an exact saved profile exists for that new URL.
- If a user changes the active URL through settings restore, the active key is cleared.

This prevents accidental bearer-token forwarding when discovery finds another service on a familiar port, or a DHCP address changes.

### Redirects

The HTTPURLConnection-based probe paths set `instanceFollowRedirects=false`. The OkHttp chat client disables both HTTP and SSL redirects. An inference endpoint is not expected to behave like a browser page; redirect responses now fail closed instead of allowing a configured URL to bounce the client to another scheme/host.

### Important limit

`android:usesCleartextTraffic="true"` remains in the manifest because local HTTP inference is still a supported feature. The security boundary is enforced in the shared URL validator and the request entry points. New server request code must call `ServerUrlValidator.requireSafeConnectionTransport(base)` before opening a connection. A future network client should centralise this policy further rather than introducing ad-hoc URL requests.

---

## 5. Backup research from LanternKB

All seven LanternKB branches were enumerated:

- `main`
- `initial-baseline`
- `job1-cache-refactor`
- `job2-http-lifecycle`
- `fix/reindex-cache-readiness`
- `feature/transparent-proxy-api`
- `feature/embedding-provider-abstraction`

The SQLite backup guide exists on `main`, `fix/reindex-cache-readiness` and `feature/embedding-provider-abstraction`. The latest version documents the better operational approach.

Useful principles carried into the Android security work:

1. **Do not raw-copy live SQLite/WAL files.** Use a consistent SQLite snapshot method.
2. **Stage first.** Do not write directly over the live data or publish a partial backup.
3. **Verify before publish/restore.** Check integrity and foreign keys, compare row counts, and record SHA-256.
4. **Preserve rollback material.** Keep the last working database/sidecars until the restored state has passed service-level checks.
5. **Separate code rollback from data rollback.** Git history does not reverse database writes.
6. **Keep credentials separated.** LanternKB deliberately separates client-to-proxy `LANTERN_KB_API_KEY` from server-to-upstream `UPSTREAM_API_KEY`. Lantern should only know the client-side proxy key, and its backup workflow should never put an upstream credential on the phone.

Lantern itself already has the foundations of a future full encrypted archive: an AES-GCM/PBKDF2 envelope, streaming ZIP writer, strict ZIP reader/extractor, SHA-256 manifest, and a transactionally consistent SQLite snapshot. However, the staged attachment/settings packaging, cross-validation and crash-recoverable restore coordinator are still incomplete. This pass deliberately did **not** expose that unfinished pipeline in the UI or claim it as a production full-backup feature.

A future full archive must decrypt the device-bound credential only inside the password-protected archive operation and re-encrypt it under the destination device's Keystore key after successful authenticated restore. The backup password and derived key must never be stored in preferences or logs.

---

## 6. Test coverage added

- Plain JSON export strips active and saved-server credentials.
- Old plaintext backup import discards embedded keys.
- Matching local saved-server credentials survive import.
- Unmatched saved-server profiles do not import credentials.
- Nested JSON secret fields are stripped.
- Credential envelope round-trip, random IV, tamper detection, wrong-key rejection, unknown version and truncated envelope.
- Legacy plaintext detection for migration.
- One-use Assist token, expiry, blank and wrong-token behavior.
- HTTPS, private LAN HTTP, explicit local DNS suffixes, public HTTP, public numeric-host aliases and no-key public HTTP transport decisions.
- Active-key reuse only for the same URL, exact saved-profile key resolution, and no key reuse for newly discovered same-port hosts or IP changes.
- Generation-only `dataSync` and speech-only `mediaPlayback` type selection, plus API-level Wi-Fi lock policy.

GitHub Actions workflow on this branch runs:

`testDebugUnitTest assembleDebug`

The build/test result must be checked on the current branch head before treating the implementation as verified. No physical-device test or TalkBack/SandFly regression has been performed in this pass.

---

### mDNS discovery reliability

The Android client now acquires a short-lived `WifiManager.MulticastLock` while performing DNS-SD discovery on Android 12 and earlier, and on Android 13 devices before T extension 7. It releases the lock on normal timeout/completion and coroutine cancellation. Android 13 T extension 7+ and later releases use the platform-managed behavior.

A pure policy test covers the API/extension boundary. This does not prove discovery works on every router, VLAN or Wi-Fi chipset; physical-device discovery still needs verification. The lock is deliberately scoped only to the short discovery interval and is never retained during chat or inference.

## 7. Remaining risks and next work

1. A real assistant session needs a durable controller and dedicated UI state rather than the current Activity hand-off.
2. AppFunctions / Android system-agent integration remains future work; the internal tool registry and model tool-call engine are not implemented.
3. Screen context remains intentionally off; future context must be explicit, scoped and previewed before it is sent.
4. The full encrypted backup/archive restore pipeline remains unfinished and must not be treated as complete.
5. Android Keystore migration needs testing on physical Android devices, including how credential recovery behaves after app-data restore/reinstall.
6. The transport validator is a shared guard but must remain mandatory for every newly added network path. Redirects are deliberately disabled.
7. Test the voice-interaction surface with TalkBack and SandFly where supported, including physical assistant gesture, explicit dismissal, auto-start off/on, repeated invocation and microphone permission denial.
8. Test public HTTP refusal and private-LAN HTTP with both direct Ollama and LanternKB, then test HTTPS with a valid certificate.
9. Test Android 17 local-network permission and Android 18 beta behavior separately; this branch does not claim API 37/38 device verification.

---

## 8. Source references

- [Lantern Assistant VoiceServices](../app/src/main/java/com/localchat/app/VoiceServices.kt)
- [Lantern Activity and request routing](../app/src/main/java/com/localchat/app/MainActivity.kt)
- [CredentialVault](../app/src/main/java/com/localchat/app/CredentialVault.kt)
- [PlainSettingsBackup](../app/src/main/java/com/localchat/app/PlainSettingsBackup.kt)
- [ServerUrlValidator](../app/src/main/java/com/localchat/app/ServerUrlValidator.kt)
- [Backup crypto/ZIP design](BACKUP_RESTORE_DESIGN.md)
