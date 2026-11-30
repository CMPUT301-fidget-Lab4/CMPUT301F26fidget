# Diagram index

Open an SVG at full size to inspect labels and relationships.

## 1. System overview

### User goals

Follow solid lines from an interaction role to an app goal. Entrants can manage a profile image. Entrants and administrators can join and leave waitlists. Campsite owner and administrator actions follow the ownership and role checks in the relevant workflow.

[SVG preview](rendered/system-overview.svg)

Related views include [Runtime components](#runtime-components), [Core classes](#core-classes).


## 2. Architecture overview

### Runtime components

`MainActivity` assembles the Firestore repositories and installs `CampsiteApp` with Compose `setContent`. While the activity is at least `STARTED`, it checks for due draws, consumes pending draw results, observes the current profile’s inbox, and refreshes lottery references when profiles change. The activity closes the campsite and user subscriptions at destruction. `LotteryNotificationViewModel` retains `NotificationRepository` across configuration changes.

Due checks wake on observed changes or the next registration deadline. The draw transaction rechecks persisted lottery and campsite data and commits winners, invitations, and any pending result record. Separate notification transactions consume that record in batches and create inbox items. Compose observes the inbox state, and eligible unread items can also trigger a local Android alert through the callback supplied by the activity.

Campsite forms send drafts to `CampsiteFlow`. `CampsiteRoute` takes the Compose context and supplies an `AndroidAddressGeocoder` to `CampsiteController`. The controller validates input, looks up new or changed addresses through `AddressGeocoder`, and awaits the repository write. `CampsiteRepository` combines campsite snapshots, the shared lottery index, and its booking schedule catalog into observable campsite views.

`MainActivity` passes the profile update callback into `CampsiteApp`. The entrant profile and campsite photo controls use the shared `PhotoCodec`. The profile screen stages the image alongside the profile edits and saves through `UserRepository`.

[SVG preview](rendered/architecture.svg)

Related views include [Source packages](#source-packages), [Foreground draw sequence](rendered/draw-lottery.svg), and [Lottery and booking repositories](#lottery-and-booking-repositories).


## 3. Packages

### Source packages

Start at `app.MainActivity` for startup and lifecycle wiring, then follow `frontEnd.viewcontroller.CampsiteAppNav` to the Compose screens. On disk, `app`, `data`, `features`, and `core` sit under `backEnd`. The diagram groups the declared Kotlin packages and points dashed arrows from each consumer to its supplier.

App and UI operations reach Cloud Firestore through `data.firebase`, which handles queries, snapshot listeners, and transactions. The `features` packages hold models and policies. Some models use Firestore types or annotations directly, and the reservation screen handles a Firestore exception.

The campsite route in `frontEnd.viewcontroller` creates the adapter in `data.geocoding`. The adapter uses Android's geocoder and implements the lookup contract in `features.campsite`. The repository saves the resulting campsite location. Screens share the photo codec in `features.media`, and campsite views use `backEnd.features.qr` to render QR codes.

[SVG preview](rendered/package-diagram.svg)

Related views include [Runtime components](#runtime-components).


## 4. Class diagrams

### Core classes

The package tabs group the Kotlin models for profiles, campsites, lotteries, booking, messaging, and feedback. The open diamond links a campsite to its optional location, which holds an address and optional coordinates. See also [Runtime components](#runtime-components).

Users and lotteries are linked by waitlist membership. Profiles store joined-lottery IDs, and lotteries hold waitlist IDs and any loaded profiles. A reservation can link to a profile for each of its entrant and owner roles. A draw creates reservation invitations for winners. Confirming a stay checks the booking window and campsite capacity and updates the reservation and schedule together.

Filled diamonds show parts owned by a parent model. A booking schedule uses the lottery ID and a lightweight lottery with the ID, owner, and participating campsite IDs.

A reservation conversation groups `Message` records by `reservationId`. Each message carries the sender, recipient, and lottery IDs, plus the campsite ID if one was selected when the message was sent. `Reservation.lastMessageId` points to the latest message.

Once a reserved stay at the campsite has started, an entrant can give a rating of 1 to 5 stars and add an optional written review. Each entrant can have at most one of each per campsite. A review owns its replies, keyed by the campsite owner’s or admin’s profile ID.

`CampsiteQrLink` encodes `Campsite.name` in the QR payload. `CampsiteScanResult.Found` carries that name so the app can open the campsite listing.

[SVG preview](rendered/system-classes.svg)

Related views include [Lottery and booking model](#lottery-and-booking-model).

#### Repository architecture

See how the app’s eight repositories load, save, and observe the models from Core classes. The diagram shows which repositories hold references to or call one another and which Cloud Firestore collections each one uses.

The refreshed diagram records application revision `b9e406e`.

To understand what the core domain classes represent and how they relate, see the [Core classes diagram](rendered/system-classes.svg).

[SVG preview](rendered/repository-architecture-uml.svg)

### Lottery and booking model

The registration window governs entry to the lottery. The booking schedule defines shared or per-campsite stay windows and holds confirmed bookings. Invitations begin in `INVITED` and gain a site and dates on confirmation. See the model for status, role IDs, and schedule references.

[SVG preview](rendered/lottery-booking.svg)

Related views include [Confirm a reservation](rendered/confirm-reservation.svg) and [Edit booking periods](rendered/update-booking-periods.svg).

#### Create a lottery listing

Follow a campsite owner or admin through the **Create Lottery** and **Pick Booking Periods** screens. `CreateLotteryFlow` connects the two screens, and `CreateLotteryController` saves the listing through `LotteryRepository` and Firestore.

[SVG preview](rendered/save-lottery-listing.svg)

#### Lottery UI, controller and Firestore wiring

The Compose graph delegates creation, information, editing and waitlist views to route functions. The shared `LotteryRepository` runs transactions and observes the lottery collection group. Its snapshots refresh the index that Compose reads and prompt `CampsiteRepository` to rebuild the lottery lists on loaded campsites.

[SVG preview](rendered/lottery-feature-wiring.svg)

Related views include [Core classes](#core-classes) and [Lottery and booking repositories](#lottery-and-booking-repositories).

### Lottery and booking repositories

Trace lottery and booking operations from their repository methods through Firestore writes to the listeners that refresh local state.

[SVG preview](rendered/lottery-booking-propagation.svg)

Related views include [Repository classes](rendered/booking-repositories.svg) and [Lottery and booking model](#lottery-and-booking-model).

### Waitlist and user profile updates

Follow a waitlist join or leave through the lottery and user documents, the two snapshot listeners, and the profile lookup that resolves waitlist entrant IDs.

[SVG preview](rendered/lottery-user-waitlist.svg)

Related views include [Join a waitlist](rendered/join-waitlist.svg).

### Profiles and account state

The class view traces profile indexing, campsite ownership, and the profile editor. [SVG preview](rendered/profiles.svg)

### Messaging and lottery notifications

The class view connects reservation messages and their participants to the earlier lottery notification implementation. [SVG preview](rendered/messaging-notifications.svg)

### Campsite feedback

The class view traces ratings, reviews, and feedback eligibility. [SVG preview](rendered/feedback.svg)

## 5. UI Navigation & Screen Flow

The master follows Firebase startup from the Android launcher into `CampsiteApp` and its 25 Compose route patterns. It includes QR scans, campsite feedback, administration, and notifications. [Full size SVG](rendered/ui-navigation.svg)

[![Master navigation diagram from Firebase startup to the app's screen routes](rendered/ui-navigation.svg)](rendered/ui-navigation.svg)

### Feature flows

These three feature diagrams show the detailed screen states, access checks, and return paths reviewed at `93a2538`.

| View | Diagram files |
| --- | --- |
| Entry, profiles, and notifications | [SVG preview](rendered/profile-notification-navigation.svg) |
| Campsites and lotteries | [SVG preview](rendered/campsite-lottery-navigation.svg) |
| Reservations and messages | [SVG preview](rendered/reservation-messaging-navigation.svg) |
