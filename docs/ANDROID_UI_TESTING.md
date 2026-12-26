# Lantern Android UI regression testing

## What runs where

Lantern keeps its application logic tests in Kotlin/JUnit under `app/src/test`.
Android UI and accessibility semantics tests live in `app/src/androidTest` and
use Jetpack Compose's instrumentation test APIs.

The GitHub Actions Android workflow runs independent jobs:

- `build-and-unit`: release-build/signing-fixture verification, `testDebugUnitTest`, `assembleDebug`, JVM report upload and (when the persistent signing secrets exist) Lantern Dev APK upload.
- `compose-ui-emulator`: `connectedDebugAndroidTest` on an Android API 35 x86_64 virtual device, followed by instrumentation report upload.

The test branch relies on the pull-request trigger rather than running a duplicate push-triggered workflow for every PR update.

## Install identities

The release build remains **Lantern**, with application ID `com.localchat.app`.
The debug build is **Lantern Dev**, with application ID
`com.localchat.app.dev`. Both can be installed side by side; installing or
updating Lantern Dev does not replace the user's existing Lantern data.

Debug builds use the persistent CI keystore when configured. GitHub-hosted
runners otherwise generate a new default debug key for each clean runner, which
makes later APKs fail Android's update-signature check. Therefore CI deliberately
does not upload a debug APK until all four repository Actions secrets are
configured:

- `LANTERN_DEV_KEYSTORE_BASE64`
- `LANTERN_DEV_STORE_PASSWORD`
- `LANTERN_DEV_KEY_ALIAS`
- `LANTERN_DEV_KEY_PASSWORD`

Run `scripts/setup-lantern-dev-signing.ps1` once from Windows PowerShell. It
creates the development keystore under `%USERPROFILE%\.lantern-dev-signing`
and either sets the four secrets with an authenticated GitHub CLI installation
or writes their values to `github-actions-secrets.txt` for manual entry at
[Lantern repository Actions secrets](https://github.com/mhussaincov92/Lantern/settings/secrets/actions).
Keep both local files private. Never commit the keystore or secrets file. The
same keystore must be preserved for every future Lantern Dev update; replacing
it would recreate the signature mismatch.

The CI job verifies the generated APK's package name, app label, signing
certificate SHA-256, and APK SHA-256 before uploading the artifact named
`lantern-dev-debug-apk`. Forked pull requests without repository secrets can
still run tests, but do not receive an installable APK artifact.

## Voice composer regression

`ChatComposerControls` is the production composer component used by
`ChatScreenContent`. It owns the visible message field, microphone/stop action,
send/stop-and-send action and active-listening status text. The screen supplies
the real attachment controls and callbacks; speech recognition and message
submission remain outside the component.

`ChatComposerControlsTest` verifies:

- Idle state exposes the message field, Start voice input and Send message.
- Idle-state text entry is forwarded through the production component's input callback.
- The message field's Send IME action invokes the owning screen's submit callback.
- The submit action's accessible description reflects generation stop, audio-recording stop and photo-preparation states.
- Active voice state keeps the message field and both stop actions displayed
  at a constrained 320 dp width with three leading controls.
- Existing dictated text remains present in the message field during active voice input.
- Live interim transcript revisions update the message field without losing
  the original text shared into Lantern.
- The listening status is exposed as a polite live region.
- Both stop actions retain click semantics and invoke their respective
  callbacks.
- The active voice status is placed below the horizontal composer row.

`LanternDevInstallIdentityTest` verifies that the emulator's debug target uses
the separate `com.localchat.app.dev` package, announces itself to Android as
`Lantern Dev`, and retains a launcher entry.

The tests do not start a real microphone or invoke an installed speech
recognizer. That keeps layout and semantics checks deterministic. Speech
recognition lifecycle behaviour remains covered by JVM tests and physical
device acceptance.

## Running locally

With an Android emulator or an authorised USB Android device connected:

```bash
./gradlew testDebugUnitTest
./gradlew connectedDebugAndroidTest
```

On Windows, use `gradlew.bat` instead of `./gradlew`.

The instrumentation reports are written under
`app/build/reports/androidTests/connected` and
`app/build/outputs/androidTest-results/connected`.

## What emulator tests cannot certify

An emulator can exercise the rendered production Compose UI and verify
semantics, bounds, visibility, click actions and deterministic state changes.
It cannot certify Motorola-specific behaviour, actual microphone hardware,
speech-recognition provider behaviour, or the exact focus and announcements
experienced with TalkBack and SandFly.

Physical-device acceptance with a screen reader remains required for those
checks. The Windows ADB runner may still be useful for collecting device
diagnostics and inspecting a particular handset, but it is not the primary
regression-testing framework.
