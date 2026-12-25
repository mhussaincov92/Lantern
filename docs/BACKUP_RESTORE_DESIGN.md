# Lantern full backup and restore design

> Status: version-1 AES-GCM/PBKDF2 envelope, streaming ZIP writer, strict bounded ZIP reader/extractor, and a transactionally consistent logical SQLite snapshot are implemented with focused tests. The current Android security branch adds credential-at-rest encryption, credential-free JSON transfer, SQLite WAL, and OS backup exclusions. A successful current-head Gradle/CI run and physical-device validation are still required before treating this branch as release-verified. Attachment/settings packaging, staged database/settings validation, crash-recoverable restore, and UI integration remain outstanding.
> Scope: Android repository `mhussaincov92/Lantern`. The current security implementation is isolated on `fix/assistant-security-hardening`, based on `work/android-backend-interop`.
> This document describes the full encrypted archive. It does not change or replace the existing JSON settings import/export format.

## Goals and invariants

A full backup must be a portable, password-protected snapshot of Lantern's durable user data. A restore must not damage the currently installed data unless the complete incoming backup has been authenticated, validated, and is ready to commit.

The archive covers:

- The canonical SQLite conversation database (`lantern.db`), including conversation/message rows, prompt snapshots/references, attachment metadata, and durable app state.
- Every app-private attachment payload referenced by the database, preserving its relative path.
- The recognized Lantern SharedPreferences settings, including saved servers, API keys, server-specific settings, TTS/accessibility preferences, and prompt preset data. Saved API keys are encrypted under the current device's Android Keystore key at rest; a full password-protected archive must decrypt them only inside the authenticated archive writer and re-encrypt them under the destination device's Keystore key during restore.
- A versioned manifest describing the archive format, app/schema compatibility, entry names, byte lengths, and SHA-256 digests.

It does not include cache files, transient camera images, generated APKs, model weights, the Python LanternKB database, or unrelated app-private files.

## Existing compatibility

- Keep the existing JSON settings export/import working. It remains a separate, human-readable settings-transfer format with its existing 10 MiB limit and optional text-only conversation history. It deliberately excludes active and saved-server API credentials; on import, credentials are preserved only when the same server URL already has a key on the receiving device.
- The JSON format does not become the full backup format and must not be silently reinterpreted as one.
- Android cloud-backup and device-transfer rules exclude the `settings.xml` preferences file because it contains server credentials, the SQLite database domain containing conversations, and the app-private `files/attachments/` directory. The manual JSON settings transfer remains available for non-secret preferences and optional text-only history; binary attachments are not included.
- Current prompt presets are stored in SharedPreferences as JSON objects with stable UUID IDs, titles, text, and imported/read-only state. The selected preset is stored by ID; `loadSelectedPromptId` also migrates legacy positional selections. Preserve this representation in the first full-backup version rather than combining backup work with a prompt-storage migration.
- SQLite is the canonical conversation store. Attachment files are app-private under `filesDir/attachments`; database rows carry relative paths, MIME types, sizes, and SHA-256 values. Older rows may contain legacy inline Base64 payloads; those remain inside the database snapshot and must continue to load.
- Settings and SQLite are currently separate persistence resources. Existing JSON restore can report a partial restore if SQLite history import succeeds and the subsequent preferences commit fails. The full archive restore must provide a stronger staged/recovery protocol.

## Container format and cryptography

Use a versioned encrypted envelope around a ZIP payload:

1. The envelope begins with a fixed magic value and explicit format version.
2. It records the KDF identifier, KDF work parameters, a fresh random salt, and a fresh random AES-GCM nonce.
3. The ZIP bytes are encrypted with AES-256-GCM. The header (including version and KDF parameters) is authenticated as associated data.
4. Derive the key from the user-supplied backup password using PBKDF2-HMAC-SHA256 with a versioned, security-reviewed work factor. Never store the password or derived key in preferences, logs, filenames, or the archive.
5. Use a cryptographically secure random generator for every salt and nonce. Never reuse a nonce with a key.
6. Authentication failure, including a wrong password or modified ciphertext/header, must fail closed before restore is attempted.

