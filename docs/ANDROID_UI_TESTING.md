# Lantern Android UI regression testing

## What runs where

Lantern keeps its application logic tests in Kotlin/JUnit under `app/src/test`.
Android UI and accessibility semantics tests live in `app/src/androidTest` and
use Jetpack Compose's instrumentation test APIs.

The GitHub Actions Android workflow runs independent jobs:

- `build-and-unit`: release-build/signing-fixture verification, `testDebugUnitTest`, `assembleDebug`, JVM report upload and debug APK upload.
- `compose-ui-emulator`: `connectedDebugAndroidTest` on an Android API 35 x86_64 virtual device, followed by instrumentation report upload.

The test branch relies on the pull-request trigger rather than running a duplicate push-triggered workflow for every PR update.

The CI virtual device currently uses the Pixel 6 hardware profile, with a
1080 × 2400 display resolution that is closer to the Moto G55's reported
1080 × 2400 resolution. This is a screen-resolution approximation only; it
does not reproduce Motorola firmware, density calibration or audio hardware. It is not intended to impersonate Motorola
firmware or audio hardware. UI components can additionally be tested at
explicit dp widths to exercise narrow layouts independently of the emulator's
native panel resolution.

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
- The listening status is exposed as a polite live region.
- Both stop actions retain click semantics and invoke their respective
  callbacks.
- The active voice status is placed below the horizontal composer row.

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
