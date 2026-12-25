# Lantern release readiness

**Status:** release candidate work in progress; not approved for publication.  
**Current official release:** [v1.4.0](https://github.com/mhussaincov92/Lantern/releases/tag/v1.4.0), published 2026-12-18.  
**Working candidate branch:** `fix/voice-input-and-discovery`.  
**Encrypted backup integration:** deliberately out of scope and must not be described as a completed feature.

This document is the six-gate release checklist. A green CI run is necessary, but it is not a substitute for a signed build, phone testing, or screen-reader acceptance.

## Gate 1 — Automated CI

**Latest fully confirmed feature checkpoint:** run [#440](https://github.com/mhussaincov92/Lantern/actions/runs/51803222946), commit `1e21041dacf739e79e0d603660f8527affce313f`. Later CI checks are exercising the external signing configuration and signed release-variant assembly; see [run #454](https://github.com/mhussaincov92/Lantern/actions/runs/51805746149).

- [x] JVM unit-test task passed.
- [x] Debug APK assembly passed.
- [x] Debug APK artifact uploaded.
- [ ] Confirm the current-head workflows pass, including the disposable external-keystore check and signed release-variant build in CI.
- [ ] Review the final test report and resolve any new failures; do not waive a failing test simply to publish.

Run #440 verifies the code at its own commit only. It does not verify subsequent signing-configuration commits or physical-device behaviour.

## Gate 2 — Release-line and baseline integration

The official release branch is `main`, currently at v1.4.0. The feature work is intentionally stacked:

- `fix/assistant-security-hardening` is 608 commits ahead of `main` and is the base for the current feature PR. It contains a much larger accumulated change set than the latest voice/TTS work. Draft [PR #3](https://github.com/mhussaincov92/Lantern/pull/3) now exposes this baseline for review against `main` (99 changed files, approximately 14,600 additions).
- Draft PR [#2](https://github.com/mhussaincov92/Lantern/pull/2) adds the latest voice-input, TTS, voice-catalogue and network-discovery work on top of that security baseline.
- Draft PR [#1](https://github.com/mhussaincov92/Lantern/pull/1) points at the older `fix/server-discovery-protocol` checkpoint. That branch is 320 commits behind the security-hardening branch; it is not the complete current release baseline.

The current branch must not be merged directly to `main` without reviewing the accumulated security-hardening baseline. The baseline's own CI run [#403](https://github.com/mhussaincov92/Lantern/actions/runs/51791607429) passed, but that is automated verification, not full release acceptance.

- [ ] Review the security-hardening diff from v1.4.0 to the current baseline.
- [ ] Decide whether the current release is the whole hardening baseline plus PR #2, or a smaller separately selected change set.
- [ ] Keep PRs in draft until the release-line decision and device acceptance are complete.
- [ ] Check for unintended changes to backup/restore, server credentials, conversation storage, app identity and permissions.

## Gate 3 — Signed release build and signing identity

The Android Gradle configuration currently declares:

- Application ID: `com.localchat.app`
- Version name: `1.4.0`
- Version code: `6`

Those values have not been bumped for a successor release. The next release must use a higher version code; `7` is the next expected value if no other release has been published in the meantime. A version name such as `1.5.0` is a proposal, not yet applied.

The build now supports a signing properties file outside the checkout. CI uses a disposable JKS fixture to exercise the external-properties path; that fixture must never be confused with or substituted for the real Lantern release key:

```powershell
.\gradlew.bat -PlanternSigningProperties="C:\path\to\Lantern_Signing_Backup\keystore.properties" verifyReleaseSigningMaterial
```

A `storeFile=release.keystore` entry is resolved relative to the external properties file when it is not an absolute path. The equivalent `LANTERN_SIGNING_PROPERTIES` environment variable is also supported. The signing files remain excluded from Git.

Signing acceptance:

- [ ] Confirm the keystore alias from the existing `keystore.properties`; do not assume the default alias.
- [ ] Read the keystore certificate SHA-256 fingerprint with `keytool -list -v`.
- [ ] Read the signing certificate SHA-256 fingerprint from the current official v1.4.0 APK with Android SDK `apksigner verify --print-certs`.
- [ ] Confirm the fingerprints match before building an update APK.
- [ ] Bump `versionCode` above 6 and set the approved `versionName`.
- [ ] Run `testDebugUnitTest assembleRelease` using the external signing properties path.
- [ ] Verify the release APK signature, package ID, version name/code, and SHA-256 file checksum.
- [ ] Keep the keystore, passwords and external properties file out of the repository, PRs, logs and release assets.

The published v1.4.0 asset digest is an APK-file checksum, not its signing-certificate fingerprint. Do not compare those two different values.

## Gate 4 — Physical-device acceptance

**Required device:** Moto G55 5G (the existing test device). No installation is claimed by this document.

- [ ] Install only after the candidate APK has passed Gates 1–3, and preserve the current working installation/data unless an explicit test plan says otherwise.
- [ ] Verify first launch, existing settings, server profiles, selected model and chat history.
- [ ] Exercise voice input: permission grant/denial, recognizer readiness, continuous speech, multiple segments, partial results, long pauses, no-match, cancellation and explicit Stop.
- [ ] Confirm microphone ownership is released on every stop/error path.
- [ ] Confirm screen-reader speech is not unintentionally fed back into the transcript; test the app-provided audio/AEC path where supported.
- [ ] Exercise local discovery on the actual Wi-Fi network: correct subnet, progress, cancellation, protocol selection, unreachable hosts and no silent server switching.
- [ ] Exercise TTS engine switching, voice selection, voice metadata, preview, stop, engine error and explicit restart.
- [ ] Check chat streaming, cancellation, reconnect, app background/resume and generation notifications.
- [ ] Confirm photos, gallery selection and existing conversation data remain intact.

## Gate 5 — Accessibility acceptance

The full test specification is [ACCESSIBILITY_ACCEPTANCE.md](ACCESSIBILITY_ACCEPTANCE.md). It explicitly says screen-reader operation is a release requirement.

- [ ] Complete TalkBack acceptance using swipe navigation, touch exploration, headings, text editing and message review.
- [ ] Complete SandFly acceptance using object navigation and its keyboard layout.
- [ ] Verify the optional audio cue plays once when voice recognition becomes ready, remains subordinate to the spoken announcement, and is silent when disabled.
- [ ] Verify all switches, radio/select controls, dialogs, error messages, TTS metadata, voice picker search and recovery actions are announced correctly.
- [ ] Test physical keyboard and braille output where the hardware is available.
- [ ] Record Android version, handset, screen-reader version, results and failures. Do not mark a pass from CI or screenshots alone.

## Gate 6 — Publication

- [ ] All previous gates pass on the exact release commit.
- [ ] Review and approve the final change list and user-facing release notes.
- [ ] Create a version tag only after the version and signing identity are verified.
- [ ] Publish the signed APK and its SHA-256 checksum.
- [ ] State accurately what changed and what remains unsupported or unfinished.
- [ ] Verify the uploaded APK can be downloaded and its checksum verified.
- [ ] Do not advertise the unfinished full encrypted backup/restore pipeline as available.

## Current release decision

**Not ready to publish.** The feature branch has a successful automated checkpoint at run #440. The newer CI run #454 is testing the current release-signing configuration and release-variant assembly. The large baseline is now exposed in draft PR #3, but still needs review. The real signing certificate has not yet been compared with v1.4.0, and phone/screen-reader acceptance has not been completed.
