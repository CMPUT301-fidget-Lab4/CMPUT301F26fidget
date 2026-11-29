# Diagram index

Open an SVG at full size to inspect labels and relationships. PlantUML links open editable diagram sources. Implementation links point to the reviewed revisions on GitHub.

## 1. System overview

### User goals

Follow solid lines from an interaction role to an app goal. Campsite and lottery management distinguish the two roles and their ownership rules.

[SVG preview](rendered/system-overview.svg) · [Editable PlantUML](01-overview/system-overview.puml) · [Role-based navigation](https://github.com/CMPUT301-fidget-Lab4/CMPUT301F26fidget/blob/8282a622293c2a0fa6c2526630fd3599bfd488f5/android_files/app/src/main/java/com/example/myapplication/frontEnd/screens/MainViews/MainScreen.kt)

Related views include [Runtime components](#runtime-components), [Core classes](#core-classes).


## 2. Architecture overview

### Runtime components

`MainActivity` wires Compose to the Firestore repositories and runs the due-draw check, result delivery, and inbox observation while the activity is started. The campsite forms use `AddressGeocoder` for address lookup, and `AndroidAddressGeocoder` calls Android’s `Geocoder`. `CampsiteRepository` refreshes the campsite views when lottery or booking schedule data changes.

[SVG preview](rendered/architecture.svg) · [Editable PlantUML](01-overview/architecture.puml) · [MainActivity wiring](https://github.com/CMPUT301-fidget-Lab4/CMPUT301F26fidget/blob/4e10dd896a791b8115334c9b9ea3ebdb34ee0759/android_files/app/src/main/java/com/example/myapplication/app/MainActivity.kt#L67-L139) · [Android geocoder](https://github.com/CMPUT301-fidget-Lab4/CMPUT301F26fidget/blob/4e10dd896a791b8115334c9b9ea3ebdb34ee0759/android_files/app/src/main/java/com/example/myapplication/data/geocoding/AndroidAddressGeocoder.kt#L18-L104)

Related views include [Source packages](#source-packages).


## 3. Packages

### Source packages

Start at `app.MainActivity` for startup and lifecycle wiring, then open `frontEnd.viewcontroller.CampsiteAppNav` to find the Compose screens. Nested tabs show Kotlin namespaces. Follow dashed arrows from the package that uses a dependency to the package that supplies it.

App and UI operations reach Cloud Firestore through the repositories in `data.firebase`. Look there for queries, snapshot listeners and transactions, and in `features` for models and policies. Some models use SDK types or annotations directly, and the reservation screen handles a Firestore SDK exception.

The campsite forms supply context to `data.geocoding.AndroidAddressGeocoder`, which uses the Android application context and implements the lookup contract in `features.campsite`. This replaces the former dependency from `features` to `app`. `features.campsite` also holds `CampsiteLocation`, whose address and coordinates are persisted by `CampsiteRepository`.

[SVG preview](rendered/package-diagram.svg) · [Editable PlantUML](02-packages/package-diagram.puml) · [Kotlin packages](https://github.com/CMPUT301-fidget-Lab4/CMPUT301F26fidget/tree/4e10dd896a791b8115334c9b9ea3ebdb34ee0759/android_files/app/src/main/java/com/example/myapplication)

Related views include [Runtime components](#runtime-components).


## 4. Class diagrams

### Core classes

This diagram shows how the app’s main features fit together. Entrants join campsite lotteries, winners receive reservation invitations, and booking schedules define available dates and hold confirmed stays. A campsite can have a location that holds a street address and an optional coordinate point. See [Runtime components](#runtime-components) for how the campsite forms look up coordinates.

[SVG preview](rendered/system-classes.svg) · [Editable PlantUML](03-class-diagrams/system-classes.puml) · [Feature models](https://github.com/CMPUT301-fidget-Lab4/CMPUT301F26fidget/tree/4e10dd896a791b8115334c9b9ea3ebdb34ee0759/android_files/app/src/main/java/com/example/myapplication/features)

Related views include [Lottery and booking model](#lottery-and-booking-model).

#### Repository architecture

See how the app’s eight repositories load, save, and observe the models from Core classes. The diagram shows which repositories hold references to or call one another and which Cloud Firestore collections each one uses.

To understand what the core domain classes represent and how they relate, see the [Core classes diagram](rendered/system-classes.svg).

[SVG preview](rendered/repository-architecture-uml.svg)

### Lottery and booking model

Read the registration window, schedule and reservation as distinct model objects. Consult the association labels for direct and ID-backed links.

[SVG preview](rendered/lottery-booking.svg) · [Editable PlantUML](03-class-diagrams/subsystems/lottery-booking.puml) · [Lottery models](https://github.com/CMPUT301-fidget-Lab4/CMPUT301F26fidget/tree/8282a622293c2a0fa6c2526630fd3599bfd488f5/android_files/app/src/main/java/com/example/myapplication/features/lottery) · [Booking models](https://github.com/CMPUT301-fidget-Lab4/CMPUT301F26fidget/tree/8282a622293c2a0fa6c2526630fd3599bfd488f5/android_files/app/src/main/java/com/example/myapplication/features/booking)

#### Create a lottery listing

Follow a campsite owner or admin through the **Create Lottery** and **Pick Booking Periods** screens. `CreateLotteryFlow` connects the two screens, and `CreateLotteryController` saves the listing through `LotteryRepository` and Firestore.

[SVG preview](rendered/save-lottery-listing.svg) · [Editable PlantUML](04-sequence-diagrams/save-lottery-listing.puml) · [CreateLotteryFlow](https://github.com/CMPUT301-fidget-Lab4/CMPUT301F26fidget/blob/8282a622293c2a0fa6c2526630fd3599bfd488f5/android_files/app/src/main/java/com/example/myapplication/frontEnd/viewcontroller/CreateLotteryFlow.kt) · [Creation transaction](https://github.com/CMPUT301-fidget-Lab4/CMPUT301F26fidget/blob/8282a622293c2a0fa6c2526630fd3599bfd488f5/android_files/app/src/main/java/com/example/myapplication/data/firebase/LotteryRepository.kt#L622-L736)

#### Lottery UI, controller and Firestore wiring

See where the UI and controller use the shared `LotteryRepository`. The repository writes to Cloud Firestore. Its snapshot listener refreshes the lottery map that Compose reads and notifies `CampsiteRepository` to rebuild each campsite’s lottery list.

[SVG preview](rendered/lottery-feature-wiring.svg) · [Editable PlantUML](03-class-diagrams/subsystems/lottery-feature-wiring.puml) · [CreateLotteryController](https://github.com/CMPUT301-fidget-Lab4/CMPUT301F26fidget/blob/8282a622293c2a0fa6c2526630fd3599bfd488f5/android_files/app/src/main/java/com/example/myapplication/frontEnd/viewcontroller/CreateLotteryController.kt#L17-L40) · [Lottery repository and listener](https://github.com/CMPUT301-fidget-Lab4/CMPUT301F26fidget/blob/8282a622293c2a0fa6c2526630fd3599bfd488f5/android_files/app/src/main/java/com/example/myapplication/data/firebase/LotteryRepository.kt#L67-L135)

Related views include [Core classes](#core-classes) and [Lottery and booking repositories](#lottery-and-booking-repositories).

### Lottery and booking repositories

Trace lottery and booking operations from their repository methods through Firestore writes to the listeners that refresh local state.

[SVG preview](rendered/lottery-booking-propagation.svg) · [Editable PlantUML](03-class-diagrams/subsystems/lottery-booking-propagation.puml)

Related views include [Repository classes](rendered/booking-repositories.svg) and [Lottery and booking model](#lottery-and-booking-model).

### Waitlist and user profile updates

Follow a waitlist join or leave through the lottery and user documents, the two snapshot listeners, and the profile lookup that resolves waitlist entrant IDs.

[SVG preview](rendered/lottery-user-waitlist.svg) · [Editable PlantUML](03-class-diagrams/subsystems/lottery-user-waitlist.puml)
