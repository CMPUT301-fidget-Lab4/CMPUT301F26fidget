# Firestore notification migration

The app stores notifications and their delivery queue under `notifications`. Firestore uses a category document followed by a subcollection. Actual chat messages continue to live in the `messages` collection.

| Previous collection | New collection |
| --- | --- |
| `notifications` | `notifications/system/items` |
| `lotteryDrawResults` | `notifications/system/pendingDraws` |
| `waitlistNotifications` | `notifications/waitlist/items` |
| `messageNotifications` | `notifications/messages/items` |

## Cutover

1. Coordinate the cutover with app users. Stop old clients from writing and keep clients using the new paths paused until migration finishes. This prevents read receipts or pending draw jobs from changing between copy and verification.
2. Review and deploy `firestore.rules` for the target project. These rules enforce access by notification category and close the legacy paths. Android builds that use the legacy collections need to be upgraded before they can use the new paths.
3. Set `GOOGLE_OAUTH_ACCESS_TOKEN` to a current Google OAuth access token from an account with Firestore IAM read and write permissions. Run the migration without a flag for a dry run. Replace `PROJECT` with the Firebase project ID.

   ```powershell
   node scripts/migrate-notifications.mjs --project PROJECT
   node scripts/migrate-notifications.mjs --project PROJECT --copy
   node scripts/migrate-notifications.mjs --project PROJECT
   ```

4. Check the last run for a matching destination for every old record. The copy keeps document IDs, timestamps, read flags, and other Firestore field values. It leaves existing records with different data for review.
5. When ready to remove the old copies, run the cleanup command. It checks each source and its destination again in a transaction before removing the source. It preserves the category documents.

   ```powershell
   node scripts/migrate-notifications.mjs --project PROJECT --cleanup
   ```

6. Release the updated app so it can read and write the grouped records.

## Local verification

Point `FIRESTORE_EMULATOR_HOST` at `127.0.0.1:8190` and use a `demo-` project ID to run the migration script against a local emulator. The automated test supplies this setting to the script, creates isolated demo records, and verifies that conflicts keep the original documents intact. Run it with the Firestore emulator from the repository root.

```powershell
firebase emulators:exec --project demo-waitlist-notifications --only firestore 'node --test firebase-tests/notification-migration.test.mjs'
```
