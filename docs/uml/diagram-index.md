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

Start at `app.MainActivity` for startup and lifecycle wiring, then follow `frontEnd.viewcontroller.CampsiteAppNav` to the Compose screens. On disk, `app`, `data`, `features`, and `core` sit under `backEnd`. The diagram groups the declared Kotlin packages and points dashed arrows from each consumer to its supplier.

App and UI operations reach Cloud Firestore through `data.firebase`, which handles queries, snapshot listeners, and transactions. The `features` packages hold models and policies. Some models use Firestore types or annotations directly, and the reservation screen handles a Firestore exception.

The campsite route in `frontEnd.viewcontroller` creates the adapter in `data.geocoding`. The adapter uses Android's geocoder and implements the lookup contract in `features.campsite`. The repository saves the resulting campsite location. Screens share the photo codec in `features.media`, and campsite views use `backEnd.features.qr` to render QR codes.

[SVG preview](rendered/package-diagram.svg) · [Editable PlantUML](02-packages/package-diagram.puml) · [Kotlin source folders](https://github.com/CMPUT301-fidget-Lab4/CMPUT301F26fidget/tree/5370d3ecf1f9cd0b0bed56510f2d7c16caf4eea6/android_files/app/src/main/java/com/example/myapplication)

Related views include [Runtime components](#runtime-components).


## 4. Class diagrams

### Core classes

The package tabs group the main Kotlin models for profiles, campsites, lotteries, and booking. A campsite can hold a location with an address and optional coordinates. The open diamond shows that relationship. See [Runtime components](#runtime-components) for address lookup.

Users and lotteries are linked by waitlist membership. Profiles store joined-lottery IDs, and lotteries hold waitlist IDs and any loaded profiles. A reservation can link to a profile for each of its entrant and owner roles. A draw creates reservation invitations for winners. Confirming a stay checks the booking window and campsite capacity and updates the reservation and schedule together.

Filled diamonds show the stored parts of profiles, lotteries, and schedules. A schedule document is keyed by lottery ID and loads a lightweight lottery with the ID, owner, and participating campsite IDs.

[SVG preview](rendered/system-classes.svg) · [Editable PlantUML](03-class-diagrams/system-classes.puml) · [Feature models](https://github.com/CMPUT301-fidget-Lab4/CMPUT301F26fidget/tree/5370d3ecf1f9cd0b0bed56510f2d7c16caf4eea6/android_files/app/src/main/java/com/example/myapplication/backEnd/features)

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
