# Lantern maintainer handover

> Internal working notes for future maintainers and coding iterations. This file is deliberately more candid and implementation-oriented than the user-facing README. Read this before changing persistence, startup, networking, assistant integration, or platform configuration.
>
> Last updated: 2026-12-25  
> Release baseline branch: `fix/assistant-security-hardening`  
> Stacked feature branch: `fix/voice-input-and-discovery`  
> Repository: `mhussaincov92/Lantern`

## 1. What Lantern is

Lantern is an accessibility-first Android chat client for user-selected local-network language-model servers. It is written in Kotlin, uses Jetpack Compose, and is designed to work well with TalkBack and voice interaction. It can also be selected as Android's Digital Assistant through its existing Android assistant integration.

The project is intended to let a user connect to their own inference server; it does not bundle a model or require a Lantern account. Supported server families include Ollama and OpenAI-compatible endpoints (including llama.cpp/llama-server, LM Studio, KoboldCpp, and Microsoft Foundry Local).

The maintainer is blind and uses screen readers. Treat accessibility as a core functional requirement, not polish. Prefer explicit labels, meaningful announcements, predictable focus/navigation, and keyboard/screen-reader-operable controls. Never rely on colour, visual position, or an unlabeled icon to communicate essential state.

## 2. Working relationship and change discipline

The maintainer prefers a friendly, direct explanation, with technical detail when useful. Explain what changed and why in plain language; do not make them inspect long build logs or raw diffs unaided.

Working preferences:
- Proceed with the next agreed routine inspection or small change without repeatedly asking for permission.
- Investigate four related areas per pass where practical, but keep edits small and independently verifiable.
- Do not bundle a broad rewrite into one commit. Make focused commits with clear messages.
- Fetch the exact current branch source before editing. Never rely on stale snippets or assumed line numbers.
- After editing, inspect the resulting diff and fetch the committed file again to verify the actual contents.
- Do not use fragile broad string replacements for structural Kotlin changes.
- Stop and report the last verified state if a tool, repository operation, or build check fails. Do not pretend an unverified change succeeded.
- Do not ask the maintainer to install an APK for a compile checkpoint. A successful `assembleDebug` only verifies compilation and packaging; it is not a runtime/device test.
- Do not merge draft PRs #1, #2 or #3 without an explicit release decision and completion of the release-readiness gates. A green CI run is not physical-device or accessibility acceptance.
- Keep release signing material outside the checkout. Never commit `keystore.properties`, keystore files or signing passwords. Use the external `lanternSigningProperties` Gradle property or `LANTERN_SIGNING_PROPERTIES` environment variable.

### Repository workflow

- Local clone: `C:\users\majid\git\lantern`
- GitHub repository: `mhussaincov92/Lantern`
- Release baseline branch: `fix/assistant-security-hardening`
- Draft PR #3 reviews that accumulated baseline against `main`: https://github.com/mhussaincov92/Lantern/pull/3
- Stacked feature branch: `fix/voice-input-and-discovery`
- Draft PR #2 adds continuous voice input, TTS catalogue/navigation and network discovery on top of the baseline: https://github.com/mhussaincov92/Lantern/pull/2
- Draft PR #1 is an older server-discovery checkpoint and is superseded by the later cumulative baseline: https://github.com/mhussaincov92/Lantern/pull/1
- Do not merge any of these draft PRs independently until the baseline, feature scope, device tests and accessibility acceptance have been reviewed.
- The user pulls the selected release-candidate branch locally before any physical-device test or signed release build.

Use these separate Windows PowerShell commands at compile checkpoints. The maintainer reported that the compound redirection/exit-code command was troublesome in their PowerShell session:

```powershell
git pull
```

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

```powershell
.\gradlew.bat --stop
```

The maintainer can report only `BUILD SUCCESSFUL` on success. On failure, ask for the final 25–35 output lines. The separate daemon-stop command should still be run after a failed build.

## 3. Architecture decisions — agreed contract

### Conversation persistence

**SQLite is the single source of truth for all conversation data.**

- SQLite stores conversations, messages, prompt snapshots/preset references, timestamps, attachment metadata, and small durable app state such as the active conversation ID.
- Actual image/audio attachment payloads live in app-private files, not as large Base64 blobs in ordinary SQLite rows.
- SharedPreferences remains for application configuration: server addresses and keys, TTS/accessibility settings, and other app preferences.
- Full backup/restore is intended to package the SQLite database, attachment payload directory, settings, and a manifest in one archive (planned; not yet complete).

Data safety rules:
1. A user message must be committed to SQLite before its network request is considered safely underway.
2. Partial assistant output must be checkpointed so cancellation, connection loss, or process death does not erase the user's prompt or all generated text.
3. A failed migration/import/restore must not destroy existing data.
4. Legacy data must not be deleted until the new representation has been verified.
5. Missing or corrupt attachments must be reported as an error; never silently omit them.
6. Do not clear old SharedPreferences conversation keys until live SQLite use and migration have been verified.

The maintainer is not particularly concerned about recovering every old chat from previous broken APK upgrades. Prioritise making all new conversations reliably durable. That does **not** relax the safety rules for new data.

### Other architecture boundaries

- Keep server-specific settings decoupled. Do not turn the main settings screen into a mixed collection of Ollama, LM Studio, and generic OpenAI-compatible options. Server-type-specific screens/settings are the agreed direction.
- Keep the Android Lantern app distinct from the separate Python Lantern knowledge-base proxy (`lantern_kb.py`) running on the Acer. They are different components and must not be conflated.
- A future secure updater is desirable, but defer it until storage and backup/restore are stable.
- Future richer digital-assistant actions should be a distinct subsystem with clear permissions, confirmation for consequential actions, and truthful success/failure reporting. Do not bolt a large agent/tool system into MainActivity.

## 4. Current persistence implementation

Main storage files:

- `app/src/main/java/com/localchat/app/LanternDatabase.kt`
- `app/src/main/java/com/localchat/app/LegacyConversationMigration.kt`
- `app/src/main/java/com/localchat/app/ConversationRepository.kt`
- `app/src/main/java/com/localchat/app/AttachmentStore.kt`

### SQLite schema

Current database name: `lantern.db`; schema version: 2.

Tables:
- `conversations`: UUID ID, title, created/updated timestamps, system-prompt snapshot, optional prompt-preset ID, unique legacy key.
- `messages`: UUID ID, conversation ID, position, user text, assistant text, token count, speed, timestamp; unique conversation/position; foreign key cascade.
- `attachments`: message ID, image/audio type, position, either app-private relative path or legacy embedded payload, MIME type, byte size, SHA-256; foreign key cascade.
- `app_state`: key/value state, including `active_conversation_id`.

Version 1 → 2 migration adds attachment ordering and constraints. Unsupported upgrade paths throw rather than silently proceeding. Add future schema changes with explicit, tested migrations; never casually reset or destructively recreate this database.

### Legacy import

`LegacyConversationMigration` imports legacy `history`, `history_times`, `current_chat`, and `system_prompt` values from a single SharedPreferences snapshot.

- Import is idempotent and transaction-based.
- It validates JSON before writing.
- It writes a completion marker in the same transaction.
- It does not delete or rewrite the old preference values.
- It preserves the active chat identity when `current_chat` matches a history entry; otherwise it imports the current chat separately and marks it active.
- Legacy images are copied to app-private files and checksum-verified before import completion.
- Historical prompt presets were not fully captured in the old history format. Old audio payloads cannot be recovered where the legacy app only stored a marker.

### Attachment storage

`AttachmentStore` writes to app-private `filesDir/attachments`. It writes a temporary file, syncs it, renames it into place, records decoded byte size and SHA-256, validates managed paths against traversal, and verifies checksums when reading.

A process death between file creation and SQLite commit can leave an orphan file. This is a storage leak, not a reason to delete database records. An orphan-file sweep is a future maintenance task and must only delete files proven unreferenced by SQLite.

### Repository

`ConversationRepository` provides whole-conversation save/load/list/delete and targeted checkpoint methods:
- `checkpointNewTurn(...)` inserts the user message and attachment metadata/payloads before generation.
- `checkpointAssistantResponse(...)` updates the assistant text, token count, speed and conversation timestamp without replacing the message or attachments.
- `getAppState(...)` / `setAppState(...)` persist small state values.

The targeted checkpoint methods are integrated into the live `MainActivity.send()` path (commits `a5168bc`, `6a4b637`, `00b493b`, and follow-up safety fixes):
- The send path snapshots the existing turns and stable new-turn ID before launching background work.
- If an active SQLite ID is missing but legacy in-memory turns exist, those earlier turns are first seeded into a new SQLite conversation rather than discarded.
- The user message and attachments are checkpointed before the HTTP request starts.
- The checkpoint transaction writes `active_conversation_id` in the same SQLite transaction as the user message, preventing a committed turn from being left without its active-chat pointer.
- The send path waits for any pending asynchronous New Chat pointer reset before committing the next message, preventing a late reset from erasing the new active pointer.
- Streaming assistant text is checkpointed after each additional 1,024 characters, and a final checkpoint is attempted after success, cancellation, or request failure.
- SQLite/file work runs from the IO coroutine; Compose state updates remain on Main.
- Legacy preference history writes are deliberately retained until the new live path has been compiled and verified.

The live send/checkpoint implementation passed a local `assembleDebug` checkpoint on 2026-12-20 (`BUILD SUCCESSFUL in 14s`; 37 actionable tasks, 4 executed, 33 up-to-date). This verifies compilation and debug APK packaging only; no installation, device, or runtime test was performed. Subsequent history-deletion safety changes described below have not yet had a fresh compile checkpoint.

## 5. Current live-chat integration status

`MainActivity.kt` is still large and mixes UI, state, networking, history and application logic. Refactor incrementally; avoid a risky rewrite while storage is being brought online.

Known status:
- Startup attempts the legacy import before showing the UI.
- Startup then reads `active_conversation_id` from SQLite and restores that conversation.
- The active-chat restore includes a guard against a late startup read overwriting a conversation the user has since opened or cleared.
- New Chat clears the active SQLite conversation pointer asynchronously; the send path waits for a pending reset before writing its next active pointer.
- Opening a history entry loads it from SQLite, updates the in-memory active ID, and writes the active pointer.
- The history screen lists conversations from SQLite.
- Deleting a conversation now runs the row deletion and conditional active-pointer clear in one SQLite transaction. Attachment files are removed only after the database transaction commits.
- The history UI clears the in-memory/current-chat compatibility state when deleting the active conversation, guards against clearing a different chat selected while deletion was in flight, and disables deletion of the active conversation while generation is busy.
- History opening now captures the selection generation before its asynchronous database read and abandons stale results if New Chat, another selection, or a user send supersedes it.
- Active-pointer writes from history opening are serialized with pending pointer work. New Chat waits for a preceding pointer write before clearing the pointer, so an older history-open write cannot win after New Chat.
- A user-initiated send increments the selection generation, preventing a late startup restore from replacing the newly submitted conversation state.
- If startup finds that the stored active-conversation ID has no corresponding row, it conditionally clears only that exact stale pointer. The conditional SQL delete cannot erase a newer active ID; cleanup failures are logged.
- History-open pointer persistence failures are logged and announced rather than silently reported as a fully persisted selection.
- Legacy SharedPreferences history/current-chat paths are still present as compatibility/recovery paths.
- The live send path commits the user turn and attachments before the HTTP request, checkpoints assistant output during streaming at 1,024-character intervals, and attempts a final checkpoint for success/cancellation/failure.
- The send/checkpoint implementation passed a compile/package check on 2026-12-20. The subsequent history-deletion changes are source-reviewed but await the next compile checkpoint.

Still incomplete:
- The history deletion UI correction in commit `7cf0a89` passed the maintainer's local `assembleDebug` checkpoint (reported successful in 13 seconds).
- **Further source changes made after that successful build have not yet been compiled.** They include history-open selection guards, active-pointer write ordering, send/startup restore generation protection, conditional stale-pointer cleanup, and settings-backup validation. Require a fresh local `assembleDebug` checkpoint before treating this batch as compile-verified. The settings-backup validator also enforces the known preference value types; current code has no string-set preference consumers, so do not add a new set-valued setting without extending the backup schema.
- The repository now has JVM tests under `app/src/test/java/com/localchat/app` and includes JUnit 4.13.2 plus Robolectric 4.14.1. Existing coverage includes conversation repository persistence/restore, attachment stream/file handling, bounded text import, database migration/foreign keys, legacy migration, and server URL validation. There are no `androidTest` files. Add focused tests for every new backup/restore behavior; existing tests do not verify full archive backup or restore.
- Legacy SharedPreferences history writes and compatibility paths remain. Do not remove them until SQLite live operation and migration have been exercised and verified.
- Prompt presets remain in SharedPreferences; full database-plus-attachments-plus-settings ZIP backup/restore is not implemented.
- Continue checking startup, New Chat, history open/delete, and send interactions for races before treating the SQLite transition as complete.

### Suggested next implementation pass

