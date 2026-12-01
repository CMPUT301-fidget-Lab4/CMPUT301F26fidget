# Co-hosted campsite lotteries

US 02.04.08 lets campsite owners contribute separate campsites to one lottery. The lottery shares a registration window, waitlist, and draw. The host controls the shared settings, and each contributor retains ownership of their campsite.

## Host workflow

1. In **Create Lottery**, select a primary campsite you own and enable **Allow other owners to add campsites**. Choose a future registration opening so co-hosts have time to respond.
2. Open the campsite picker again and select eligible campsites under **Available to invite**. Count the primary campsite, any other campsites you add, and the selected invitations toward the eight-campsite limit.
3. In **Pick Booking Periods**, choose the default stay dates. Co-host booking times are fixed by default. Enable custom booking periods if co-hosts should be able to choose separate dates for their own campsites. Hosts can still configure dates for their own campsites.
4. Create the lottery to send the invitations. Invited campsites join only when their owners accept. Open co-host lotteries can also be found through the **Accepting co-hosts** badge in campsite search.

## Contributor workflow

1. Open **Notifications → Received** to review the registration window, proposed booking times, and booking policy. Choose **Decline** or confirm the dates and accept. With a flexible policy, you can choose another booking period for your own campsite before accepting.
2. For an open co-host opportunity, **Add my campsites** on the campsite details screen also lets you contribute eligible campsites you own directly.
3. Open your own campsite’s details to choose **Edit my booking times** when the policy is flexible, or **Leave co-host lottery** to withdraw your campsite. Both actions are available until registration opens. Custom booking periods must start at or after registration closes, include a full bookable night, and avoid overlapping commitments.

Campsite Details shows the booking times for the selected campsite and the shared registration deadline in Alberta time. The confirmed campsite list locks when registration opens.

## Storage and delivery

- `LotteryRepository` keeps the primary and participating campsite lottery copies, their active flags, and shared `bookingSchedules/{lotteryId}` membership in sync in Firestore transactions. The booking schedule stores the default stay window and any per-campsite overrides.
- Creation saves one `CO_HOST_INVITATION` in `notifications/system/items` per invited campsite. `NotificationRepository` reads it for the inbox and the Android notification channel. Android alerts are delivered while the activity’s listener is running and app and device notification settings allow posting. The inbox item persists and remains available when the owner next opens the app.
- Acceptance records the response and adds the campsite in the same transaction. Decline records the response. Firestore rules enforce the invitation recipient, booking policy, campsite ownership, and registration cutoff. The eight-campsite cap keeps the shared membership checks within the Firestore rules limits. [Firestore rules](../firestore.rules)

## Verification

From `android_files` on Windows, run the JVM suite and the co-host UI tests on a connected Android emulator.

```powershell
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=com.example.myapplication.lottery.CreateLotteryNavigationTest,com.example.myapplication.notification.CoHostInvitationNotificationTest,com.example.myapplication.campsite.CampsiteCoHostingUiTest,com.example.myapplication.campsite.CampsiteSnapshotUiTest'
```

From the repository root, run the co-host membership and invitation tests against the local Firebase emulators.

```text
firebase emulators:exec --only auth,firestore --project demo-lottery-co-hosting "node --test --test-concurrency=1 firebase-tests/lottery-co-hosting.test.mjs firebase-tests/lottery-co-host-invitations.test.mjs"
```

To check the flow manually in a test Firebase environment, use two campsite owner profiles. Invite one owner, accept before registration, verify the campsite-specific times in its details, then withdraw the site. Repeat with fixed dates and confirm that the date editor is unavailable. Use a fresh lottery to confirm that opening registration locks contributions and date changes.

Deploy the checked-in Firestore rules to the target Firebase project before rolling out the feature there. [Firebase configuration](../firebase.json)
