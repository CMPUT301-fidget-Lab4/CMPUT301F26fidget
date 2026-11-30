# Fidget campsite reservation system

Fidget is a Kotlin Android app for campsite discovery, lottery waitlists, and reservations. The full campsite catalogue supports name search, availability filters, and a map. Users can also scan a campsite QR code from the dashboard. Lottery winners receive invitations and can choose eligible stay dates. Reservation participants can exchange messages. Campsite owners manage listings, lotteries, and booking windows. Administrators can inspect profiles, active lotteries, and reservations, and moderate feedback.

## Set up and run

1. Open `android_files` in Android Studio. It contains the Gradle wrapper and the single `:app` module.
2. Install Android SDK Platform 37 and configure Gradle to use your local SDK. The application runs on API 26 or higher. The CI configuration specifies JDK 17 for Gradle, and `Test` tasks request a Java 21 toolchain.
3. Build or run the `app` configuration. The Google Services plugin reads `android_files/app/google-services.json`. Normal startup uses the configured Firebase project, which needs anonymous authentication and Firestore access. `AppSetup` reuses or opens an Auth session, then reads the account's optional `profileAuth/{uid}` binding from the server before starting the app. The checked-in `firestore.rules` defines the intended access policy.

From `android_files` in PowerShell, assemble the debug APK and run JVM tests with the wrapper. On macOS or Linux use `./gradlew` in place of `./gradlew.bat`.