Work through these connected areas in small commits:
1. Run a fresh local compile checkpoint after the latest history-selection, startup-restore, pointer-ordering, and settings-restore changes.
2. Add a deliberate Android test setup, then cover checkpoint idempotency, active-pointer updates, attachment rollback, history deletion, and migration retry behavior.
3. Exercise New Chat, startup restore, history open/delete, and send as one state-transition flow; address remaining races before removing legacy preference writes.
4. Introduce stable UUID identities for prompt presets, safely migrate positional selections, then move preset content into SQLite while retaining recoverable legacy preferences.
5. Design and implement staged full ZIP backup/restore (database, attachment payloads, settings, manifest) with validation, integrity checks, and failure-safe rollback.

Inspect the current exact `send()` implementation before editing. Pay particular attention to coroutine cancellation and dispatcher boundaries. Do not assume the latest chunk has reached the database merely because it is visible in Compose state.

History listing/open/delete are now SQLite-backed. Continue verifying their interaction with active-chat state, then add focused persistence tests. Remove legacy preference writes only after the SQLite path has been exercised and verified.

## 6. Prompt presets and backup/restore

Prompt presets currently live in SharedPreferences (`system_prompts`, `system_prompt`, and `selected_prompt`). Current source already stores stable UUID IDs with each preset, and `selected_prompt` is stored by ID; `loadSelectedPromptId` also migrates legacy positional selections to the corresponding preset ID. Preset records include title, text, and imported/read-only state. Preserve this working representation in the first full-backup implementation rather than coupling backup work to a prompt-storage migration. A future move of prompt preset content into SQLite remains a separate architectural decision. Conversation rows already have `system_prompt` and `prompt_preset_id` fields to preserve the prompt snapshot/reference.

Do not remove current prompt preference support until the SQLite prompt migration and UI paths are implemented and verified.

Backup/restore currently consists of a legacy JSON settings export/import and does **not** provide the full encrypted archive containing the SQLite database, attachment files, settings, prompt presets, and manifest. The JSON settings restore validates recognized Lantern data, supported value types, and history object shapes before modifying preferences, and uses `commit()` so write failure is reported. It remains a separate compatibility format, limited to 10 MiB, with optional text-only conversation history. Its restore is not cross-resource atomic: history can be imported into SQLite before the preferences commit, so a later preference failure can leave a partial restore. The full archive design is documented in `docs/BACKUP_RESTORE_DESIGN.md`; it requires authenticated encryption, strict archive validation, staging, and crash-recoverable replacement before live data is touched.

## 7. Android SDK and deprecation modernisation

Current verified `app/build.gradle.kts` configuration on this branch:

- `minSdk = 26` (Android 8.0)
- `targetSdk = 35` (Android 15)
- `compileSdk = 36` (Android 16)
- Java/Kotlin target: 17- Android Gradle Plugin version and root build configuration should be inspected before changing toolchain versions.

Important: target SDK is **not** the maximum Android version the app can run on. Android 16 and Android 17 devices can run an app targeting API 35, subject to normal platform compatibility. `compileSdk` controls available compile-time APIs; `targetSdk` opts into platform behavior changes and distribution requirements; `minSdk` is the install floor.

