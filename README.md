# Lantern

**Lantern is an accessible Android chat client for local network language-model servers.** It is built in Kotlin with Jetpack Compose and is designed for TalkBack, voice interaction, and private, user-selected inference endpoints.

- **Author:** Majid Hussain
- **Latest release:** [GitHub Releases](https://github.com/mhussaincov92/Lantern/releases/latest)
- **Android:** `minSdk 26`, `compileSdk 36`
- **Release application ID:** `com.localchat.app` (`Lantern`)\n- **Debug application ID:** `com.localchat.app.dev` (`Lantern Dev`; installs alongside the release app)
- **License:** MIT

Lantern can be selected as Android's Digital Assistant. It does not require a Lantern account.

## Features

### TalkBack-first navigation and live chat

Lantern uses separate full screens with a labeled Back action: Main Chat, Chat History, Server Setup, Saved Servers, Select Model, Settings, dedicated Speech & Accessibility, Assistant & Audio, Camera Settings, Guided Focus & Vision Assistance, Ollama Model Memory, RAM Saver & Performance, TTS Engine, Choose Voice, System Prompts, and Backup & Restore. New Chat clears the active conversation and announces the action. Controls use descriptive labels, heading semantics, single-focus switch/radio actions, polite state announcements, and accessible touch targets. The UI uses standard Android/Compose accessibility semantics rather than detecting or depending on one reader, with TalkBack and SandFly as primary compatibility targets. SandFly also supports physical-keyboard layouts for NVDA, JAWS and Orca and braille displays; its keyboard/braille checks are listed in [the accessibility acceptance plan](docs/ACCESSIBILITY_ACCEPTANCE.md). Generation updates remain concise; failures, interruption, permission states, and completion are announced without repeating the same message through both a live region and a separate accessibility announcement.

The chat screen shows user prompts in bubbles, assistant replies in readable cards, and attached photo thumbnails. While a response is pending it reports **Working…**, **Analyzing image…**, or **Generating…**. Generation speed can show an estimated tokens-per-second (`t/s`) footer. Optional subtle earcons signal voice-input readiness, audio-recording start/completion, generation start/completion, and photo capture. They are controlled by **Settings → Assistant & Audio → Play subtle audio cues**.

### Local network servers

On Wi-Fi, Lantern scans the device's `/24` subnet in parallel for these default endpoints:

| Backend | Port | Discovery endpoint |
| --- | ---: | --- |
| Ollama | 11434 | `/api/tags` |
| Microsoft Foundry Local | 5272 | `/v1/models` |
| KoboldCpp | 5001 | `/v1/models` |
| llama.cpp and OpenAI-compatible servers | 8080, 8000, 5000, 1234 | `/v1/models` |

You can also enter an `http://` or `https://` server URL manually, set an optional API key, test the connection, and select a model. The chosen endpoint and model persist across restarts. Chat completions stream over SSE through `/v1/chat/completions`; Ollama uses its native `/api/chat` format, including the raw base64 image array for vision. Streams may run for as long as data continues to arrive, but a five-minute socket-read idle timeout prevents a silent half-open connection from leaving the chat stuck forever. Liveness probes back off while data is arriving. If a request is interrupted, Lantern saves the user turn and its latest assistant checkpoint when storage succeeds; it does not automatically resend the request.

Lantern supports Ollama, Microsoft Foundry Local, llama.cpp's `llama-server`, KoboldCpp, LM Studio, LanternKB, and other servers that implement the supported Ollama or OpenAI-compatible APIs. Vision requires a vision-capable model on the selected server.

When a connection drops, Lantern retries the exact configured endpoint using capped backoff (from five seconds up to two minutes). It watches Android's default network, so recovery works across Wi-Fi and mobile-data changes, and rechecks when the app resumes. For local servers it can periodically suggest other compatible devices, but it never silently switches to a different host or forwards the previous server's API key to that host. HTTP 401/403 errors are reported as authentication problems rather than network loss.

### Camera, photos, and vision

The bottom attachment menu offers Take Photo and Choose from Gallery. The chat also has Quick Describe Photo and optional Read Text (OCR) camera shortcuts. CameraX provides an in-app preview, a labeled flashlight/torch toggle, and a large Capture Photo action. Volume Up and Volume Down can be used as a physical shutter. The in-app camera supports up to four photos per chat turn. Camera Settings provides Off, 3, 5, and 10 second capture countdowns, haptic feedback, and the volume shutter toggle. Guided Focus & Vision Assistance offers tapped-area CameraX focus metering, Camera2 AF state cues with image-analysis fallback for GSI devices with incomplete AF callbacks, optional focus haptics/speech, and automatic torch on low-light scenes.

Photos are downsampled while decoding to a maximum dimension of 1024 pixels, or 512 pixels in Ultra-Low-RAM mode; transparent pixels are composited onto white and the result is compressed as JPEG. Images shared from other apps start a fresh chat and are attached for review; the user explicitly presses Send before any image is forwarded to the selected inference server. Shared text is placed in a new chat but is not submitted automatically. Text and Markdown files can also be attached up to 1 MiB. Photo capture, attachment, and countdown actions provide TalkBack feedback; haptic vibration can be disabled in Camera Settings.

### Speech and assistant mode

The TTS Engine screen lists the system default and installed speech engines, including engines such as Pocket TTS and Google TTS when installed and visible to Android. It has a separate Choose Voice page with searchable provider-reported voice details. Changing engines does not automatically open the voice picker; use Choose Voice whenever you want to browse or change voices. Preview the selected voice with Test Voice, enable Auto-Read, and set speech rate from 0.75× to 2.5×. Long answers are split into safe sentence-oriented chunks. Each completed assistant reply has Listen/Stop, Copy, Share, Regenerate, and Shorter/Longer actions. Optional Hands-free Conversation Loop opens voice recognition one second after TTS finishes; Quick Chat sends recognized voice directly. Volume Down can stop TTS and launch voice recognition.

Lantern registers `ACTION_ASSIST` and Android VoiceInteractionService components. Its voice-interaction session presents a small, accessible Lantern entry surface with explicit **Open Lantern chat** and **Dismiss** actions. Opening chat uses a one-use in-process launch capability; an arbitrary app cannot force the optional auto-listening flow merely by sending an `ACTION_ASSIST` intent. To make Lantern the active assistant, open **Settings → Apps → Default apps → Digital assistant app** (wording may vary by Android build), select Lantern, then enable **Auto-start Voice Input when launched as Assistant** if you want the system assistant gesture to open speech recognition immediately. With it disabled, Lantern opens chat and waits for an explicit voice or text action. Lantern does not automatically capture or forward the foreground screen. Android may continue to use its own configured speech-recognition provider for RecognizerIntent voice input.

### Prompts, history, and performance

- Conversations are stored locally, titled from their first prompt, and can be reopened or deleted from Chat History. Export an active chat as `.txt`.
- System Prompts lets you create, select, edit, and delete prompt presets and import or export a prompt as `.txt`.
- Backup & Restore exports/imports Lantern settings as `.json`, including server, speech, camera, prompt, assistant, and RAM Saver settings. Text-only conversation history is optional. API keys and binary attachments are not included in this plaintext JSON transfer.
- RAM Saver provides selectable image edges (256–1,024 px), JPEG quality (45–90%), a one-to-four-photo cap per message, optional thumbnail previews, and a context window from one to 50 turns or all turns. Smaller images/quality and fewer photos reduce attachment size; a shorter context reduces the request sent to the inference server. These controls affect new photo processing and request context, not the stored conversation.
- Photo previews are decoded off the UI thread, downsampled to a maximum 256-pixel edge, and use RGB_565 bitmaps. After a response is durably checkpointed in SQLite, file-backed attachment references replace the active chat's inline Base64 strings. The SQLite attachment files remain the durable copies; if the reload fails, Lantern keeps the in-memory content rather than discarding it.
- The legacy ultra_low_ram and trim_context settings remain import-compatible: older JSON backups are translated to 512-pixel images / 10 turns or unlimited context as appropriate.
- Ollama settings select `num_ctx` (Auto, 8192, 16384, 32768, 65536) and keep-alive (5m, 30m, 2h, Always). Check Loaded Model RAM queries `/api/ps` for reported model size, VRAM usage, and context length.
- Keep Screen Awake During Responses can prevent display sleep while chat is visible. It does not override Android Doze or guarantee network access after the display turns off.
- Generation speed display, spoken speed stats, Read Text camera button, audio earcons, and Auto-Read can be configured independently.

## Privacy

Lantern contains no analytics, ads, account service, or Lantern-operated cloud telemetry. Prompts and attached images are sent to the server URL that the user selects. Automatic discovery probes the local Wi-Fi subnet. The current app targets API 35, so Android 17's target-37 local-network permission gate is not yet requested. Before increasing target SDK to 37, Lantern must declare and request `ACCESS_LOCAL_NETWORK` at runtime and handle denial/revocation before direct LAN connections or scans. No inference endpoint is bundled with the app. The Android speech-recognition provider and installed TTS engines are system components with their own privacy behavior; voice input may use the provider selected in Android.

Server API keys are stored using AES-GCM encryption with an Android Keystore key. Older plaintext preference values are migrated when read. Keys are scoped to their server URL: discovering a new host or reconnecting after an IP change does not reuse the previous server's credential. The human-readable JSON settings transfer excludes active and saved-server credentials; importing an older JSON backup ignores its embedded secrets, clears the active key if the active URL changes, and retains a saved-server credential only for a matching server URL already stored on the receiving device. Android cloud backup and device transfer exclude the settings preference file that contains server credentials, the SQLite conversation database, and the app-private image/audio attachment directory. Conversations and attachments therefore remain on this device unless the user makes an explicit Lantern export. The current JSON export can include text-only history but not binary attachments; the full encrypted archive/restore flow is still under development.

Lantern permits HTTP for private/local inference hosts because many local servers do not provide TLS. Those connections are not encrypted: prompts, images and any API key can be observed by devices able to monitor the LAN. Use only on a trusted private network. Lantern blocks requests to public cleartext HTTP hosts and disables automatic HTTP redirects so a server cannot redirect traffic to an unencrypted destination. Prefer HTTPS whenever available.

Android Doze can suspend background network access and ignores application wake locks in deep idle. Lantern cannot force a local or remote inference stream to survive deep Doze; it detects network restoration and reconnects when Android exposes a usable default network again. The generation foreground service uses a bounded CPU wake lock and, on API 26–33 only, a time-limited Wi-Fi high-performance lock. On API 34+, Lantern does not acquire the remapped foreground-only low-latency Wi-Fi lock. TTS has its own `mediaPlayback` service and relies on the platform audio playback power handling rather than taking an additional app wake lock.

## Prepare a local model server

The phone and server should be on the same trusted Wi-Fi network. The server must listen on a LAN interface, not only `127.0.0.1`; allow the configured port through the host firewall. Guest Wi-Fi isolation, VPN rules, or router client isolation can block discovery and requests. Lantern allows HTTP only for local/private network inference hosts; public HTTP endpoints are blocked. HTTP on a private LAN is still unencrypted, so use a trusted network and prefer HTTPS where available.

### Ollama

Set `OLLAMA_HOST` to listen beyond loopback, then start/restart Ollama. For example:

```powershell
# Windows PowerShell, for the current shell
$env:OLLAMA_HOST = "0.0.0.0:11434"
ollama serve
```

```sh
# Linux/macOS, for the current shell
OLLAMA_HOST=0.0.0.0:11434 ollama serve
```

Allow TCP port 11434 in the host firewall. Confirm the model is available with `ollama list`; vision requests need an image-capable model.

### llama.cpp

Start `llama-server` with its model and a LAN host bind, for example:

```sh
./llama-server -m /path/to/model.gguf --host 0.0.0.0 --port 8080
```

### KoboldCpp and other OpenAI-compatible servers

Configure the server to bind to `0.0.0.0` (or its LAN IP), expose its OpenAI-compatible API, and allow the chosen port in the firewall. Microsoft Foundry Local commonly uses port 5272, KoboldCpp uses port 5001, and LM Studio commonly uses 1234. Lantern also probes 8080, 8000, and 5000. If a service uses a different address or port, add it manually in Server Setup.

## Build from source

Requirements: Android SDK Platform 36, a compatible Android build tools installation, and JDK 17. Open the project in Android Studio or set `sdk.dir` in the untracked `local.properties` file. Example for Windows:

```properties
sdk.dir=C:\\Users\\your-name\\AppData\\Local\\Android\\Sdk
```

Build a debug APK:

```sh
./gradlew assembleDebug
```

On Windows, use `gradlew.bat assembleDebug`. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

The project caps the Gradle JVM heap at 2048 MB. Release signing files are intentionally excluded from Git. The build can read a `keystore.properties` file from the project root, or a properties file stored outside the checkout using the `lanternSigningProperties` Gradle property or `LANTERN_SIGNING_PROPERTIES` environment variable. This lets you keep the keystore and its passwords in a separate protected backup folder without copying them into the repository.

For a new signing identity, generate a keystore and create an untracked `keystore.properties` file beside it:

```sh
keytool -genkeypair -v -keystore release.keystore -alias localchatrelease -keyalg RSA -keysize 2048 -validity 10000
```

```properties
storeFile=release.keystore
storePassword=YOUR_STORE_PASSWORD
keyAlias=localchatrelease
keyPassword=YOUR_KEY_PASSWORD
```

A relative `storeFile` path is resolved relative to the directory containing `keystore.properties`. Absolute paths are also accepted. To use signing material kept outside the checkout, point Gradle at the existing properties file:

```powershell
.\\gradlew.bat -PlanternSigningProperties="C:\\path\\to\\Lantern_Signing_Backup\\keystore.properties" verifyReleaseSigningMaterial
.\\gradlew.bat -PlanternSigningProperties="C:\\path\\to\\Lantern_Signing_Backup\\keystore.properties" testDebugUnitTest assembleRelease
```

Alternatively, set `LANTERN_SIGNING_PROPERTIES` to that file path in the current PowerShell session and run the Gradle tasks normally. The external properties file can contain `storeFile=release.keystore` when the keystore sits beside it.

Keep the keystore and passwords backed up securely. Never commit or share them. For an existing app, use the same signing certificate as the currently published APK; creating a different key will prevent a normal in-place update. Check the keystore certificate with `keytool -list -v -keystore "C:\\path\\to\\release.keystore"` and check a built APK with Android SDK's `apksigner verify --print-certs`. Compare the SHA-256 certificate fingerprints before treating a new APK as an update.

```sh
./gradlew assembleRelease
```

## Release APK

The six-gate process, current blockers and signing procedure are tracked in [docs/RELEASE_READINESS.md](docs/RELEASE_READINESS.md).

The versioned release artifact and SHA-256 checksum are published on the [latest GitHub Release](https://github.com/mhussaincov92/Lantern/releases/latest) for this repository. To verify a downloaded APK:

```sh
sha256sum -c Lantern-v<version>-android.apk.sha256
```

## Reuse, modification and derivatives

Lantern is shared in the hope that it will be useful beyond its original purpose. Use it, study it, modify it, fork it, and build something new from it. If you make improvements or create a derivative project, you're welcome to carry the work in a direction that meets needs I haven't anticipated.

Please do so responsibly: respect other people's rights, preserve the copyright and licence notices required by the MIT License, and make your own changes clear. The aim is to give people a useful foundation, not to put the project behind glass.

## License

Lantern is distributed under the MIT License. See [LICENSE](LICENSE).
