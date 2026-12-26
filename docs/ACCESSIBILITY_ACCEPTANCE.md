# Lantern accessibility acceptance plan

**Scope:** Android client UI, chat, settings, Assistant entry surface, voice-input lifecycle and notifications.
**Priority:** screen-reader operation is a release requirement, not a cosmetic pass.
**Current implementation:** semantic and focus improvements are committed on `fix/assistant-security-hardening`. This plan is a test specification; no physical TalkBack or SandFly run is claimed by this branch yet.

## Screen readers and input modes

Test the same build with one screen reader active at a time:

- **TalkBack**, using swipe navigation, touch exploration, heading navigation, text editing and the accessibility reading controls available on the device.
- **SandFly**, using item/object navigation, heading navigation, its keyboard layouts and (where available) a braille display. SandFly documents keyboard layouts based on NVDA, JAWS and Orca, along with object navigation and braille support: https://github.com/aaron-gh/SandFly
- **Other Android screen readers** that consume the standard Android accessibility node tree. Lantern must not identify, special-case or depend on a particular screen-reader package.

Do not require Shizuku, root, an accessibility-service permission or a privileged service from the screen reader. Lantern is an ordinary application and should expose a correct platform accessibility tree.

## Acceptance checks

### 1. Main chat and message navigation

1. Open Lantern and move through the screen using only the screen reader.
2. Confirm the app-bar title is announced as a heading and identifies the current pane.
3. Confirm the server/model summary is one actionable item, announced as the connected server, selected model and Change Model action.
4. Confirm each user message is announced with the role prefix **You said** and each assistant body with **Lantern response**. The visible text must remain unchanged.
5. Confirm image and audio attachments have a useful spoken description and do not create unexplained focus stops.
6. Confirm Listen, Copy, Share, Regenerate and Length remain separate, individually named actions.
7. Expand/collapse a thinking block and confirm its state is announced; do not expose hidden reasoning when no thinking block exists.
8. Confirm message text can be reviewed with line/word/character navigation and selected/copied using the screen reader's normal text-selection behaviour where supported.
9. Confirm the composer is identified as Message input, accepts text, and does not lose focus when the attachment menu is opened and dismissed.
10. Confirm Send changes to Stop while generation is active and its action name updates.
11. Disconnect during a response. Confirm one persistent, polite announcement explains whether the user turn and partial assistant reply were saved, and that the request was not automatically resent. The Reconnect Now action must be reachable immediately after the banner.
12. Press Stop during a response. Confirm Lantern reports that generation stopped and whether the partial reply checkpoint succeeded; it must not claim a network failure.
13. Reconnect and confirm the current chat remains selected and the saved partial turn is still readable.

### 2. Connection and provider setup

1. Open Server Setup and navigate by headings and controls.
2. Confirm URL and API-key fields have stable labels and that the API key is masked.
3. Confirm the private-LAN HTTP warning is announced, including that the connection is unencrypted.
4. Confirm a public cleartext HTTP URL is rejected with an actionable explanation.
5. Test an incorrect key. A 401/403 must be reported as an authentication problem, not Wi-Fi loss.
6. Test a provider that returns 404, 429 or 503. It must be treated as reachable, while its API/model state is reported separately.
7. Start two manual connection attempts in succession. A slower result from the earlier host must not overwrite the later selection.
8. Confirm a newly discovered host is offered as a choice and is never selected automatically; the previous host's key must not be forwarded.

### 3. Saved servers, model pickers and settings

1. Navigate to Saved Servers. Confirm the server name/address and Connect, Rename and Delete actions are separate focus stops; the parent card must not duplicate them.
2. Connect, rename and delete using only screen-reader navigation.
3. Open model selection. Confirm each model exposes its name, availability/loaded state and capability hint where available.
4. Verify LM Studio v0-only and v1 model listings, plus installed-but-not-loaded states.
5. In Settings, confirm every switch is one actionable focus target with its title, description and On/Off state.
6. Confirm each radio option is one actionable target with a selected/not-selected state, not a row plus a second radio focus stop.
7. Confirm section headings are exposed as headings.
8. Confirm dialogs, error messages and permission explanations have meaningful titles and actions, and returning from a dialog restores a sensible focus position.

### 4. Voice input, recording and Assistant entry surface

1. Start voice input. Confirm the message field, Stop voice input action, and Stop/Send action remain separately reachable in TalkBack and SandFly while listening; the live status announcement must not displace or hide these controls. Then cancel the system recognizer and confirm Lantern says voice input was cancelled and offers the typed composer as the alternative.
2. Return an empty/no-match recognition result. Confirm it is not treated as a successful blank message.
3. Deny microphone permission. Confirm the pending callback is cleared and the user receives a route to app settings.
4. Try starting an audio recording while the recognizer is open, and vice versa. The second operation must be refused with a clear explanation.
5. Open Lantern from Android's digital-assistant gesture. Confirm the Assistant pane title, readiness statement, Open Lantern chat and Dismiss actions are discoverable.
6. Confirm opening chat is explicit and that Lantern does not read or transmit the foreground app's screen automatically.
7. Test repeated Assistant invocation and confirm it returns to the existing Activity rather than creating a confusing second chat session.
8. With **Play subtle audio cues** enabled, start voice input. Confirm one brief readiness cue is heard when the recognizer reports that it is ready, not once per internal recognition segment. Confirm the spoken “Listening” announcement remains clear alongside the cue.
9. Disable **Play subtle audio cues** and repeat. Voice input and the spoken readiness announcement must still work, but the tone must be silent. Re-enable the setting and confirm the preference persists after leaving and reopening Lantern.
10. Confirm the same setting consistently controls the short cues for generation start/completion, manual audio-recording start/completion and photo attachment. No cue should play when the setting is disabled.