SHA-256 entry digests and byte counts in the manifest detect missing, truncated, substituted, or corrupted ZIP entries. AES-GCM provides archive authenticity; a plain checksum alone is not an authenticity mechanism.

The KDF work factor and envelope constants must be centralized and versioned, not duplicated as unexplained literals. Password UX must explain that a forgotten password cannot be recovered. Do not silently fall back to an unencrypted archive.

## ZIP contents

Use fixed, allow-listed entry names. The initial layout is:

- `manifest.json`
- `database/lantern.db`
- `attachments/<managed-relative-path>`
- `settings/settings.json`

The manifest lists every payload entry except itself and includes its exact uncompressed byte count and SHA-256 digest. It also identifies the backup format version, database schema version, app version, and creation timestamp.

Do not store absolute paths, SAF URIs, device-specific paths, passwords, or derived keys. Preserve attachment relative paths only after validating them against the exact managed attachment directory convention.


## Implemented ZIP writer boundary

`BackupArchive.write` is the first ZIP layer. It writes a manifest first, followed by the database, settings, and optional attachment payloads. It accepts stream factories rather than byte arrays, so production callers can provide files without loading whole payloads into memory.

- The writer requires exactly one database entry and one settings entry, rejects duplicate names and unknown paths, and accepts attachment paths only when they match the managed UUID filename/extension convention.
- Payload sources are read once to calculate their exact sizes and SHA-256 digests, then streamed into the ZIP in a second pass. The second pass recomputes both values; if a source changes between passes, export fails and the caller must discard the incomplete output.
- The manifest records format version, app version, database schema version, creation timestamp, and every payload's name, byte size, and SHA-256 digest. The manifest does not list itself.
- Current writer limits are 1 MiB for the manifest, 2 GiB per payload entry, 4 GiB total uncompressed payload, and 1,024 attachment entries. These are format implementation limits and must also be enforced by the future reader.
- The writer finishes and flushes the ZIP but does not close the caller-owned output stream, allowing it to be composed with the encrypted-envelope pipeline.
- This is not yet a complete archive workflow. There is no ZIP reader, manifest parser/validator, extraction, SQLite snapshot, attachment enumeration, settings snapshot, SAF flow, or restore path. No live data is currently exported by this class.

## SQLite snapshot implementation

`LanternDatabase` now enables SQLite write-ahead logging (WAL). This allows conversation/history readers to keep a consistent read view while the short response-checkpoint write transactions proceed. WAL does not replace transaction boundaries and is not itself a backup strategy.

`BackupDatabaseSnapshot.create(source, destination)` creates a new independent SQLite database by copying the current schema and rows inside a source `SQLiteDatabase.beginTransaction()` transaction.

- This is a logical SQLite snapshot, not a filesystem copy. It therefore reads the committed database view through SQLite itself and does not depend on whether the device is using rollback journaling or WAL, nor on the device supporting `VACUUM INTO`.
- The source transaction is exclusive for the copy interval, preventing Lantern writes from interleaving between table reads. The snapshot code never writes to the source database.
- It reads user schema objects from `sqlite_master`, creates tables first, copies each row while preserving SQLite NULL/integer/float/text/blob types, then recreates views, indexes, and triggers. It preserves the SQLite user_version.
- Foreign-key enforcement is temporarily disabled only on the new destination while rows are copied; it is re-enabled before validation. The completed snapshot must pass both `PRAGMA integrity_check` and `PRAGMA foreign_key_check`.
- The destination must be a new file inside an existing private staging directory. An existing path is rejected rather than overwritten. An incomplete destination is deleted on failure.
- The Robolectric test covers committed conversation/message/attachment/app-state rows, schema version, a secondary index, a test trigger, SQLite integrity/foreign-key checks, source-data preservation, and refusal to overwrite an existing destination.
- This is intentionally a focused first snapshot boundary. It does not yet enumerate or copy attachment payload files, capture SharedPreferences, coordinate the app-wide backup operation lock, or integrate with the ZIP writer. Those steps must keep attachment files stable for the lifetime of their stream reads.
- The implementation assumes Lantern's current ordinary tables/indexes/views/triggers. Future virtual tables, generated columns, custom collations/functions, or other schema features must receive explicit snapshot support and tests before being introduced.