```powershell
./gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

## Test

JVM tests in `app/src/test` cover feature rules, mapping and repository transactions. Instrumented tests in `app/src/androidTest` cover startup, Android adapters, and Compose screens. Start an Android emulator or connect a device before running the instrumented suite. CI uses an API 34 emulator.

```powershell
./gradlew.bat :app:connectedDebugAndroidTest
```

The notification rules tests use Node.js and the Firebase CLI. From the repository root, start the local Auth and Firestore emulators with the demo project used by the tests. The checked-in configuration assigns Auth port `9109` and Firestore port `8190`.

```powershell
firebase emulators:exec --project demo-waitlist-notifications --only auth,firestore 'node --test firebase-tests/message-notifications.test.mjs firebase-tests/waitlist-notifications.test.mjs'
```

For the opt-in Android startup and notification integration tests, leave the same Firebase emulators running and pass `localWaitlistFirebase=true` as an instrumentation runner argument. The tests default to `10.0.2.2` to reach the host from a standard Android emulator. The campsite feedback integration tests use the separate `firebaseEmulatorHost` argument. See the [notification migration guide](scripts/notification-migration.md#local-verification) for the migration test.

## Code layout and data flow

| Path | Responsibility |
| --- | --- |
| `android_files/app/src/main/java/com/example/myapplication/backEnd/app` | Launcher, Firebase session setup, repository construction, and foreground jobs |
| `android_files/app/src/main/java/com/example/myapplication/backEnd/data` | Firestore repositories and Android geocoding adapter |
| `android_files/app/src/main/java/com/example/myapplication/backEnd/features` | Domain models, policies, and feature helpers for booking, feedback, media, notifications, and other app features |
| `android_files/app/src/main/java/com/example/myapplication/backEnd/core` | Shared Alberta time handling |
| `android_files/app/src/main/java/com/example/myapplication/frontEnd` | Compose screens, navigation and controllers, themes, and adaptive layout |
| `firebase-tests`, `firestore.rules`, `firebase.json` | Local Firebase rules and migration tests, checked-in rules, and emulator configuration |

The source folders under `backEnd` declare `com.example.myapplication.app`, `.data`, `.features`, and `.core` packages and their subpackages. The Gradle build file and version catalogue define Kotlin, Compose, AndroidX Navigation, Firebase Auth and Firestore, and ZXing dependencies. [App build](android_files/app/build.gradle.kts) · [Version catalogue](android_files/gradle/libs.versions.toml)

`MainActivity` delegates startup and repository lifecycle to `AppSetup`, then observes `UserRepository.userSnapshots` and passes the current profile and dependencies into `CampsiteApp`. Repositories expose state from Firestore snapshots, and Compose screens or feature controllers turn user actions into repository calls. Business rules such as booking availability are checked against persisted state during transactions. `LotteryNotificationViewModel` retains the notification repository across activity recreation. Foreground jobs watch for due draws, process pending results, and observe the current profile's inbox. [MainActivity.kt](android_files/app/src/main/java/com/example/myapplication/backEnd/app/MainActivity.kt)

## Navigation

`CampsiteApp` creates a Navigation Compose controller and owns the graph. It starts with `HomeScreen`, which directs an existing profile to the dashboard and offers sign-up when the profile lookup finds no account. The dashboard connects to feature routes. The campsite catalogue and ownership views share `CampsiteRoute`, whose details, edit, and register screens use local state. QR scanning opens details directly, and an eligible reservation provides a separate route to campsite feedback. Lottery creation also uses local stages. The graph handles reservation categories, notifications, conversations, and administrative destinations. [CampsiteAppNav.kt](android_files/app/src/main/java/com/example/myapplication/frontEnd/viewcontroller/CampsiteAppNav.kt)

The lottery and notification refactor notes describe the earlier design change. The Firestore migration guide records the current collection paths. [Refactor notes](team-docs/lottery-notification-refactor.md) · [Firestore migration guide](scripts/notification-migration.md)

## Source credits and AI assistance

- The Android geocoder adapts Scott Johnson's July 22, 2020 Stack Overflow answer under CC BY-SA 4.0. The adapter describes the changes made for Kotlin and the Android listener API. [Stack Overflow answer](https://stackoverflow.com/a/63030701) · [License](https://creativecommons.org/licenses/by-sa/4.0/) · [Geocoder adapter](android_files/app/src/main/java/com/example/myapplication/backEnd/data/geocoding/AndroidAddressGeocoder.kt)
- QR encoding uses ZXing Core 3.5.3 by the ZXing contributors, released January 31, 2024. Scanning uses ZXing Android Embedded 4.3.0 by JourneyApps and the ZXing authors, released October 25, 2021. Both use the Apache License 2.0. [ZXing Core](https://github.com/zxing/zxing/releases/tag/zxing-3.5.3) · [ZXing Android Embedded](https://github.com/journeyapps/zxing-android-embedded/releases/tag/v4.3.0) · [License](https://www.apache.org/licenses/LICENSE-2.0)
- Gradle generated the project's wrapper scripts. The scripts credit their original authors and carry a 2015 copyright notice and an Apache License 2.0 notice. [Gradle Wrapper](https://docs.gradle.org/current/userguide/gradle_wrapper.html) · [POSIX script](android_files/gradlew) · [Windows script](android_files/gradlew.bat)
- The campsite map displays OpenStreetMap tiles and credits OpenStreetMap contributors in the app. OpenStreetMap data is available under the Open Database License. [OpenStreetMap credits and license](https://www.openstreetmap.org/copyright)

Claude (Anthropic) assisted in November 2026 with extracting the geocoding interface and Android adapter, moving geocoding out of the campsite location model, removing the campsite model's Compose dependency, updating model tests, and implementing and testing campsite QR features. [Claude](https://www.anthropic.com/claude) · [Campsite model tests](android_files/app/src/test/java/com/example/myapplication/campsite/CampsiteTest.kt) · [QR tests](android_files/app/src/test/java/com/example/myapplication/campsite/CampsiteQrLinkTest.kt)

OpenAI Codex assisted with Firebase session setup, repository lifecycle management and notification delivery. It generated most of the campsite search and map implementation and its JVM and UI tests. For this documentation update, it helped draft the attribution and check source links, release dates and licenses. [Codex](https://openai.com/codex/) · [App setup](android_files/app/src/main/java/com/example/myapplication/backEnd/app/AppSetup.kt) · [Search implementation](android_files/app/src/main/java/com/example/myapplication/frontEnd/screens/CampsiteViews/CampsiteSearch.kt) · [Search JVM tests](android_files/app/src/test/java/com/example/myapplication/campsite/CampsiteSearchTest.kt) · [Search UI tests](android_files/app/src/androidTest/java/com/example/myapplication/campsite/CampsiteSearchUiTest.kt)

The KDoc audit recorded passing JVM tests and successful debug app and instrumentation APK builds. A Kotlin parser check also confirmed that the documentation edits preserved all executable code. The full Android test run stopped after a test process crash, and a focused Android run recorded one failure. Separate team review of the AI-assisted work remains unconfirmed in the available records.
