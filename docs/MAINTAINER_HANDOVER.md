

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