## Export protocol

1. Refuse to start while generation, attachment writes, or another restore/backup operation is active. The UI must announce why the action is unavailable.
2. Coordinate a quiescent logical SQLite snapshot with `BackupDatabaseSnapshot`. Its source transaction provides a consistent committed view without relying on raw main-file copying or a minimum SQLite engine version. Keep the app-wide backup guard active while attachment payloads are enumerated and streamed; the database snapshot alone does not freeze attachment files.
3. Read the settings and prompt-preset values as one consistent preferences snapshot. Include only recognized Lantern settings and valid server-specific keys; do not dump arbitrary preferences.
4. Enumerate attachment rows from the same database snapshot. For every file-backed attachment, require that the file exists and matches its recorded size and SHA-256 before adding it. Never silently skip missing/corrupt payloads. Legacy inline payloads remain in the database.
5. Stream ZIP entries and their hashes/sizes without loading the entire archive or all attachments into memory.
6. Encrypt the completed ZIP stream using the versioned authenticated envelope and write to the user-selected SAF output stream.
7. Report success only after all output writes and close/finalization succeed. On cancellation or failure, report failure and do not claim a usable backup.

## Restore protocol

1. Refuse to start while generation or another backup/restore operation is active. Explain that the backup password is required.
2. Decrypt and authenticate into a private staging location. A failed GCM authentication must never reach the live-data replacement stage.
3. Enforce strict limits before and during extraction: maximum encrypted input size, entry count, per-entry expanded size, total expanded size, path depth/length, and compression ratio. Reject duplicate names, unknown entries, absolute paths, traversal segments, backslashes where disallowed, symlinks, and entries outside the allow-list. Defend against ZIP bombs and zip-slip.
4. Verify every manifest-listed entry's exact byte count and SHA-256 digest. Reject missing, extra, duplicate, or mismatched entries.
5. Open the staged database independently. Require the expected schema/version or a supported explicit migration path; run `PRAGMA integrity_check` and `PRAGMA foreign_key_check`. Validate attachment metadata paths and verify every referenced file against its recorded size and digest. Reject dangling or unsafe references.
6. Validate the staged settings JSON against the recognized key/type schema before touching live preferences. Ensure prompt preset JSON and selected preset ID are internally consistent; retain stable preset IDs and imported/read-only flags.
7. Prepare a recoverable commit: retain the current database, attachment directory, and preferences snapshot until all replacement steps have succeeded. Use an app-private restore journal/marker so process death between filesystem and preferences operations can be detected and rolled back or safely resumed on next startup.
8. Only after staging and validation succeed, quiesce storage access and commit the database, attachment payloads, and settings as one recoverable operation. Never delete the previous data until the new state is verified and the recovery marker is safely cleared.
9. Reopen storage, reload settings/UI state, and report the exact result. Any failure must restore the previous state or leave a clearly detectable recovery state; never report a successful full restore after a partial commit.

## Credential-storage and plain-JSON hardening update

The settings transfer has now been hardened independently of the unfinished full archive:

- Plain JSON export omits the active API key and recursively redacts key/token/authorization/password/secret fields from saved-server records.
- Import of older JSON backups ignores embedded credentials. A credential already on the receiving device is retained only for the same saved-server URL; credentials are never imported from the file.
- Active and saved-server API keys are encrypted with AES-256-GCM under an Android Keystore key. Legacy plaintext preference values are migrated when read. If encrypted data cannot be authenticated, Lantern clears that key and requires the user to re-enter it rather than sending ciphertext as a credential.
- Android cloud backup and device-to-device transfer exclude the `settings.xml` preferences file containing server credentials. Android Keystore keys are not exported.
- The JSON transfer remains a preferences/history convenience export, not a complete backup. The full AES-GCM/ZIP/SQLite archive is still not wired into the UI and has no crash-recoverable restore coordinator.

## Implementation sequence

1. Add and test the envelope/KDF/authenticated-encryption primitives independently of Android UI. **Implemented and locally verified.**
2. Add a streaming ZIP writer/reader, strict entry policy, manifest, size limits, and digest verification with JVM tests. **Writer and writer tests implemented; reader/restore validation still outstanding.**
3. Implement a safe logical SQLite snapshot and isolated database validation. **Snapshot implementation and focused Robolectric tests added; local test/build verification is pending.** Extend coverage for additional schema/data edge cases before treating it as production-verified.
4. Implement a staged restore coordinator and crash-recovery journal; test injected failures at every commit boundary.
5. Integrate SAF export/import, accessible password entry, progress/status announcements, cancellation, and operation guards in the backup screen.
6. Preserve and regression-test the existing JSON settings/history import/export paths.

## Explicit non-goals

- Do not modify the Python `lantern-kb` repository from this workstream.
- Do not add inbound proxy authentication or change Lantern's server API-key behavior here.
- Do not merge draft PR #1.
- Do not change the existing SQLite schema or migrate prompt presets to SQLite merely to implement the first full backup.


## Bounded ZIP reader/extractor implementation

`BackupArchiveReader.extract` is the matching first reader boundary for the version-1 ZIP writer.

- It must only receive plaintext after `BackupCrypto.decrypt` has returned successfully. GCM decryption can emit provisional bytes before the authentication tag is checked; those bytes must remain in a private temporary file and must never be parsed or extracted before successful authentication.
- The caller must provide a new, private, empty staging directory. The reader refuses a non-empty directory and never overwrites an existing path.
- The manifest must be the first ZIP entry and is limited to 1 MiB. The manifest parser requires the exact version-1 field set, validates integer values without lossy conversion, rejects unknown fields, validates every payload path against the database/settings/managed-UUID-attachment allow-list, rejects duplicate manifest paths, and enforces entry-count, per-entry, and total uncompressed-size limits. The writer and reader now share the same canonical path-allowlist function and size-limit constants to prevent policy drift.
- The complete ZIP input, including central-directory metadata and trailing bytes, is limited to 4 GiB plus a 16 MiB overhead allowance. Payloads are streamed to staging files in bounded chunks, synced, and checked against their declared byte counts and SHA-256 digests. Duplicate, unlisted, missing, directory, oversized, or checksum-mismatched entries fail the extraction.
- If extraction fails after creating payload files, the reader best-effort removes only the files it created. It does not touch pre-existing files or live Lantern data. The caller-owned input stream remains open.
- The reader returns the validated manifest and extracted paths are exactly the fixed allow-listed relative paths. It does not yet inspect SQLite integrity/schema/foreign keys, validate settings JSON against Lantern's preference schema, verify attachment rows against extracted files, or install anything.
- Added Robolectric tests for valid database/settings/attachment extraction, duplicate manifest paths, unknown ZIP entries, checksum mismatch and cleanup, traversal rejection, missing payloads, non-empty staging refusal, manifest ordering, and input-stream ownership.
- These source/tests are committed, but the maintainer has not yet run them locally. Do not describe the ZIP reader test suite as passing until `testDebugUnitTest assembleDebug` succeeds.

This reader is an extraction/validation boundary, **not a complete restore implementation**. The authenticated-decryption staging file must be discarded on any crypto failure, and extracted files must remain isolated until database/settings/attachment cross-validation and a crash-recoverable commit protocol exist.