### 5. TTS engine, voice selection and speech recovery

1. Open **Settings → Speech & Accessibility → TTS Engine** using only the screen reader. Confirm the TTS Engine page and its heading are announced.
2. Navigate the installed-engine list. Each engine must be one actionable selection target with a useful spoken name and selected state.
3. Select a different engine. Confirm Lantern remains on the TTS Engine page; it must not automatically navigate to voice selection.
4. Select the already-active engine again. Confirm the selected voice is preserved and no unnecessary engine restart or voice reset occurs.
5. Activate **Choose Voice**. Confirm it opens a separate voice-selection page. Use Back and confirm focus returns to the TTS Engine page in a sensible position.
6. Navigate the voice list. Each voice must be one actionable item, not a parent row plus a separate duplicate radio control. Its spoken description should identify the friendly name, provider-reported language/locale, and relevant capabilities.
7. Search by friendly voice name, locale/language tag, provider identifier and provider features. Confirm matching results update accessibly, the search field has a stable label, and clearing the search restores the list.
8. Confirm the selected voice details identify the provider and Android package, human-readable name, locale display name and tag, quality, latency, network requirement, provider features and stable provider ID. The raw ID must be clearly identified as a machine identifier rather than a spoken voice name or file name.
9. With Pocket TTS active, confirm custom voices show their stored friendly display name when the provider supplies it. Older provider versions may use a fallback label. Confirm the en-US locale explanation says this is model/provider locale metadata and does not infer the accent of an imported or cloned speaker.
10. Activate **Test Voice**. Confirm the preview uses the voice selected in Lantern and that Stop/interrupt behaviour is reachable.
11. Trigger a surfaced TTS engine error. Confirm Lantern does not silently switch to Android's system-default voice. The error must remain announced and reachable, and **Restart Selected Speech Engine** must be discoverable.
12. Restart the selected engine. Confirm the same selected engine and valid voice selection are restored where the provider still exposes that voice, and that subsequent speech can proceed.

### 6. SandFly keyboard and braille

1. Enable SandFly's physical-keyboard layout that matches NVDA, JAWS or Orca. Confirm Tab/Shift+Tab or SandFly's browse/object navigation can reach each action in a logical order.
2. Activate buttons and selectable controls with the keyboard's normal activation key. No action may require a gesture-only interaction.
3. Move by headings and controls. SettingsHeading and the top-app-bar title should be discoverable as headings.
4. With a braille display connected, verify message text, server/model labels, button names, selected states and connection/error announcements appear as useful text rather than icon-only output.
5. Ensure long messages can be reviewed without forcing the focus cursor back to the newest streamed token after every update.

### 7. Service and lifecycle announcements

1. Start generation, background Lantern and return. Verify the generation notification is present while the data-sync service is active and disappears when generation ends.
2. Start TTS after generation completes. Verify the speech notification uses the independent mediaPlayback service and disappears when speech ends or is stopped.
3. Interrupt network connectivity while generation is active. Verify the user-facing state changes once, the coroutine reaches its final SQLite checkpoint, and reconnect begins only when a usable default network returns.
4. Toggle Wi-Fi/mobile data or restore connectivity, then resume Lantern. Confirm the configured endpoint is retried without an automatic host switch.
5. Trigger notification permission denial. Chat must remain operable; the UI must not imply that notification permission guarantees background network access.
6. Verify Android Doze limitations are described accurately. A wake lock must not be presented as a way to bypass deep Doze.

## Implementation rules

- Prefer Compose semantics (`heading`, `paneTitle`, `Role`, `stateDescription`, `liveRegion`, `selectable`, `toggleable`) and native Android accessibility properties over screen-reader-specific workarounds.
- Use one actionable semantics node per control. A visual Switch/RadioButton inside an actionable row must not create a second focus stop.
- Keep visible text in the accessibility tree. Content descriptions should add context only where needed, not replace long readable content with icon names or duplicate the same text.
- Announce state transitions, not every streamed token. Do not send the same message through both a live region and `announceForAccessibility`.
- Never silently move accessibility focus when a response streams or a connection changes.
- Do not infer the active screen reader by inspecting enabled accessibility services. The same semantic UI must work for all services.
- Keep errors persistent and reachable; a transient announcement alone is not enough for a blind user to recover after switching apps.

## Automation and release gate

The current JVM suite covers pure policies, metadata parsers, speech-recognition result handling, storage invariants and service-type selection. It does not emulate TalkBack or SandFly. CI success is required before device testing, but it is not an accessibility test result.

A release candidate must pass the manual checks above on at least one current Android phone with TalkBack and one with SandFly, then repeat keyboard/braille checks where that hardware is available. Record Android version, device, screen-reader version, keyboard/braille setup and any failed step. Do not mark a screen-reader pass from screenshots or from a successful APK build alone.