Agreed direction:
- Finish the SQLite live-chat persistence foundation first. Keep `targetSdk = 35` / `compileSdk = 36` unchanged during this work; do not switch to API 36 or API 37 yet.
- After storage, history, prompts, and backup/restore are stable, do a dedicated platform-modernisation pass. API 36 is the likely next production target after behavior/toolchain review; do not target API 37 until its SDK/tooling is stable.
- Evaluate moving `targetSdk` from 35 to 36 after checking the Android 16 behavior changes and compatible Android Gradle Plugin/toolchain.
- Keep `minSdk = 26) for now. Do not lower it speculatively; first inspect source API use and all dependency minimum SDK requirements.
- Do not target Android 17/API 37 as a production target until its SDK/tooling is stable.
- Upgrade AGP and related build tooling deliberately, not as an incidental change during storage work.

Warnings seen in the successful 2026-12-20 build:
- Deprecated generic Parcelable Intent getters at `MainActivity.kt:127`.
- Deprecated `announceForAccessibility` at `MainActivity.kt:371`.
- Nullable Java/Kotlin String mismatch warnings at `MainActivity.kt:558`.
- Deprecated non-auto-mirrored `ArrowBack`, `Send`, and `VolumeUp` icons.
- Deprecated `WifiManager.connectionInfo` / `WifiInfo.ipAddress` access around lines 1263 and 1269.
- There may also be Android Gradle Plugin / compileSdk compatibility warnings in full logs.

Treat line numbers as historical hints only; they move. Fetch current source and inspect each call site. For accessibility announcements, choose a modern replacement that retains reliable TalkBack behavior; do not silence the warning by removing the announcement. For Wi-Fi APIs, account for Android version differences and permissions. Use the typed Parcelable APIs with correct API-level compatibility. Prefer auto-mirrored icons where semantically correct. Resolve nullable warnings by understanding the actual Java contract, not by blindly adding `!!`.

A successful build on 2026-12-20 after pulling `528e35d`:
- `BUILD SUCCESSFUL in 16s`
- 37 actionable tasks; 4 executed, 33 up-to-date.
- Compilation and debug APK packaging passed.
- Warnings remained as listed above.
- This was a compilation/package check only; no APK installation or device/runtime test was performed.

## 8. Digital assistant and audio notes

Lantern already has Android assistant integration: the README documents its `ACTION_ASSIST` and VoiceInteractionService components and selecting Lantern as the system Digital Assistant. Do not mistakenly report that the basic "act as digital assistant" integration is wholly unimplemented.

A more capable action-taking assistant (understanding requests, invoking tools/device actions, multi-step work, permissions and truthful result reporting) is a separate future feature and has not been implemented as a general agent subsystem.

Current WAV recording format has been checked: 16 kHz, mono, 16-bit PCM (256 kbit/s; roughly 1.92 MB/minute before the small WAV header). Keep this unless a measured compatibility/bandwidth requirement justifies a change; dropping to 8 kHz risks speech detail.

## 9. Device compatibility context

Current minimum SDK is API 26 / Android 8. The maintainer has a Samsung Galaxy S4 Mini GT-I9195 historically running LineageOS 18.1 / Android 11 (API 30). Its OS version is above Lantern's current minimum, but old hardware performance and device-specific compatibility still need real testing. Do not assume an app will be usable just because the Android version meets minSdk.

The maintainer's main test phone is a Motorola Moto G55 5G. It has been used with Android 17 GSI via DSU Sideloader; the user prefers to avoid further risky bootloader changes. Do not request bootloader changes or installation for routine source/compile checks.

## 10. Other projects — keep the boundary clear

The maintainer also has a separate local knowledge-base proxy project on an Acer Snapdragon X Plus laptop:
- Repository: `github.com/mhussaincov92/Lantern` is the Android app; do not confuse it with the separate local Python KB proxy code/worktree.
- The Python proxy is a separate service, with Ollama direct on port 11434 and the proxy on port 8080.
- Its SQLite knowledge store is independent of the Android app's `lantern.db`.

Do not mix the Android app's SQLite conversation architecture with the Python knowledge-base database.

## 11. Practical priorities

Suggested order:
1. Complete live SQLite message/stream checkpoint integration.
2. Make history list/open/delete and New Chat consistently SQLite-backed.
3. Move prompt presets into SQLite with a safe migration.
4. Implement full ZIP backup/restore (database + attachments + settings + manifest), including safe staged restore.
5. Add orphan attachment cleanup with conservative reference checks.
6. Once storage is stable, modernise target SDK/toolchain and clean deprecations.
7. Revisit the broader action-taking digital assistant and secure updater as separate projects.

When a task is resumed, first check the current branch and recent commits, fetch the relevant source, and update this handover file when a material architecture decision or verified milestone changes. Keep this file factual: clearly distinguish implemented, planned, and merely proposed behavior.


## 12. Security-focused three-pass update — 2026-12-20

The maintainer confirmed a successful local `assembleDebug` build after pulling commit `6adf8f8` (37 actionable tasks; `BUILD SUCCESSFUL in 12s`). That compile/package checkpoint covers the preceding history-selection, active-pointer ordering, startup-restore and settings-restore work. It does not cover the four later commits below.

The next three-pass work was performed on `fix/server-discovery-protocol` as four small commits (four commits, two source files changed; compare from `6adf8f8` to `f1d0492`):

### Pass 1 — fail closed on malformed legacy attachments

- `LegacyConversationMigration.legacyImages()` no longer silently drops malformed entries from an `images` array.
- An array entry must be a non-empty string other than the legacy literal `"null"`; invalid entries now abort the import.
- A single `image` value must be absent/null or a string; other JSON types abort the import.
- Base64 decode, private-file write, checksum verification, and SQLite transaction failure continue to abort migration. Original SharedPreferences are not deleted or rewritten, and the completion marker is not committed on failure.
- This deliberately prefers a retryable migration error over silently completing with missing attachment data.

### Pass 2 — stricter settings-backup validation

- Settings JSON validation now checks the contents of optional history objects, not just the root JSON type.
- History entries must be arrays of turn objects, or objects containing a turns array. Message text and response statistics must have expected JSON types; image attachment fields must have expected shapes.
- History timestamp values must be numeric.
- Server-specific preference keys must match the actual encoded server-key format and supported Ollama/LM Studio suffixes; arbitrary keys beginning with `server_settings_` are rejected.
- Existing known preference type validation remains in place.
- This is still the legacy JSON settings/history restore, **not** the full ZIP archive. Do not describe it as a complete conversation/database/attachment backup.

### Pass 3 — stable prompt preset identities

- `PromptPreset` now carries a UUID ID.
- Legacy `system_prompts` entries without IDs receive UUIDs, which are persisted. Duplicate IDs are replaced.
- Legacy positional `selected_prompt` values are translated to the corresponding preset UUID; the old default `general` resolves to the first preset. The stable ID is then persisted.
- Prompt selection, editing, rename/save, import and deletion now target IDs rather than titles or list positions.
- Conversation `prompt_preset_id` snapshots now receive the stable ID for new turns. Existing stored conversation rows are not rewritten by this change.
- Preset content remains in SharedPreferences for now. Moving presets into SQLite is still a later, separately migrated step.

### Verification boundary and next action

- Static source checks after the four commits confirmed the UUID import, ID persistence, legacy-index mapping, ID-based selection/edit/delete, strict history validation, server-key allowlist and strict legacy attachment handling.
- The latest source head is `f1d049259dd04a1cabeb61d386404941b35c9582`.
- **The four security/prompt commits have not yet had a local Gradle build or device/runtime test.** The earlier user-reported successful build applies only through `6adf8f8`.
- No automated persistence test suite has been added yet. Do not claim migration, restore, prompt-ID, rollback or runtime behavior is test-verified.
- Next checkpoint: pull the branch and run the maintainer's preferred command:
  ```powershell
  git pull
  .\gradlew.bat assembleDebug > build.log 2>&1; Get-Content build.log -Tail 25
  ```
- If the build succeeds, the maintainer can report only `BUILD SUCCESSFUL`. If it fails, provide `BUILD FAILED` plus the relevant preceding error lines.
- Continue with focused automated tests and review the send/cancellation checkpoint path before starting the full ZIP backup implementation.


### Follow-up prompt-migration safeguard

- A further commit, `2a60c8b06ae4ccb668eae8a95f8ff72a4bd7c739`, preserves legacy prompt-array positions when an entry is malformed. Rather than skipping a bad entry and shifting every later positional selection, the loader retains that slot as a read-only `Unavailable prompt N` placeholder with its own UUID.
- The latest branch source head is now `2a60c8b06ae4ccb668eae8a95f8ff72a4bd7c739`. This follow-up is also **not yet locally compiled or runtime-tested**.


## 13. Maintainer-supplied technical references — 2026-12-20

The maintainer supplied the following references for current and future Lantern work. Keep these links in the handover so future sessions can reuse them. Re-check living documentation before making implementation decisions; Android behavior and upstream server options can change.

### LLM server / backend compatibility

1. Llama App API documentation: https://llama.app/docs/api
   - Describes the Llama App `llama serve` API surface, including OpenAI-compatible `/v1/...` routes, Anthropic-compatible `/v1/messages`, llama.cpp-specific endpoints, streaming chat completions, and Bearer-token authentication when `--api-key` is configured.
   - Its documented local endpoint example uses port 9931. Treat that as this product's documented default/example, not a universal port assumption for every compatible server.

2. Upstream llama.cpp server README: https://github.com/ggml-org/llama.cpp/blob/master/tools/server/README.md
   - Primary upstream reference for `llama-server` flags, endpoints, model metadata, health checks, embeddings, multimodal support, streaming, router/service behavior, authentication, TLS and operational/security settings.
   - The current README documents OpenAI-compatible chat/completions/responses/embeddings routes, Anthropic Messages compatibility, reranking, parallel decoding, continuous batching, multimodal APIs and schema-constrained JSON.
   - Particularly useful for Lantern's future backend adapters: inspect `/v1/models` metadata (including input/output modalities), health/readiness semantics, embeddings normalization/response formats, and which optional endpoints/features are actually supported by the selected server build.
   - Security notes: API keys can be supplied by flag/file; the README recommends authentication and a reverse proxy for public deployments, and warns that the local service socket grants router API access to anyone who can access the socket. Never assume a LAN endpoint is authenticated merely because it is OpenAI-compatible.

### Android platform compatibility

3. Android 17 behavior changes for apps targeting API 37+: https://developer.android.com/about/versions/17/behavior-changes-17
   - Official Android documentation. Review both target-gated changes and the separately linked changes affecting all apps running on Android 17.
   - High-priority Lantern review topics include the new `ACCESS_LOCAL_NETWORK` runtime permission for apps targeting API 37 (relevant to user-configured LAN inference servers and discovery); background audio restrictions (relevant to TTS, hands-free capture/playback and audio focus); Bluetooth RFCOMM `InputStream.read()` returning -1 on disconnect (relevant only if Lantern uses RFCOMM); password-field visibility with physical keyboards; and large-screen behavior.
   - Android 17 also documents accessibility-related IME/text-change improvements. These are relevant to accessibility regression testing, but do not imply Lantern should implement a custom input connection if it uses standard Compose/TextView edit fields.

4. Android 17 features and APIs: https://developer.android.com/about/versions/17/features
   - Official feature/API index. Use alongside the behavior-change pages and API diff/release notes when assessing new platform capabilities.

5. Android 16 behavior changes for apps targeting API 36+: https://developer.android.com/about/versions/16/behavior-changes-16
   - Official migration checklist. Notable review areas include enforced edge-to-edge behavior and predictive-back changes, plus the rest of the target-gated changes on the page.

6. Android 16 summary: https://developer.android.com/about/versions/16/summary
   - Official index of documented Android 16 features and behavior changes, including changes that affect all apps regardless of target SDK.

### Secondary / community context — verify before acting

7. Reddit discussion: https://www.reddit.com/r/Android/comments/1rsv6cc/android_17_beta_2_starts_clamping_down_on_apps/
   - Community discussion about Android 17 Beta 2, Advanced Protection and restrictions on accessibility-service use.
   - Treat as a lead for investigation only. It is not an API contract or a substitute for current official Android security/accessibility documentation. Do not infer that ordinary assistive technology or Lantern's basic digital-assistant integration is blocked. Confirm the exact feature, device setting, app classification and release status before changing Lantern behavior.

8. Third-party Android 17 API 37 migration guide: https://ecorpit.com/android-17-api-37-behavior-changes-migration-guide-2026/
   - Useful secondary summary/checklist, including topics such as local-network permission and other targetSdk 37 changes.
   - Cross-check every technical claim against the official Android 17 behavior-change page and release notes before implementation. Do not treat its prioritization or deadlines as authoritative.

### Lantern application notes and future work

- Keep the current SDK configuration unchanged during the storage/security work: `minSdk 26`, `targetSdk 35`, `compileSdk 36`. These references are preparation material, not approval to raise target SDK now.
- Before a future API 36 target change, audit edge-to-edge, predictive back, large-screen behavior and all-app changes; test with TalkBack/NVDA-accessible workflows and real devices/emulators.
- Before a future API 37 target change, specifically audit LAN server connection/discovery permissions and user education, background TTS/audio lifecycle, Bluetooth read-loop termination if applicable, password-field behavior with external keyboards, and large-screen constraints.
- Lantern's server architecture should remain backend-specific and capability-aware. Do not assume every OpenAI-compatible server supports the same routes, request fields, modalities, embeddings, tools or streaming semantics. Probe conservatively, handle unsupported endpoints explicitly, and preserve the existing backend-specific settings separation.
- These references have been reviewed at a documentation level on 2026-12-20. No Android target-SDK migration, backend adapter implementation or device test was performed as part of adding them.

## 14. Verification update and three security passes — 2026-12-20

### Compile checkpoint reported by maintainer

- The maintainer reported `BUILD SUCCESSFUL in 13s` after pulling the branch containing the stable prompt-ID migration and malformed-prompt-slot safeguard (source baseline through commit `2a60c8b`; the later `92950c5` commit only added documentation references).
- This verifies Kotlin/Android compilation and debug APK packaging for that earlier source baseline. It does not verify the three source changes below, nor any runtime, migration, restore, network, or device behavior.
- Current source changes after that build require a fresh local compile checkpoint.

### Pass 1 — safer settings restore semantics

- Settings restore now merges only keys explicitly present in the imported JSON.
- It no longer clears every known setting or every server-specific setting before applying the backup. This prevents an older or partial backup from erasing settings introduced later or settings it never contained.
- An explicit JSON null removes only that named key.
- This remains the legacy JSON settings/history restore, not the full SQLite/database/attachment ZIP archive.

### Pass 2 — fail-closed history export

- Optional history export no longer silently substitutes an empty object when the stored history or timestamps JSON is malformed.
- Invalid history entry shapes and malformed turn records now abort the export rather than skipping a turn and producing an apparently successful but incomplete backup.
- The legacy JSON export deliberately exports text-only history; it does not preserve image/audio attachment payloads and must not be represented as a full conversation archive.

### Pass 3 — inference-server URL validation

- `normalizeServerUrl()` now accepts only HTTP or HTTPS URLs with a valid host and port.
- URLs containing user-info credentials, query parameters, or fragments are rejected rather than normalized into a different-looking endpoint.
- Manual connect now announces invalid URL input and stops before saving/connecting. Automatic reconnect rejects invalid URLs and logs the rejection.
- This is input validation, not transport encryption. The manifest still has `usesCleartextTraffic="true"` because local Ollama/LM Studio/llama.cpp deployments commonly use plain HTTP. Treat HTTP as unencrypted: do not send API keys or prompts over an untrusted network. Prefer HTTPS where the selected server supports it.
- OkHttp uses its default TLS configuration; no custom trust-all certificate verifier or permissive hostname verifier was found in the inspected MainActivity source. Re-check all networking classes before making a broader TLS-security claim.

### Android 17 networking and audio compatibility work — planned, not implemented
These are deliberate future work items, not completed features:

1. **Local network permission (API 37 target behavior):** audit the Android 17 `ACCESS_LOCAL_NETWORK` runtime permission and its target-SDK gating. Map every Lantern LAN operation: manual connection, saved-server connection, subnet discovery, health checks, reconnect polling, and any network callbacks. Design an accessible permission explanation and denial/revocation recovery. Do not raise target SDK to 37 as part of this audit.
2. **Background audio restrictions (API 37 target behavior):** map TTS playback, streamed TTS, WAV recording, hands-free voice activation, audio focus, foreground-service use, and lifecycle transitions. Confirm which Android 17 restrictions apply to each operation, and whether any service type/permission or user-visible start requirement changes. Preserve TalkBack and screen-reader operation; do not assume every audio path needs a foreground service.
3. **Compatibility test matrix:** test permission grant/deny/revoke, LAN reconnect, app background/foreground, screen off, audio interruption, process recreation, and accessibility announcements on Android 16 and Android 17. Verify against current official Android documentation before implementation.
4. **SDK policy remains unchanged:** `minSdk 26`, `targetSdk 35`, `compileSdk 36`. API 36/37 migration remains deferred until storage and backup work is stable and the platform/toolchain review is complete.

### Current source head and next checkpoint

- Source changes in this three-pass batch were committed in:
  - `fab9bf0` — preserve settings absent from partial restores.
  - `d89e802` — fail closed on incomplete history exports.
  - `998bba3` — validate inference-server URLs before connecting.
- The full branch head after these changes is `998bba3822b9858f052c2614796861beb711e2f2`.
- Static refetch checks confirmed the three intended code paths are present. The compare from `92950c5` reports only `MainActivity.kt` changed (42 additions, 9 deletions).
- **These three changes are not yet compiled or runtime-tested.** Ask the maintainer for a fresh `assembleDebug` checkpoint before proceeding with another source-edit batch.
- No automated tests were added in this pass. Next, review the new URL validation against IPv4, IPv6, hostnames, optional paths and existing saved-server formats; then add automated tests for URL normalization and settings backup validation before expanding the network security changes.

## 15. Batched verification and first JVM tests — 2026-12-20

### Maintainer build checkpoint

- The maintainer reported `BUILD SUCCESSFUL in 12s` after pulling commit `1975595`.
- This compile/package checkpoint covers the preceding restore-merge, fail-closed history-export and server URL-validation changes as they existed before the extraction/test commits below.
- The new test source and URL-validator extraction are not yet compiled or executed locally by the maintainer.

### URL validator extracted for direct testing

- Extracted the pure Java-URI-based normalization logic from `MainActivity.kt` into `ServerUrlValidator.kt`.
- MainActivity delegates to this helper; the validation policy is intended to remain unchanged.
- The helper accepts HTTP/HTTPS URLs with a host and valid optional port, rejects credentials/query/fragment/unsupported schemes, adds HTTP to scheme-less LAN addresses, lowercases scheme/host, and preserves an optional base path.
- Invalid input returns an empty string; manual connection and reconnect callers fail closed.
- This is input validation only. It does not add TLS, authenticate a server, or restrict connections to a trusted LAN.

### First automated test infrastructure

- Added JUnit 4.13.2 as an app test dependency.
- Added `ServerUrlValidatorTest.kt` with JVM tests for:
  - scheme-less IPv4 LAN addresses and trailing slash normalization;
  - HTTPS host canonicalization, port and base-path preservation;
  - IPv6 loopback literal handling;
  - unsupported schemes;
  - embedded credentials, query strings and fragments;
  - invalid ports, missing hosts and blank input;
  - hostnames without explicit ports.
- Repository tree inspection confirms the test source is present and there is currently no `.github/workflows` CI workflow.
- **Tests have not been executed.** Do not call them passing until `testDebugUnitTest` has actually run successfully.

### Commits in this batch

- `a91e85d` — extract URL normalization from MainActivity.
- `5bb2a55` — add independently testable ServerUrlValidator.
- `26d8b2d` — add URL validator JVM tests.
- `5ee7cc1` — add JUnit 4.13.2 dependency.
- The source changes are deliberately separate commits for easier diagnosis/revert. The maintainer handover is updated after these commits.

### Next local verification command

Run both the unit-test task and debug APK build in one Gradle invocation:
```powershell
git pull
.\gradlew.bat testDebugUnitTest assembleDebug > build.log 2>&1; Get-Content build.log -Tail 35
```
- On success, report `BUILD SUCCESSFUL` and whether the test task completed.
- On failure, provide `BUILD FAILED` plus the relevant final error lines.
- If IPv6 tests fail on the JVM, fix the validator/test behavior based on the actual exception/output rather than weakening the test without understanding the URI parsing behavior.

### Next engineering batch

1. Review the send/cancellation checkpoint path, especially whether a failed initial SQLite checkpoint can ever allow a network request to proceed.
2. Add tests around URL validation and backup validation without introducing Android framework dependencies into local JVM tests.
3. Review saved-server parsing and URL normalization call sites for any fallback that bypasses validation.
4. Review attachment URI/path trust boundaries and import size limits.
5. Keep full ZIP backup, SQLite prompt-preset migration and Android 16/17 target-SDK work separate; do not increase target SDK during this security batch.

### Additional send-path race fix in the same batch

- The send path now snapshots the selected server base URL, model, API key, API protocol, server type, system prompt and request-generation options on the main/UI thread before launching background work.
- The chat request and its liveness monitor use that same snapshot.
- This prevents a later settings/server selection change from causing an in-flight request to use a different endpoint or credentials from the endpoint being monitored, and avoids reading Compose-backed mutable state from the IO coroutine for these request arguments.
- This change has only been source-reviewed/refetched; it has not been locally compiled or runtime-tested yet.
- Commit: `895fb41` — snapshot server configuration for each chat turn.


## 16. Unit-test/build checkpoint and prompt metadata snapshot correction — 2026-12-20

### Maintainer verification

- The maintainer ran the combined `testDebugUnitTest assembleDebug` checkpoint and reported:
  - `BUILD SUCCESSFUL in 20s`
  - `43 actionable tasks: 10 executed`
- Treat the current seven `ServerUrlValidatorTest` JVM tests and debug APK build as passing for the source baseline that existed immediately before the prompt-metadata snapshot correction below.
- This is a local unit-test/build checkpoint only. It does not establish device/runtime/network/migration/restore behavior.

### Follow-up correction to the immutable request snapshot

- Review of the send coroutine found that the server/model/key/protocol/backend/system-prompt/generation options were captured before background work, but the persistence path still read the live Compose-backed `systemPrompt` and `selectedPrompt` values later.
- Added a main-thread `requestPromptPresetId` snapshot alongside `requestSystemPrompt`.
- Both the legacy-turn preservation save and the new user-turn SQLite checkpoint now persist `requestSystemPrompt` and `requestPromptPresetId`, matching the configuration captured for the in-flight request.
- This avoids a prompt or preset selection changed after Send from being written as the metadata for the already-started turn.
- Commit: `ae81c9c` — use immutable prompt metadata for chat persistence.
- This correction has been statically checked against the exact source after editing, but it has **not** yet been included in the maintainer's successful build/test run. Request a fresh `testDebugUnitTest assembleDebug` checkpoint after the next source batch.

### Current continuation priorities

1. Review cancellation/liveness interactions around the initial SQLite checkpoint and ensure a cancelled or failed checkpoint cannot start an HTTP request.
2. Review idempotent retry behavior in `checkpointNewTurn`, especially whether a pre-existing message ID is validated against its attachment metadata as well as conversation, position and user text.
3. Continue auditing settings-backup validation against the exact SharedPreferences key/type schema; keep it separate from full ZIP archive implementation.
4. Keep attachment cleanup conservative: remove only files proven unreferenced by committed database state.


### Follow-up liveness/checkpoint ordering correction

- A second review found that the server liveness monitor was started before the background task waited for the prior New Chat pointer update and completed the initial SQLite user-turn checkpoint.
- Moved liveness-monitor startup to immediately after `checkpointNewTurn()` succeeds and the active conversation ID is published on the main thread.
- If the initial SQLite checkpoint fails or is cancelled, no liveness monitor is started and the chat request is not reached. This also avoids reporting a server disconnect while Lantern is still waiting on local database/file persistence.
- The monitor still uses the same immutable server/key/protocol/backend snapshot as the chat request.
- Commit: `c03412a` — start server liveness checks after durable turn checkpoint.
- The prompt-metadata and liveness-ordering corrections (`ae81c9c`, `c03412a`) have been statically refetched and inspected, but neither is covered by the maintainer's preceding successful local build/test result. Run `testDebugUnitTest assembleDebug` after the next source-edit batch.


### Storage audit: idempotent attachment retry validation — 2026-12-20

- Review of `ConversationRepository.checkpointNewTurn()` found that its existing-message retry guard compared only conversation ID, message position and user text.
- A repeated call with the same message ID/text but different or missing images/audio could previously be accepted as an idempotent retry even though the durable attachment set did not match the attempted turn.
- Added `verifyExistingAttachments()` to compare the complete ordered attachment set on the existing-message path:
  - expected attachment count;
  - image/audio type and ordered position;
  - MIME type and byte size;
  - actual bytes against the retry payload;
  - stored-file SHA-256 verification when the attachment is file-backed.
- Legacy inline Base64 attachment rows are also decoded and compared, rather than being treated as equivalent based on metadata alone.
- A missing, extra, corrupt or different attachment now fails the retry instead of silently reusing a mismatched stored turn.
- The helper runs inside the same SQLite transaction as the existing-message idempotency check; it does not modify the existing attachment rows or delete any files.
- Commit: `3846f9c` — validate attachment identity on idempotent turn retries.
- This change has been statically checked after editing but has **not** yet been locally compiled or tested. Request the combined unit-test/debug-build checkpoint after this batch.


### Attachment read-size verification (2026-12-20)
- AttachmentStore reads can now accept the byte size already recorded in SQLite. When supplied, the store checks the file length before allocating the byte array, then checks the returned byte-array length again to catch a change during the read; SHA-256 verification remains in place.
- ConversationRepository passes each attachment row's stored byte_size and sha256 when loading a conversation and when verifying an idempotent retry. Legacy migration passes the just-written file's byte size and checksum during its readback verification.
- This is an integrity and memory-safety improvement for unexpectedly oversized/replaced files; it is not a configurable upload limit or a complete defence against arbitrary large valid metadata. No arbitrary attachment-size policy was introduced. Awaiting local unit-test/debug-build verification; no device/runtime test performed.


### Attachment orphan recovery (2026-12-20)
- Added a conservative startup reconciliation pass after legacy migration is attempted and before Compose UI is created. It queries committed SQLite attachment paths while holding a SQLite write transaction, then asks AttachmentStore to remove only recognised UUID-named files created by this store that have no database reference, plus leftover UUID-named temporary write files.
- Unknown filenames, directories, files outside the attachment directory, and any final file referenced by SQLite are left untouched. If listing/deletion fails, startup logs the failure and leaves remaining files for a later retry; cleanup does not alter database rows.
- The SQLite write transaction serializes the scan against repository attachment writes, avoiding deletion of a file between its creation and attachment-row commit. Startup invokes cleanup after migration has completed or failed, while the UI has not yet been created.
- Awaiting local unit-test/debug-build verification; no runtime/device crash-recovery test performed.


### Attachment write/failure-path audit — 2026-12-20

- Refetched and reviewed the current `AttachmentStore.kt`, `ConversationRepository.kt`, and `LegacyConversationMigration.kt` at branch head after the maintainer's successful `testDebugUnitTest assembleDebug` checkpoint.
- Confirmed the file extension allowlist in startup orphan cleanup matches every extension emitted by `storeBytes`: `jpg`, `png`, `webp`, `wav`, `mp3`, `m4a`, plus the generic `img`/`audio` fallbacks. The cleanup recognises the corresponding UUID-named `.tmp` files as well.
- `storeBytes` now delegates to `AttachmentFileWriter`, which writes the temporary file in the same attachment directory, calls `fd.sync()`, closes it through `use`, then renames it to the final name. Write/sync/rename exceptions trigger best-effort deletion of the temporary file only; a final file left by an ambiguous rename failure is handled by startup reconciliation.
- Repository save/checkpoint paths record each successfully returned new relative path before inserting its SQLite row. If later row insertion or transaction work fails, the new files are best-effort deleted; the SQLite transaction is rolled back in `finally`. `saveConversation` removes old files only after a successful transaction end. `deleteConversation` likewise removes payloads only after the database deletion transaction has ended successfully.
- Legacy migration tracks each returned file path, verifies the written bytes against stored size and SHA-256, and best-effort deletes tracked files on migration failure. The legacy preferences remain untouched.
- The former post-rename checksum-calculation gap is closed: SHA-256 is now calculated before the writer creates directories or files. An ambiguous rename failure can still leave a final UUID file without a returned metadata record; startup orphan reconciliation remains the safe recovery mechanism. Cleanup deletion failures are retried at a later startup rather than treated as successful deletion.
- No source-code change was made in this audit pass; this was a source inspection and handover correction only. No simulated disk-full, permission, process-kill, fsync, rename, SQLite commit-failure, or device/runtime test was performed.
- Next targeted hardening candidate: make the write operation's temporary/final-file lifecycle easier to test and tighten failure cleanup without weakening atomicity or deleting a path not created by the current operation. Before changing it, inspect the project's existing test setup and all `storeBytes`/`storeBase64` call sites. Keep the current same-directory temp-write, fsync, and rename sequence unless a tested alternative is demonstrably safer.
- Maintainer reported `BUILD SUCCESSFUL in 14s` after pulling the orphan-recovery batch. This confirms the combined debug unit-test and APK build command for that source baseline; it does not cover the audit notes or any runtime/device failure simulation.


### Attachment writer extraction and failure-injection tests — 2026-12-20

- Extracted the same-directory temporary-file, fsync, and rename sequence from the Android-context-dependent AttachmentStore into AttachmentFileWriter.kt. The writer accepts a small filesystem-operations interface so JVM tests can inject failures without Android framework mocks.
- AttachmentStore.storeBytes() now calculates SHA-256 before creating directories or files. A digest failure therefore cannot leave a newly renamed payload behind without metadata.
- Tightened failure cleanup: the writer best-effort deletes only the temporary file. It no longer blindly deletes the final destination after any exception, avoiding the possibility of deleting a pre-existing destination if a rename failed or behaved ambiguously. If rename throws after moving the file, the recognised UUID final file is left for startup reconciliation rather than guessed at during error handling.
- Added AttachmentFileWriterTest.kt covering successful write/rename, a write failure after the temp file is created, rename failure, and the case where cleanup itself fails and leaves a temp file for startup recovery.
- Commits: 759804b (checksum before write), f4d58fa (extract writer), 45b4592 (failure-cleanup tests).
- Exact committed source was refetched. Static review confirms AttachmentStore delegates to the extracted writer and the four success/failure test cases are present. These new tests and source changes have not yet been run through Gradle; maintainer verification is pending.
- No simulated SQLite commit failure, real disk-full condition, Android process kill, or device/runtime test was performed. The injected tests exercise the writer's filesystem boundary on the JVM, not Android filesystem/storage hardware behavior.
- Future build checkpoints should run testDebugUnitTest assembleDebug and then gradlew --stop so idle Gradle daemons are shut down after packaging. This only stops Gradle daemons for the wrapper version; it does not terminate unrelated Java processes or reduce peak build memory.


### Attachment writer unit-test and APK build checkpoint — 2026-12-20

- Maintainer ran the split PowerShell workflow: `git pull`, then `.\gradlew.bat testDebugUnitTest assembleDebug`, then `.\gradlew.bat --stop`.
- Maintainer reported `BUILD SUCCESSFUL in 2s` and `43 actionable tasks: 43 up-to-date`.
- Treat the current JVM unit-test task (including the four AttachmentFileWriter failure/success tests and the existing ServerUrlValidator tests) and debug APK build as successful for the current branch source. Gradle reports all tasks up to date, so this run confirms the checked build state but does not necessarily represent fresh task execution.
- Gradle daemon shutdown was issued as a separate command. This stops daemons for this wrapper Gradle version only; it does not terminate unrelated Java processes.
- This is a local JVM test/build checkpoint only. No APK installation, Android device/runtime, real disk-full, process-kill, or physical storage failure test was performed.
- The maintainer reports the combined redirection/exit-code PowerShell command was troublesome; prefer the three separate commands above rather than requiring a compound command.


### Attachment/import size-boundary audit — 2026-12-20

Source inspection only; no code changes in this pass.

Verified existing protections:
- Plain-text attachment import reads in 8 KiB chunks and rejects content above 1 MiB before appending more bytes.
- WAV recording is mono 16 kHz / 16-bit PCM and caps raw PCM at 60 seconds (1,920,000 bytes), before adding the 44-byte WAV header and Base64 encoding.
- Gallery and shared-image entry points take at most four URIs. Image processing is serialized through a single-permit semaphore, downsamples to a longest edge of 512 px in ultra-low-RAM mode or 1,024 px otherwise, and emits JPEG at quality 80.
- Image decoding uses a bounds-only pass and inSampleSize before allocating the decoded bitmap.

Open size-boundary questions requiring deliberate policy before edits:
- AttachmentStore.storeBase64() decodes the complete Base64 string before any size policy is checked. This affects normal repository writes and legacy migration.
- Legacy conversation migration imports image Base64 values from SharedPreferences without a decoded-byte ceiling. Those historical values may be larger than current 512/1,024 px output, so adding an arbitrary cap could make a previously recoverable migration fail.
- ConversationRepository.verifyExistingAttachments() decodes the retry payload into byte arrays for exact comparison; this temporarily duplicates attachment memory during retry verification.- Prompt import and settings-backup import currently read their selected documents fully into memory (readText() / JSONObject); unlike plain-text attachment import, these paths do not currently enforce a streaming file-size ceiling.
- UI attachment previews decode Base64 and create bitmaps for attached images. Current generated images are downsampled, but legacy image strings may be larger.

Next pass should establish explicit, backwards-compatible limits and accessible failure messages before enforcing them. Prefer checking encoded length before Base64 allocation, then validating decoded length; preserve legacy migration recoverability (for example, distinguish a legacy compatibility path from new user-selected attachments). Add focused tests for boundary behavior. Do not silently truncate payloads or silently skip legacy attachments.

### Bounded prompt/settings text imports — 2026-12-20

- Added `BoundedTextImport`, which reads a selected stream incrementally and enforces a byte ceiling against actual bytes read, rather than trusting provider-reported file metadata or calling unbounded `readText()`.
- Prompt text import now has a 1 MiB ceiling. Settings JSON import has a 10 MiB ceiling to leave room for text-only history exports. Both fail with a clear import-limit error; no input is truncated.
- Added JVM tests for exact-limit acceptance, one-byte-over rejection, empty input, and invalid zero limit.
- Commits: `830e825` (bounded reader), `a2e574e` (reader tests), `3e9f87d` (wire prompt/settings imports).
- Exact source changes are committed, but this batch has **not** yet been compiled or tested locally. Require the split `testDebugUnitTest assembleDebug` workflow before marking it verified.
- Legacy conversation migration and `AttachmentStore.storeBase64()` deliberately remain uncapped in this pass: the same storage path is used by legacy recovery, and an arbitrary ceiling could make old image attachments unrecoverable. A future change should separate trusted legacy migration from new user-selected attachment limits, with explicit compatibility behavior and tests.
- No change was made to backup semantics: settings JSON remains a settings/text-history export, not the planned full SQLite-plus-attachments ZIP archive. No runtime/device test was performed.

### Bounded prompt/settings import verification — 2026-12-20

- Maintainer pulled the bounded text-import changes and ran the split PowerShell build workflow.
- Reported result: `BUILD SUCCESSFUL in 32s`; `43 actionable tasks: 8 executed`.
- This confirms the changed tasks were actually executed (unlike the preceding all-up-to-date checkpoint), and the combined `testDebugUnitTest assembleDebug` task completed successfully for this branch baseline. This includes the four new `BoundedTextImportTest` cases, subject to Gradle's successful task result.
- The separate `.\gradlew.bat --stop` command was part of the agreed workflow; no claim is made about unrelated Java processes.
- This is local JVM unit-test and debug APK build verification only. No device install, runtime import attempt, malformed-provider test, or Android storage-provider compatibility test was performed.

### Attachment retry verification memory reduction — 2026-12-20

- Reviewed `ConversationRepository.verifyExistingAttachments()`. Previously it decoded every incoming image/audio Base64 payload into a retained list before querying SQLite, then loaded each stored payload for comparison. Peak temporary memory therefore included all decoded incoming attachments plus the currently-read stored attachment.
- Changed the expected list to retain the already-present Base64 strings and decode only the attachment currently being checked. The decoded incoming payload is released from the loop's live references before the next attachment is processed.
- Integrity behavior is preserved: attachment count/order/type/MIME/byte-size checks remain, file-backed stored data is still checked by AttachmentStore against recorded size and SHA-256, legacy inline rows are still decoded, and exact byte-for-byte comparison remains.
- Invalid incoming Base64 now fails with a contextual retry-verification error.
- Commit: `294469d` — decode retry attachments one at a time.
- This reduces peak duplicate decoded-payload memory for multi-attachment retries; it does **not** eliminate the two simultaneous byte arrays for the single attachment currently being compared. A true streaming byte comparison could reduce that further, but should only be attempted with tests that preserve Android Base64.DEFAULT whitespace/error semantics.
- Exact committed source has been refetched for static verification. Local JVM tests/debug APK build are still required. No device/runtime memory profiling was performed.

### Attachment retry memory-reduction build checkpoint — 2026-12-20

- Maintainer pulled commit `294469d` and ran `testDebugUnitTest assembleDebug`.
- Reported result: `BUILD SUCCESSFUL in 9s`; `43 actionable tasks: 8 executed`.
- This confirms the changed tasks executed and the combined JVM unit-test/debug APK build completed successfully for the attachment retry memory-reduction change.
- No device install, runtime retry scenario, or memory profiling was performed.

### Attachment preview decode caching — 2026-12-20

- Storage/memory review found both chat-composer attachment previews and rendered user-message image previews decoded Base64 before entering Compose's `remember(photo)` block. The resulting Bitmap was cached, but the Base64 decode and temporary byte array were repeated on every recomposition.
- Moved Base64 decoding and Bitmap creation inside the existing `remember(photo)` calculation at both sites. For an unchanged photo key, Compose now reuses the cached Bitmap without decoding the same Base64 payload again on each recomposition. A changed photo value naturally invalidates the remembered result.
- This is a focused UI allocation reduction; it does not change image encoding, stored attachment bytes, network payloads, or persistence semantics.
- Commit: `345327c` — cache attachment decoding with image previews.
- Static source verification only so far. Local unit tests/debug APK build required; no device memory profiling or Compose runtime test performed.

### Attachment preview decode-caching build checkpoint — 2026-12-20

- Maintainer pulled commit `345327c` and ran `testDebugUnitTest assembleDebug`.
- Reported result: `BUILD SUCCESSFUL in 12s`; `43 actionable tasks: 7 executed`.
- This confirms the changed tasks executed and the combined JVM unit-test/debug APK build completed successfully for the Compose attachment-preview decode-caching change.
- No device install, Compose runtime test, or memory profiling was performed.

### Stream Base64 attachment decoding directly to durable files — 2026-12-20

- Reworked `AttachmentFileWriter` to accept an `InputStream`, copy in 8 KiB chunks, calculate SHA-256 and byte size during the copy, fsync the temporary file, then rename it into place.
- `AttachmentStore.storeBase64()` now wraps the encoded ASCII input in Android's `Base64InputStream` and streams decoded bytes into the writer. It no longer materialises a second full decoded attachment `ByteArray` before writing.
- The original Base64 string and its ASCII representation still exist during this operation; this change specifically removes the additional full decoded-payload array. No arbitrary attachment-size cap was introduced.
- Existing safeguards retained: type/MIME validation, generated UUID filenames, same-directory temporary file, fsync, rename, temporary-file cleanup, orphan recovery compatibility, and persisted SHA-256/byte-size metadata. Empty decoded payloads are rejected. The stream writer reports metadata from the exact bytes it wrote.
- Writer tests now cover multi-chunk payload persistence plus computed byte size/checksum, empty-stream rejection, write failure cleanup, rename failure cleanup, and cleanup-failure recovery behavior.
- Commits: `ac62b9f` (stream writer), `5854916` (stream Base64 decoding), `e2d04a8` (stream-writer tests).
- Exact committed source was refetched and checked for the stream path, fsync, metadata, and test cases. Local JVM tests/debug APK build are still required. No device-level memory profiling or Android Base64 runtime test has been performed.


### Streaming attachment storage build checkpoint — 2026-12-20

- Maintainer pulled the streaming attachment-storage changes and ran the agreed local build workflow.
- Reported result: `BUILD SUCCESSFUL in 10s`; `43 actionable tasks: 8 executed`.
- This verifies the combined `testDebugUnitTest assembleDebug` run for the streaming writer, Base64InputStream integration, and writer tests on the current branch baseline.
- The test suite/build passed locally. No APK installation, Android device/runtime Base64 decoding test, or memory profiling was performed.
- Android's actual `Base64InputStream` behavior with the app's real payloads (including whitespace and malformed input) remains a runtime/instrumentation verification item.
- No arbitrary attachment-size cap was added. The stream path removes the extra full decoded-payload byte array, while the original Base64 string and ASCII input representation still exist during decoding.


### Attachment read-path memory audit and streamed Base64 reconstruction — 2026-12-20

- Traced the durable attachment read path from `ConversationRepository.loadConversation()` through `AttachmentStore.readBase64()`, Compose image previews, and the outgoing Ollama/OpenAI-compatible request builders.
- Confirmed that the current `Turn` and chat-request models still consume Base64 Strings. Replacing those Strings with file-backed attachment references would be a wider data-model and request-serialization change, so this pass preserves that contract.
- Before this change, `readBase64()` called `readBytes()`, allocating a complete raw attachment `ByteArray`, then Base64-encoded it into another representation. It now streams the file through a SHA-256 digest and Java's unwrapped Base64 encoder directly into the final encoded output buffer. The raw-payload-sized byte array is no longer required on this load path.
- Stored byte size is checked against the file length before opening and against the actual streamed byte count during/after reading. SHA-256 is calculated during the same pass and compared before the Base64 String is returned.
- The final Base64 String is still materialised because existing Compose state and chat request JSON require it. This is not a full file-backed/lazy attachment architecture and does not remove the Base64 Strings retained by loaded conversation turns.
- Added pure-JVM `AttachmentBase64ReaderTest` cases for multi-chunk output equivalence/no line breaks, recorded-size mismatch in both directions, and checksum mismatch.
- Commits: `614c6d0` (streaming Base64 reader), `5375cdc` (reader tests), `12e77e0` (wire reader into AttachmentStore).
- Exact source was refetched after the commits. Local `testDebugUnitTest assembleDebug` verification is pending. No Android device/runtime test or memory profiling has been performed.
- Next architectural opportunity after this focused pass: evaluate a file-backed attachment reference in the in-memory `Turn` model so loading a conversation does not retain every attachment as Base64 Strings, while preserving the existing server-specific JSON payloads and image preview behavior. Treat that as a separate, carefully staged refactor; do not combine it with this streaming-reader change.

### Streaming attachment read-path build checkpoint — 2026-12-20

- Maintainer pulled the streamed Base64 read-path changes and ran the agreed local workflow: `testDebugUnitTest assembleDebug`, followed by the separate Gradle daemon stop.
- Reported result: `BUILD SUCCESSFUL in 9s`; `43 actionable tasks: 8 executed`.
- This verifies the combined JVM unit-test and debug APK build for `AttachmentBase64Reader`, its four tests, and its integration into `AttachmentStore.readBase64()`. The reported task count indicates work was executed rather than the entire build being up to date.
- No APK installation, Android device/runtime attachment-read test, or memory profiling was performed.
- The implementation avoids allocating a complete raw attachment `ByteArray` on the file-backed Base64 reconstruction path, while still materialising the encoded output buffer/String required by the existing `Turn` and request contracts.
- The next separate architecture opportunity remains a file-backed attachment reference in the in-memory `Turn` model, to avoid retaining all loaded attachment Base64 Strings. Do not mix that wider model/UI/request-serialization change into the verified streaming-reader work.


### File-backed in-memory conversation attachments — implementation checkpoint — 2026-12-20

- Began the separate lazy-attachment refactor after the streamed Base64 read path passed the maintainer's local JVM tests and debug APK build.
- SQLite remains the source of truth. File-backed attachment rows are represented in loaded conversation models by path, MIME type, byte size and SHA-256 metadata instead of eagerly reading every payload into a Base64 String.
- Legacy inline attachment rows remain supported as inline data.
- MainActivity retains lightweight attachment references in restored turns. The Compose chat preview reads an image file only when that message is composed, verifies its recorded size/checksum through AttachmentStore, and decodes the bitmap off the main thread.
- The request builder resolves file-backed image/audio payloads only when constructing the selected request context; single-image OpenAI-compatible mode resolves only the chosen image rather than decoding every historical image first.
- Regenerating an older user turn hydrates only that selected turn's attachment payloads back into the composer. The legacy SharedPreferences history mirror no longer copies file-backed Base64 image strings back into its JSON; SQLite retains the attachment data.
- This is a first implementation pass and is **not yet build-verified**. Review all changed paths, especially request serialization, image preview, regeneration, history restore and legacy inline rows, before asking the maintainer to build.

- Follow-up safety pass: `ConversationRepository.saveConversation()` now reinserts file-backed reference rows when promoting/replacing a conversation and excludes those retained paths from post-commit orphan deletion. This prevents the fallback save path from dropping references or deleting their payload files.
- Static review confirms the active-chat restore and history-open paths carry both image and audio references; request construction resolves referenced audio as well as images; regeneration restores only the selected turn's payloads; preview reads remain checksum/size verified.
- No GitHub Actions workflow runs are configured/reported for this branch. Local compilation and runtime behaviour remain unverified until the maintainer builds and tests the APK.


### Lazy attachment build checkpoint and conversation-tail replacement fix — 2026-12-20

- Maintainer pulled the lazy file-backed attachment-reference implementation (commits `fbd56b7`, `eb017be`, `a87a0d8`, `88ebffa`) and reported that the combined `testDebugUnitTest assembleDebug` build passed. This verifies JVM unit tests and debug APK compilation/package for that baseline; it does not verify phone runtime behavior, attachment previews, regeneration, or memory savings.
- A source review of regeneration and edit-older-turn flows found that MainActivity truncates the in-memory `turns` list, but the SQLite message rows after the selected position remained. The next checkpoint then attempted to insert at an already occupied `(conversation_id, position)`, conflicting with the unique index.
- Commit `ff23b7d` — `Prune replaced conversation tails atomically`: when `checkpointNewTurn()` receives a genuinely new message ID, it collects file-backed attachment paths for the old message tail, deletes messages at/after the replacement position, and inserts the new user message inside the same SQLite transaction. Idempotent retries for an existing message ID do not prune anything.
- After the transaction commits, attachment files from the removed tail are deleted only if no remaining SQLite attachment row references the path. If the transaction fails, the old rows/files remain and newly created attachment files are cleaned up.
- This also covers editing an older turn because both regeneration and edit flows eventually call the same checkpoint with the shortened in-memory conversation length.
- Static review/refetch confirms the pruning is inside the new-message branch, the old tail deletion and new insert share the transaction, and payload cleanup happens after commit with a remaining-reference check.
- The maintainer subsequently ran the split `testDebugUnitTest assembleDebug` workflow after commit `ff23b7d` and reported `BUILD SUCCESSFUL`. Treat the conversation-tail correction as locally compile/test verified. No device/runtime regeneration or edit test has been performed.

### Application-scoped conversation storage and cancellation-safe final checkpoints — 2026-12-20

- Static lifecycle review found that MainActivity created its own `LanternDatabase` and closed it synchronously in `onDestroy()`, while its generation coroutine was cancelled by Activity lifecycle teardown and attempted a final assistant-response checkpoint. The close and final SQLite write could race. This was a code-path risk identified by inspection, not a reproduced runtime failure.
- Added `LanternApplication` as the process-lifetime owner of the shared `LanternDatabase`, `AttachmentStore`, and `ConversationRepository`. The manifest registers the Application class; MainActivity obtains the shared instances and no longer closes the database when the Activity is destroyed. No second database/store construction sites were found in the app's Kotlin source tree.
- Hardened the generation finalization path: IOException and general-exception handlers no longer suspend to the Main dispatcher before saving. The final assistant checkpoint now runs inside `withContext(NonCancellable + Dispatchers.IO)`, so Activity/lifecycle cancellation cannot interrupt that synchronous SQLite checkpoint once the coroutine reaches finalization. Network-disconnect and request-error UI handling is deferred until after the checkpoint.
- Commits: `a979358` (Application storage owner), `07d9be1` (MainActivity uses app-owned storage), `95cc69d` (manifest registration), `819cbaf` (non-cancellable final checkpoint), `016eec3` (ownership comment), `8ab7012` (retain checkpoint-failure warning on disconnect).
- Static refetch verification confirms the Application owns the shared instances, MainActivity no longer calls `conversationDatabase.close()`, and the final assistant checkpoint is dispatched in a NonCancellable IO context. The exception handlers contain no Main-dispatch suspension before the final checkpoint.
- History selection now cancels an active generation and joins its job before loading the chosen conversation. Because the final assistant checkpoint is in a `NonCancellable + Dispatchers.IO` section, this waits for the durable partial response before changing the active chat. The hand-off is intentionally stop-and-switch, not background generation.
- The initial user-turn persistence sequence (waiting for a preceding New Chat pointer clear, preserving legacy turns if needed, and inserting the new message) is also protected by `NonCancellable + Dispatchers.IO`. This prevents cancellation during that sequence from skipping the user-message row and then attempting an assistant checkpoint against a nonexistent row.
- Follow-up commits: `2c44dde` — stop and checkpoint an active generation before switching history; `2415ec6` — protect initial user-turn persistence from cancellation. Build verification for the combined lifecycle/history-switch batch remains pending.
- **Build verification is pending** for these lifecycle changes. Require the maintainer's split `testDebugUnitTest assembleDebug` and `--stop` workflow before treating them as compile-verified. No device/runtime Activity-recreation, force-stop, or cancellation stress test has been performed.
- The final checkpoint remains synchronous SQLite work; NonCancellable protects it from coroutine cancellation but cannot guarantee completion after process termination, power loss, storage failure, or an SQLite write error. Existing checkpoint-failure logging and user-facing warning remain in place.

### Application-scoped storage and cancellation-safe history-switch build checkpoint — 2026-12-20

- Maintainer pulled the lifecycle/history-switch batch and reported `BUILD SUCCESSFUL in 15s`; `43 actionable tasks: 8 executed`.
- The combined `testDebugUnitTest assembleDebug` task completed successfully. This locally verifies the JVM unit-test task and debug APK compilation/package for the Application-owned database/store/repository, cancellation-safe initial and final SQLite checkpoints, and history-switch cancellation/join changes.
- No APK installation, Activity-recreation test, rapid New Chat/history-switch test, process-death test, or device/runtime persistence stress test has been performed. Treat those as unverified runtime behavior.
- Follow-up source audit should specifically check the New Chat action: unlike the history-open path, its current handler cancels the active generation but does not visibly join it before scheduling the active-conversation pointer clear. Inspect the ordering against the NonCancellable initial checkpoint before changing it.

### New Chat pointer-reset ordering — implementation checkpoint — 2026-12-20

- Follow-up static review found that the New Chat action cancelled the active generation and queued an active-conversation pointer clear, but did not wait for the generation job to finish before clearing the pointer. The generation's initial user-message checkpoint is deliberately NonCancellable; if New Chat raced that checkpoint, its active-ID write could occur after the reset and leave the old conversation selected.
- Updated the New Chat handler to capture the active generation and preceding pointer-update job, cancel the generation, and publish the pointer-reset job immediately. The reset job serially waits for the preceding pointer operation and the cancelled generation (including its final checkpoint) before clearing `active_conversation_id`.
- Publishing the reset job before returning from the click handler means a subsequent Send snapshots it as `pendingActivePointerUpdate` and waits for the reset before inserting/selecting its new conversation. History selection already uses the same active-pointer serialization and selection-generation guard.
- Commit: `4a67d6f` — serialize New Chat reset after generation checkpoint.
- Commit diff was fetched and reviewed. The preceding lifecycle/history-switch batch passed the maintainer's local `testDebugUnitTest assembleDebug` build, but this additional New Chat change is **not yet build-verified**. Require another local build checkpoint. No rapid New Chat/Send device stress test has been performed.

### Conversation deletion and shared attachment-file safety — 2026-12-20

- Static review found that `ConversationRepository.deleteConversation()` collected attachment paths from the deleted conversation and unconditionally deleted those files after the SQLite transaction. That assumes attachment paths are exclusive to one conversation, but `saveConversation()` deliberately preserves file-backed references. If the same stored path is referenced by another surviving message/conversation, direct deletion could leave that surviving row pointing to a missing file.
- Commit `7b1d56a` — `Preserve shared attachments when deleting conversations`: removed direct per-conversation file deletion. After the conversation/pointer transaction commits, deletion now calls the existing `cleanupUnreferencedAttachments()` reconciliation path. That method obtains a SQLite write transaction, collects all remaining referenced paths, and removes only unreferenced managed files (including recoverable temporary files). This keeps the reference check and filesystem cleanup serialized against repository attachment writes.
- Cleanup failure is logged and does not turn an already-committed conversation deletion into an apparent deletion failure. The startup cleanup pass remains available to retry orphan cleanup later.
- Commit diff reviewed. This is a defensive invariant fix; no reproduced user-visible missing-attachment incident was reported. Build verification is pending, and no runtime test that deliberately shares one attachment path between two conversations has been performed.

### Serialize attachment reference checks with filesystem deletion — 2026-12-20

- The shared-path review also found that the existing cleanup helper used by `checkpointNewTurn()` checked for remaining references and deleted the file after the original transaction had ended, leaving a check/delete race. `saveConversation()` had a separate direct-delete path that checked only whether the path was retained in the conversation being replaced, not whether another conversation still referenced it.
- Commit `aff0cb3` — `Serialize attachment reference checks with file cleanup`: `saveConversation()` now routes obsolete paths through the shared cleanup helper, and that helper performs the remaining-reference query plus file deletion inside a fresh SQLite write transaction. `checkpointNewTurn()` already uses the same helper, so tail-pruning cleanup now receives the same serialization guarantee.
- Combined with `7b1d56a`, conversation deletion runs the full unreferenced-file reconciliation under a write transaction after its database delete commits. The intended invariant is now: before a managed attachment file is deleted, cleanup holds a SQLite write transaction and confirms no attachment row references its path.
- Static diff review confirms the helper is called only after the preceding conversation transaction has ended, avoiding nested transactions. Filesystem deletion failures remain best-effort and can be retried by startup orphan cleanup.
- Build verification is pending for both shared-attachment safety commits and the earlier New Chat ordering fix. No runtime test with intentionally shared attachment paths or concurrent attachment writes has been run.


### New Chat and shared-attachment safety build checkpoint — 2026-12-20

- Maintainer confirmed that the local `testDebugUnitTest assembleDebug` build completed successfully after pulling the latest branch changes.
- This verifies the combined JVM unit-test task and debug APK compilation/package for the New Chat pointer-reset ordering fix (`4a67d6f`), shared attachment deletion reconciliation (`7b1d56a`), and serialized attachment reference-check/file-deletion helper (`aff0cb3`), together with the preceding lifecycle/history-switch changes.
- No APK installation, device/runtime test, rapid New Chat/Send test, shared-path attachment test, or concurrent attachment-write stress test has been performed. Those behaviors remain source-reviewed but runtime-unverified.


### Startup migration and attachment-orphan cleanup audit — 2026-12-20

- Re-fetched and reviewed the current startup path in `MainActivity.onCreate()`, `LegacyConversationMigration.migrate()`, `ConversationRepository.cleanupUnreferencedAttachments()`, and `AttachmentStore.cleanupUnreferencedFiles()`.
- Startup snapshots the legacy SharedPreferences once, runs migration on IO, then runs orphan cleanup before publishing Compose content. Migration validates the snapshot before opening its transaction, rechecks the migration marker inside the transaction, imports rows and attachment payloads together, and writes the completion marker in that same transaction. A failed migration rolls back its rows and removes newly created payload files; the original preference snapshot remains untouched.
- Activity recreation can cause another startup coroutine to attempt migration/cleanup. The database transaction and in-transaction marker recheck serialize duplicate migration attempts; the second attempt observes the committed marker. Cleanup also takes a SQLite write transaction, so it serializes with repository attachment writes and their file creation/commit sequence.
- The cleanup scan is restricted to direct files in the managed attachment directory, recognised attachment extensions, UUID-based filenames, and canonical direct-child paths. It deletes temporary files and recognised final files absent from the committed reference set; unrelated files and nested paths are not swept.
- No source change was warranted in this pass. These are static code-path findings, not device stress-test results. Filesystem deletion and SQLite commit are not a truly atomic cross-resource transaction; catastrophic storage/commit failures can still require recovery, so do not describe the operation as crash-atomic.
- The maintainer confirmed the latest `testDebugUnitTest assembleDebug` run succeeded; this audit itself made no code changes and therefore required no additional build.
- Next audit focus: inspect the exact attachment file-write/rename contract alongside repository transaction boundaries, then review schema constraints/migrations and available persistence test infrastructure. Keep any fixes narrowly scoped and separately verified.


### Attachment write finalisation and repository transaction-boundary audit — 2026-12-20

- Re-fetched and reviewed `AttachmentFileWriter.kt`, `AttachmentStore.kt`, and the complete transaction boundaries in `ConversationRepository.saveConversation()` and `checkpointNewTurn()`.
- The writer uses a UUID-derived final name and same-directory `.tmp` staging file, streams in 8 KiB chunks, updates SHA-256 and byte count while writing, calls `FileDescriptor.sync()`, closes the stream, rejects empty payloads, and renames the temporary file to its final name. Failure cleanup only targets the temporary name; an ambiguous rename outcome is intentionally left for the conservative orphan reconciliation pass.
- All production `storeBase64()` call paths inspected are invoked while the repository/migration SQLite write transaction is active. Startup cleanup and stale-file deletion also acquire the SQLite write transaction, so the fixed temporary naming convention is not concurrently swept while a repository writer is active.
- `saveConversation()` captures candidate old paths before its replacement transaction, but the subsequent deletion helper rechecks each candidate against all remaining attachment rows while holding a new write transaction. A concurrent path omitted from the initial candidate snapshot could at worst leave an orphan for startup cleanup; it is not deleted while referenced. Retained file-backed references are reinserted in the replacement transaction.
- `checkpointNewTurn()` creates new attachment files and inserts their rows in the same transaction; rollback cleanup removes newly created paths. Tail-file deletion occurs only after commit and is rechecked under the cleanup write transaction.
- The schema's unique `(message_id, position)` index matches the ordered attachment insertion paths; v1→v2 migration assigns deterministic positions by rowid before creating that index. Foreign-key cascades cover message/conversation deletion. No schema edit was justified by this review.
- No source change was warranted. Residual durability caveat: file contents are fsynced before rename, but the parent directory itself is not explicitly fsynced after rename; sudden power loss may therefore have filesystem metadata durability limits. The DB/file pair is not a cross-resource atomic commit. Do not claim stronger crash guarantees than implemented.
- This was static review only. Existing local `testDebugUnitTest assembleDebug` confirmation covers the current branch compile/unit-test task, but no new tests or build were needed for this no-change audit.


### Settings backup and SQLite conversation-history restore — 2026-12-20

- Audit found a real canonical-store mismatch: the optional history export read the legacy `history` SharedPreferences mirror, while history UI and live persistence use SQLite. Restore wrote imported history back to that preference mirror only. Once the one-time migration marker existed, restored conversations were therefore not imported into the database and did not appear in Lantern's history list.
- Settings backup export now obtains its optional history from `ConversationRepository.exportTextHistory()`. It holds a SQLite transaction while collecting conversation headers, messages, and attachment metadata, giving the JSON a consistent database snapshot. The portable history remains text-only: image/audio payloads are omitted and explicit attachment markers are appended to the corresponding user text.
- Backup history entries now carry a stable key derived from the conversation's existing `legacy_key` or ID, plus the display title and turns. This avoids collisions between conversations with identical titles and allows imported conversations to retain their backup identity across repeated export/restore cycles. Old title-keyed history arrays and object entries remain accepted.
- Export now enforces the same 10 MiB UTF-8 size limit used by import, so Lantern does not knowingly create a backup that its own importer will reject.
- Restore now calls `ConversationRepository.restoreBackupHistory()` and writes history into canonical SQLite in one transaction. It upserts by stable backup identity, preserves conversations absent from the backup, preserves existing imported conversation system-prompt metadata, and replaces the message set for matching backup-imported conversations. Legacy `history:<title>` migration keys are checked as a fallback to avoid duplicating conversations when restoring older title-keyed backups.
- New text-only exports omit image/audio bytes but mark their presence. Older backups that included image Base64 remain importable: payloads are written through the normal attachment store, metadata rows are inserted in the same SQLite transaction, failed imports remove newly created files, and successful replacement runs the conservative orphan reconciliation pass. Audio payloads were not part of the prior JSON history format and remain represented only by text markers.
- The restore action is disabled while a generation is active, preventing a restore from deleting the message row that an in-flight generation is about to checkpoint. Import parsing and database work run off the main thread. Settings still use SharedPreferences and are committed after the SQLite history transaction; these two stores cannot be made cross-resource atomic. If the preferences commit fails after history succeeds, the UI reports the partial restore rather than claiming total failure without explanation.
- Relevant source commits: `d57e477`, `aafd3f5`, `9c3d31d`, `d66b2a8`, `028df26`, `da61721`, `1e12898`, `7aaf6a1`, `4e95a6c`, `708d848`, `a47da9d`, `ebf5265`, and `28c75aa`. The repository and Activity source were refetched after the edits; compare from the preceding audit checkpoint shows only those two Kotlin files changed in this pass.
- No SQLite repository tests were added because the current module has only JUnit JVM tests and no Android SQLite/Robolectric instrumentation setup. The existing JUnit suite cannot execute `SQLiteOpenHelper` transactions meaningfully. **The maintainer's local `testDebugUnitTest assembleDebug` build subsequently passed (see the build-checkpoint entry below).** No device restore/export test has been performed.
- This remains the existing JSON settings backup with optional text-only conversation history, not the planned full ZIP backup containing the SQLite database, attachment payload directory, settings, and manifest. Do not describe it as a complete app-data backup.


### SQLite-backed JSON history backup/restore build checkpoint — 2026-12-20

- The maintainer pulled the latest backup/restore changes and confirmed `BUILD SUCCESSFUL in 15s` with `43 actionable tasks: 8 executed`.
- This confirms the local `testDebugUnitTest assembleDebug` workflow completed successfully for the SQLite-backed history export/restore implementation and its MainActivity integration. The JVM unit-test task passed and the debug APK compiled and packaged.
- This is a compile/package and existing-JVM-suite checkpoint only. No Android device/runtime export or restore test has been performed; verify that exported history reimports into SQLite and appears in the history UI, that repeated restores update rather than duplicate imported conversations, and that older JSON backups containing image payloads still import correctly.
- No dedicated SQLite repository tests exist yet; the current JVM suite does not exercise Android SQLite transactions. The settings SharedPreferences commit and SQLite history transaction are separate stores and are not cross-resource atomic.
- The current feature remains the JSON settings backup with optional text-only conversation history (while retaining compatibility with older image-bearing JSON imports). The agreed full ZIP backup containing the SQLite database, attachment payloads, settings, and manifest remains unimplemented.

### Robolectric SQLite repository test harness — 2026-12-20

- Added Robolectric 4.14.1 as a test-only dependency and enabled Android resources for local unit tests. Production dependencies and app SDK levels are unchanged. This lets the existing testDebugUnitTest task execute Android framework SQLite code without requiring a physical device.
- Added ConversationRepositoryTest.kt with four database-backed cases:
  1. Save/load round-trip preserves conversation metadata, ordered turns, message IDs, and summary turn count.
  2. Text export keeps two conversations with identical display titles distinct by stable IDs and emits photo/audio markers without embedding payloads.
  3. Repeated restore updates the same stable-key conversation rather than duplicating it, while preserving an unrelated local conversation absent from the backup.
  4. A malformed later turn causes the complete restore transaction to roll back, leaving no partially imported conversation.
- Tests use Robolectric's application context, the real LanternDatabase, AttachmentStore, and ConversationRepository; they are not mocks of the SQLite layer. Test setup/teardown clears the dedicated database and managed attachment directory.
- Commits: 2cbeb89 (Robolectric test runtime/configuration) and 7b4b5ee (repository tests).
- Both changed files were re-fetched from fix/server-discovery-protocol after commits and their contents reviewed. No local Gradle build or test execution has yet been performed against these new changes. The maintainer must pull and run testDebugUnitTest assembleDebug; first run may need network access to download Robolectric and its runtime artifacts. If dependency resolution fails, capture the Gradle error rather than removing the tests pre-emptively.
- These tests cover core repository persistence/export/restore transactions, not the full migration matrix, every attachment failure mode, multi-thread contention, device filesystem behaviour, or UI flows. Add further focused tests after this first harness is confirmed working.


### SQLite attachment-schema fix and first successful Robolectric repository-test run — 2026-12-20

- Commit `209c25764c0ea53ad4aa79fcb1e14dcbadd5ecd5` fixes the `attachments` table SQL in `LanternDatabase.kt`: the table-level `CHECK` constraint is now placed after all column declarations and before the foreign-key clause. SQLite rejected the previous ordering because `mime_type`, `byte_size`, and `sha256` were declared after a table constraint.
- The maintainer pulled the commit with `git pull --ff-only`; Git reported a clean fast-forward from `ec24e22` to `209c257`. The only untracked local file reported was `build.log`, which was intentionally left untouched.
- The first local test run on the Windows ARM64 JDK had failed because the Conscrypt Windows ARM64 native library was unavailable. The maintainer installed a side-by-side x64 JDK 17 and configured it for the current PowerShell session; Java reported `os.arch = amd64`. This changes only that PowerShell session's Java selection and leaves the ARM64 JDK installed.
- With the x64 JDK and the schema fix, the maintainer ran `.gradlew.bat testDebugUnitTest assembleDebug` and reported `BUILD SUCCESSFUL in 40s` with `45 actionable tasks: 7 executed`.
- This is the first successful local execution of the Robolectric-backed `ConversationRepositoryTest` suite against the corrected SQLite schema, together with the complete current JVM unit-test task and debug APK compilation/package. The four repository tests that had previously failed during database creation/restore now pass as part of the successful test task.
- This verifies JVM unit tests and debug APK compilation/package only. No APK installation, Android device/runtime database creation, export/restore workflow, attachment UI, lifecycle stress test, or physical-device test has been performed. Do not infer runtime verification from this checkpoint.
- The maintainer uses NVDA and copies terminal output via Select All/paste; keep future commands short and output requests concise. The x64 JDK selection is session-scoped; if a new PowerShell window is opened, reapply the two `JAVA_HOME` and `Path` assignments before running Gradle tests.


### Expanded SQLite persistence and legacy-migration regression coverage — 2026-12-20

- Added `LegacyConversationMigrationTest.kt` with Robolectric tests using the real `LanternDatabase` and `AttachmentStore`:
  1. A successful legacy import preserves conversation metadata, system prompt, image bytes/checksum, and the active-conversation pointer; a second migration call observes the completion marker and imports nothing again.
  2. A deliberately invalid attachment in a later turn fails after an earlier attachment has been written. The test asserts the SQLite transaction rolls back all conversations/messages/attachment rows, the migration marker and active pointer remain absent, newly created payload files are cleaned up, and the original preferences snapshot remains unchanged. It then corrects the payload and retries, asserting the migration succeeds.
- Expanded `ConversationRepositoryTest.kt` with two further real-SQLite cases:
  1. A failed conversation replacement (duplicate message primary key after a new attachment has been written) rolls back the replacement, preserves the original conversation and original attachment bytes, and removes only the newly created file.
  2. Deleting a conversation does not remove an attachment file still referenced by another conversation; the surviving conversation can still load and verify the shared payload.
- Test-only changes; no production source, schema, or runtime behavior was modified.
- Commits: `1e8fd5b` (legacy migration tests), `6453d98` (repository attachment rollback/shared-path tests), `3184f84` and `64cd340` (test import cleanup).
- Static refetch confirms both test files contain the intended cases and the branch compare from `1ee76ce` contains only these two test files changed.
- **Local Gradle execution is pending.** Do not mark these six new regression cases as passing until the maintainer runs `testDebugUnitTest assembleDebug`. No Android device/runtime migration or attachment test has been performed.


### Follow-up local verification and schema/foreign-key regression coverage — 2026-12-20

- This entry supersedes the earlier “Local Gradle execution is pending” note above: after the six expanded migration/repository regression cases were added, the maintainer pulled the latest branch and confirmed `testDebugUnitTest assembleDebug` completed with `BUILD SUCCESSFUL in 27s` and `45 actionable tasks: 2 executed`.
- The successful run covers the Robolectric-backed repository and legacy-migration tests present at that checkpoint, plus debug APK compilation/package. It does not establish Android device/runtime behavior.
- Static review of `LanternDatabase.kt` confirms foreign-key enforcement is enabled in `onConfigure`; conversation → message → attachment relationships use `ON DELETE CASCADE`; the v1→v2 migration adds attachment positions in rowid order, then creates the unique `(message_id, position)` index and storage-location triggers.
- Added `LanternDatabaseMigrationTest.kt` in commit `17837c5` with two additional Robolectric cases:
  1. Construct a version-1 database, open it through the current helper, verify v1→v2 upgrade preserves existing conversation/message/attachment rows and assigns deterministic per-message attachment positions, then verify message deletion cascades to attachments.
  2. Verify orphan attachment insertion is rejected, valid foreign-key rows pass `PRAGMA foreign_key_check`, and deleting a conversation cascades through messages to attachment rows.
- These two newly added tests have been committed and their file was re-fetched from the branch. **They have not yet been run locally.** The next maintainer checkpoint should run `testDebugUnitTest assembleDebug`; do not mark the new migration/foreign-key cases as passing before that.
- No production source or database schema behavior was changed in this pass. The v1 migration and FK rules are now directly covered by tests rather than relying only on source inspection.
- Remaining persistence work: add a fuller database integrity/recovery test matrix, exercise backup/restore end-to-end, and design the agreed staged full ZIP backup (SQLite database, attachment payloads, settings, manifest). Do not describe the existing JSON settings/history export as a full application backup.
- No APK installation or physical-device test was performed.

### SQLite schema regression tests and Android CI — 2026-12-20

- The feature branch `fix/server-discovery-protocol` is intentionally ahead of `main` (233 commits at this checkpoint). It contains the newer SQLite conversation-persistence implementation and its test work. Do not switch this work onto `main` or merge draft PR #1 without the maintainer explicitly requesting it.
- The maintainer's latest local confirmation before this batch was `BUILD SUCCESSFUL in 27s` with `45 actionable tasks: 2 executed` for `testDebugUnitTest assembleDebug`. This checkpoint included the six expanded Robolectric persistence/migration cases described above, but not the two new cases below.
- Added `LanternDatabaseMigrationTest.kt`:
  - `versionOneUpgradePreservesRowsAndAssignsAttachmentPositionsInRowOrder` builds a version-1 SQLite file, exercises the real helper upgrade, checks preserved rows and deterministic attachment positions, verifies the migrated storage-location trigger, and checks cascading deletion.
  - `foreignKeysRejectOrphanAttachmentsAndCascadeConversationDeletion` checks orphan rejection, `PRAGMA foreign_key_check`, and conversation/message/attachment cascade behavior.
  - The v1 fixture deliberately omits the storage-location CHECK so the test exercises the triggers installed by the migration.
- Test commits: `17837c5` (initial migration/FK coverage), `a7a863a` (assert migrated storage guards and remove unused import), and `1d37004` (close the database helper in teardown even when a test fails). The final test file was fetched again from the branch and checked. **These two new tests have not been run locally yet.**
- Added `.github/workflows/android.yml` in commit `a50317d`. It runs `testDebugUnitTest assembleDebug` on pushes to `main` and this feature branch, on pull requests targeting `main`, and via manual dispatch; it uses Ubuntu/JDK 17 and uploads the debug APK as a 14-day artifact.
- The workflow file was re-fetched and its contents verified. No workflow run was returned for the setup commit at the time of this handover update, so CI is configured but not yet verified green.
- No production Kotlin source or SQLite schema behavior changed in this batch. No Android device/runtime test was performed.
- Next local checkpoint: `git pull --ff-only`, then `.\gradlew.bat testDebugUnitTest assembleDebug`. Keep the existing session's x64 JDK 17 selection if running Robolectric on Windows ARM64.
- Continue with the staged full ZIP backup design only after these schema tests pass. The current JSON export/import remains a settings backup with optional text-only conversation history, not a complete app-data backup.

### Android CI first-run diagnosis and workflow correction — 2026-12-20

- The first Actions run (`50673203318`, run number 3) successfully checked out the feature branch and installed JDK 17, then failed before Gradle started: Linux returned exit code 126 because the repository's `gradlew` file lacks the executable bit.
- This was a workflow invocation failure, not a Kotlin compilation or test failure. The job's Gradle step never ran and the APK upload was skipped.
- Corrected `.github/workflows/android.yml` in commit `ffe348e`: invoke the wrapper as `bash ./gradlew --no-daemon testDebugUnitTest assembleDebug`, which does not depend on the executable bit, and move checkout/setup-java/upload-artifact to their v5 action releases to avoid the Node 20 deprecation warnings seen in the first run.
- The corrected workflow file was re-fetched and verified. A successful run of the corrected revision has not yet been observed; do not report CI as green. The next push-triggered run should confirm the fix.
- The workflow's original failed run checked out commit `4024522`; it therefore did not include the later test-teardown cleanup commit `1d37004` or the corrected workflow. The new migration tests remain locally unverified until the maintainer's next `testDebugUnitTest assembleDebug` run.
- Current work remains on `fix/server-discovery-protocol`; no merge or rebase onto `main` was performed.

### Legacy image-bearing JSON restore regression coverage — 2026-12-20

- Added two Robolectric tests to `ConversationRepositoryTest.kt` in commit `b2e4bfb`:
  1. `restoreImportsLegacyImagePayloadIntoManagedAttachmentStorage` restores an older title-keyed history entry with a single legacy `image` Base64 field, then verifies the image is migrated into app-private managed storage with MIME type, byte size, SHA-256 verification, and readable original bytes.
  2. `failedImageBackupRestoreRollsBackExistingConversationAndNewFiles` first imports a stable-key conversation with an image, then attempts to replace it with a valid image followed by invalid Base64. It asserts the existing conversation/message/attachment remain intact and the newly created replacement file is removed.
- The updated test file was re-fetched and inspected. These tests have **not** yet run locally. The next successful `testDebugUnitTest assembleDebug` checkpoint should include them together with the schema-upgrade and foreign-key tests.
- The repository implementation already stages conversation row replacement inside a SQLite transaction, tracks newly created attachment paths for rollback cleanup, and reconciles obsolete files after commit. These tests now exercise the important image-bearing restore/rollback path directly.
- Do not call this a full ZIP backup: it remains the JSON settings/history import path, and exported history is text-only. The full SQLite + attachment payload + settings + manifest archive is still outstanding.

## 10. Full encrypted backup/restore work (2026-12-20)

- The agreed full archive design is in `docs/BACKUP_RESTORE_DESIGN.md`. It is separate from the legacy JSON settings/history transfer.
- Prompt presets already have stable UUID IDs in `system_prompts`; `selected_prompt` is ID-based, with legacy positional selection migration. Do not add a prompt-ID migration as part of backup work.
- Added `BackupCrypto.kt`: a versioned envelope using PBKDF2-HMAC-SHA256 (600,000 iterations), AES-256-GCM, fresh random salt/nonce, and authenticated header data. It consumes and clears the supplied password char array.
- Added `BackupCryptoTest.kt` covering large-payload round-trip, fresh salt/nonce, wrong-password and ciphertext-tamper rejection, invalid headers/KDF bounds, short passwords, and truncated envelopes.
- Important API contract: decryption can write provisional plaintext before GCM tag verification completes. The caller MUST decrypt only into a private staging file, discard it on any exception, and never inspect/install it until `decrypt` returns successfully.
- The crypto class and tests have been committed, but no local Gradle test/build has yet verified them. Next: fetch/review the exact committed sources, then ask the maintainer to pull and run `testDebugUnitTest assembleDebug` before building further layers.
- No ZIP writer, manifest validation, SQLite snapshot, attachment packaging, restore journal, SAF integration, or backup UI has been implemented yet.
- Do not claim a full backup is available until all of those layers and failure-injection tests are complete.


### AES-GCM provisional-plaintext regression test — 2026-12-20

- Added `modifiedCiphertextMayWriteProvisionalPlaintextBeforeAuthenticationFails` to `BackupCryptoTest.kt` in commit `b6807daf53bde5214eefafc5da8789db559c39ab`.
- The test encrypts a payload larger than the crypto buffer, tampers with the authentication tag, then confirms decryption fails while provisional plaintext has already been written to the supplied output stream.
- This makes the critical staging contract executable: callers must decrypt only to an isolated private staging file and discard it completely unless `BackupCrypto.decrypt` returns successfully. They must not parse the ZIP or move any files from that output before authentication completes.
- The test source was re-fetched from the feature branch and its presence/assertions verified. It has **not** been run locally. The full `testDebugUnitTest assembleDebug` task is now required before implementing the ZIP layer.
- No production code changed. No changes were made to the Python `lantern-kb` repository.


### AES-GCM test portability correction — 2026-12-20

- The maintainer's Windows/JDK test run executed 38 unit tests; 37 passed and `modifiedCiphertextMayWriteProvisionalPlaintextBeforeAuthenticationFails` failed at its assertion that the output stream must already contain plaintext.
- The test incorrectly treated one JCA provider's buffering behavior as universal. AES-GCM implementations may emit unauthenticated plaintext during `Cipher.update()`, or buffer it until final tag verification. Both behaviors are valid; the security requirement is independent of provider behavior.
- Removed that provider-specific assertion test. The existing `rejectsWrongPasswordAndModifiedCiphertext` test continues to verify that modified ciphertext is rejected with `SecurityException`.
- The production contract remains unchanged and mandatory: decrypt only into isolated private staging, do not parse or install provisional output, and discard the entire staging output whenever decryption throws. This is necessary even if a particular provider happens to buffer all plaintext until authentication.
- This correction changes tests/documentation only; no production crypto code changed. The maintainer must rerun `testDebugUnitTest assembleDebug` before ZIP implementation proceeds.


### Streaming encrypted-backup ZIP writer — 2026-12-20

- The maintainer pulled the AES-GCM provider-portability correction and reported `BUILD SUCCESSFUL` for `testDebugUnitTest assembleDebug` in 27 seconds. This verifies the corrected crypto tests and debug assembly on the maintainer's Windows/JDK environment.
- Added `BackupArchive.kt` in commit `63b2474`. It creates a streaming ZIP payload with a generated `manifest.json`, mandatory `database/lantern.db` and `settings/settings.json` entries, and optional managed attachment entries.
- The writer accepts stream factories, hashes/sizes every source in a first pass, and streams it into the ZIP in a second pass while rechecking size and SHA-256. A changed source causes export to fail; the caller must discard the incomplete ZIP.
- Enforced the writer allow-list, duplicate-name rejection, managed attachment UUID/extension naming, and limits of 1 MiB manifest, 2 GiB per payload, 4 GiB total payload, and 1,024 attachments.
- Added `BackupArchiveTest.kt` in commit `4c5401d`, then corrected attachment digest selection in `cd2d001`. Tests cover ZIP contents/manifest metadata, attachment naming, duplicate/missing/traversal rejection, source mutation between passes, and caller-owned output stream lifetime.
- Updated `docs/BACKUP_RESTORE_DESIGN.md` to distinguish implemented writer work from outstanding restore functionality.
- These new ZIP writer tests have **not yet been run by the maintainer**. The next local checkpoint is `git pull --ff-only`, followed by `.\gradlew.bat testDebugUnitTest assembleDebug`.
- No live export integration, SQLite snapshot, attachment enumeration, preferences snapshot, ZIP reader/manifest validator, restore staging, recovery journal, SAF flow, or UI exists yet. Do not describe Lantern as having a working full backup/restore feature.
- No production conversation storage behavior or SQLite schema changed. No changes were made to the Python `lantern-kb` repository.

- Follow-up review in commit `c86a60c` moved cumulative uncompressed-size enforcement into the first-pass hashing loop. Oversized multi-entry archives now fail as soon as the running total crosses 4 GiB instead of hashing every remaining source first.


### Backup archive test runner correction — 2026-12-20

- The maintainer's first local run of the ZIP writer tests reported four failures in `BackupArchiveTest`: manifest/payload creation, managed attachment inclusion, source-change detection, and caller-owned output-stream lifetime. The separate compileSdk 36 / AGP 8.7.3 message was a warning, not the test failure.
- Inspection showed `BackupArchive.toJson()` uses Android's `org.json` framework classes. Unlike the existing Robolectric-backed persistence tests, `BackupArchiveTest` was a plain local JVM JUnit test, so Android's mockable framework methods were unavailable and raised runtime exceptions. The source-change assertion consequently observed the setup exception rather than its expected `IllegalStateException`.
- Added `@RunWith(RobolectricTestRunner::class)` to `BackupArchiveTest` in commit `27cd44a5178788761b7250bdbc4ff9a5db49722b`, matching the existing project test convention. Production ZIP writer code was not changed and no assertions were weakened.
- The fix is committed and the test file was re-fetched from the feature branch. **The corrected ZIP tests remain unverified until the maintainer reruns** `testDebugUnitTest assembleDebug`. Do not claim they pass until that run succeeds.


### Backup archive Robolectric correction verified locally — 2026-12-20

- After pulling commits `27cd44a` and `51c0394`, the maintainer reran `.\gradlew.bat testDebugUnitTest assembleDebug` and reported `BUILD SUCCESSFUL in 35s`, with `45 actionable tasks: 3 executed`.
- This confirms the complete current local JVM unit-test task, including the previously failing `BackupArchiveTest` cases under Robolectric, passed on the maintainer's Windows/JDK environment, and the debug APK assembled successfully.
- The AGP 8.7.3 / compileSdk 36 compatibility message remains a warning only; it did not prevent this successful run. Do not conflate it with the earlier test failures or change the plugin solely as part of this backup checkpoint.
- This verifies unit tests and debug APK compilation/package only. No device installation, live SQLite snapshot, archive export, restore, or recovery workflow has been implemented or tested.
- Next engineering gate: design and test a safe SQLite snapshot strategy for the app's supported Android SQLite versions and actual journal mode before wiring live database data into the ZIP writer. Do not copy the live database file blindly or assume WAL is disabled merely because this helper does not explicitly enable it.


### SQLite snapshot Android metadata correction — 2026-12-21

- The maintainer's Windows/Temurin AMD64 run eliminated the earlier Robolectric/Conscrypt native-library failures: 43 of 44 tests passed.
- The remaining `BackupDatabaseSnapshotTest.copiesCommittedRowsSchemaIndexesAndTriggersWithoutChangingLiveDatabase` failure identified that opening the destination through Android's `SQLiteDatabase` creates its internal `android_metadata` table automatically. The schema-copy query then attempted to create that table a second time.
- Updated `BackupDatabaseSnapshot.readSchema()` to exclude `android_metadata`, alongside SQLite's `sqlite_%` internal objects. The destination retains the Android-created metadata table; the snapshot code no longer tries to recreate it.
- Production fix committed as `c7c197a662e7a983ed06a057f684ee1f3b7154bf` on `fix/server-discovery-protocol` and re-fetched from the branch to verify the exclusion is present.
- The maintainer must pull this commit and rerun `testDebugUnitTest assembleDebug`. The snapshot test and full test task remain unverified until that local run succeeds.


## 18. ZIP reader implementation and latest local checkpoint — 2026-12-21

### Maintainer-reported verification

- The maintainer pulled the Android metadata correction and ran `testDebugUnitTest assembleDebug`.
- Reported result: `BUILD SUCCESSFUL in 1m 23s`; `45 actionable tasks: 8 executed`.
- This confirms the SQLite snapshot correction and all tests/build tasks present at that source baseline. It is a local JVM unit-test and debug APK compile/package checkpoint, not a device/runtime test.
- The earlier handover notes describing the SQLite snapshot test as pending are superseded by this successful checkpoint.

### New bounded archive reader

- Added `BackupArchiveReader.kt` as the inverse ZIP boundary to `BackupArchive.write`.
- The reader requires authenticated decryption to have completed first, then extracts only into a caller-created, private, empty staging directory.
- It requires the manifest to be the first ZIP entry; parses and validates the exact version-1 manifest field sets; rejects unknown fields, invalid integer values, unsupported format/schema metadata, duplicate paths, traversal paths, and unapproved entry names.
- It enforces a 1 MiB manifest limit, 2 GiB per payload, 4 GiB total uncompressed payload, at most 1,024 attachments, and a compressed ZIP input ceiling of 4 GiB plus 16 MiB overhead.
- Payload files are streamed in bounded chunks, synced, and checked against the manifest's byte sizes and SHA-256 digests. Unknown, duplicate, missing, directory, oversized, or mismatched entries abort extraction.
- On failure, only files created by the current extraction are best-effort removed. The reader refuses non-empty staging directories and does not close the caller-owned input stream.
- Added `BackupArchiveReaderTest.kt` covering successful extraction, duplicate manifest paths, unknown ZIP entries and cleanup, checksum mismatch and cleanup, traversal rejection, missing payloads, non-empty staging refusal, manifest-first ordering, and input-stream ownership.
- Updated `docs/BACKUP_RESTORE_DESIGN.md` with the reader's limits and verification boundary.
- Commits:
  - `52b11c7` — add bounded ZIP reader.
  - `dfa8ccf` — add ZIP reader tests.
  - Documentation update follows in the branch history.

### Verification boundary and next action

- The reader and its tests have been committed and refetched for static inspection. They have **not** yet been compiled or run by the maintainer. The reported 1m 23s successful build predates these reader commits.
- The reader is not a full restore path. It does not validate SQLite integrity/schema/foreign keys, validate settings against the Lantern preference schema, cross-check database attachment rows against extracted files, or replace live data.
- Do not connect the reader to live restore UI yet. Next work should add isolated staged-database validation and settings/attachment cross-validation, then design the crash-recovery journal and commit protocol. Preserve the existing live database, attachments, and preferences until a complete rollback/recovery protocol is implemented and tested.
- Next local checkpoint after pulling the reader batch:
  ```powershell
  git pull
  ```
  ```powershell
  .\gradlew.bat testDebugUnitTest assembleDebug
  ```
- Report the final Gradle result. If tests fail, provide the final 25–35 lines; do not install the APK for this compile checkpoint.


### ZIP reader follow-up hardening

- Added an explicit regression test for unexpected top-level manifest fields and clarified the traversal test name.
- The reader now drains the remaining ZIP input after `ZipInputStream` reaches the central directory. This ensures the compressed-input ceiling also accounts for central-directory metadata and trailing bytes rather than only bytes consumed while reading payload entries.
- Follow-up commits:
  - `f024a4b` — cover unknown manifest fields.
  - `03a44d2` — count the complete ZIP input against the compressed-size ceiling.
- These follow-ups, like the reader batch, are awaiting the next local `testDebugUnitTest assembleDebug` checkpoint.


### Shared archive validation policy

- The ZIP writer and reader now use the same `BackupArchive.isAllowedPayloadName` function and shared constants for attachment count, per-entry size, total payload size, and manifest size.
- This removes the duplicated attachment-path regular expression and limit values from the reader, preventing the writer and reader allow-lists from drifting independently.
- Commits:
  - `cc8f730` — expose the writer's canonical allow-list and size limits.
  - `48a13b2` — make the reader reuse that policy.
  - `ea0b344` — document the shared policy.
- The final source batch remains uncompiled locally; run the full unit-test/debug-build checkpoint after pulling the latest branch.
