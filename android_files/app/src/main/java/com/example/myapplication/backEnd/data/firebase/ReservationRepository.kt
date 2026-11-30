package com.example.myapplication.data.firebase

import com.example.myapplication.features.booking.BookingSchedule
import com.example.myapplication.features.booking.Reservation
import com.example.myapplication.features.booking.ReservationStatus
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.notification.AppNotification
import com.example.myapplication.features.notification.buildReservationCancellation
import com.example.myapplication.features.notification.buildReservationConfirmation
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Firebase
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.Filter
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Transaction
import com.google.firebase.firestore.firestore
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/**
 * Reads reservations and applies guarded state changes to the current Firestore records.
 *
 * Booking, rescheduling, cancelling, and rejecting a confirmed stay update its schedule in
 * the same transaction. Booking and rescheduling read the current campsite capacity and
 * discover other schedules that also contain that campsite.
 *
 * @param scheduleRepository Resolves the schedule document for each reservation's lottery.
 * @param db Firestore used for reservations and their related records.
 * @param notificationSender Optional override for confirmation and cancellation delivery.
 * @param sessionProfileId Active profile ID used to authorize administrative rescheduling.
 */
class ReservationRepository(
    private val scheduleRepository: BookingScheduleRepository = BookingScheduleRepository(),
    private val db: FirebaseFirestore = Firebase.firestore,
    notificationSender: NotificationRepository? = null,
    private val sessionProfileId: String? = null
) {

    private val reservationRef = db.collection("reservations")

    // Only initialize the notification repository when there is a notification to send.
    private val notificationRepository by lazy { notificationSender ?: NotificationRepository(db) }

    /** A notification failure must not change the result of a committed reservation. */
    private fun notifyEntrant(notification: AppNotification) {
        runCatching { notificationRepository.send(notification) }
    }

    // ---------------------------------------------------------------
    // Reading
    // ---------------------------------------------------------------

    /**
     * Keeps the reservation for a conversation current, including changes to its campsite.
     *
     * @param reservationId The conversation's reservation document ID.
     * @param onChange Receives the reservation or `null` for an invalid ID, missing record, or read failure.
     * @return The registration used to remove the listener.
     */
    internal fun listenToReservation(reservationId: String, onChange: (Reservation?) -> Unit): ListenerRegistration {
        if (!isDocumentId(reservationId)) {
            onChange(null)
            return ListenerRegistration {}
        }
        return listen(
            reservationRef.whereEqualTo(FieldPath.documentId(), reservationId),
            onError = { onChange(null) },
            onCacheStatus = {}
        ) { onChange(it.singleOrNull()) }
    }

    /**
     * Listens to every reservation for one entrant.
     *
     * @param entrantId The entrant's device ID.
     * @param onError Receives read or document parsing errors.
     * @param onCacheStatus True for cached results; false after server confirmation.
     * @param onChange Receives the current list, newest first.
     * @return Call remove() on this to stop listening.
     */
    fun listenForEntrant(
        entrantId: String,
        onError: (Exception) -> Unit = {},
        onCacheStatus: (Boolean) -> Unit = {},
        onChange: (List<Reservation>) -> Unit
    ): ListenerRegistration =
        listen(reservationRef.whereEqualTo("entrantId", entrantId), onError, onCacheStatus, onChange)

    /**
     * Listens to an owner's hosted reservations and reservations they entered personally.
     *
     * @param ownerId The owner's device ID.
     * @param onError Receives read or document parsing errors.
     * @param onCacheStatus True for cached results; false after server confirmation.
     * @param onChange Receives the current list, newest first.
     * @return Call remove() on this to stop listening.
     */
    fun listenForOwner(
        ownerId: String,
        onError: (Exception) -> Unit = {},
        onCacheStatus: (Boolean) -> Unit = {},
        onChange: (List<Reservation>) -> Unit
    ): ListenerRegistration = listen(
        reservationRef.where(Filter.or(Filter.equalTo("ownerId", ownerId), Filter.equalTo("entrantId", ownerId))),
        onError, onCacheStatus, onChange
    )


    /** Observes all reservations for administration. Firestore rules determine whether the query can run. */
    fun listenForAdmin(
        onError: (Exception) -> Unit = {},
        onCacheStatus: (Boolean) -> Unit = {},
        onChange: (List<Reservation>) -> Unit
    ): ListenerRegistration = listen(reservationRef, onError, onCacheStatus, onChange)

    // ---------------------------------------------------------------
    // Entrant actions
    // ---------------------------------------------------------------

    /**
     * Entrant accepts their invitation by picking a campsite and dates.
     *
     * @param reservation An INVITED or entrant-CANCELLED reservation.
     * @param campsiteId The campsite they picked.
     * @param start Start of their stay.
     * @param end End of their stay.
     * @param occupancy Capacity shown by the caller, retained for API compatibility.
     * The live campsite capacity read inside the transaction controls the booking.
     * @param onResult `true` after the reservation commits, or `false` for a rejected or failed booking.
     */
    @Suppress("UNUSED_PARAMETER")
    fun reserve(
        reservation: Reservation,
        campsiteId: String,
        start: LocalDateTime,
        end: LocalDateTime,
        occupancy: Int,
        onResult: (Boolean) -> Unit
    ) {
        var address = ""
        update(reservation.id, onResult, onSaved = { saved ->
            notifyEntrant(
                buildReservationConfirmation(
                    entrantId = saved.entrantId,
                    lotteryId = saved.lotteryId,
                    campsiteName = saved.campsiteId,
                    checkIn = saved.bookingStartDate,
                    checkOut = saved.bookingEndDate,
                    address = address
                )
            )
        }) { tx, current ->
            if (!current.canChooseDates() || !end.isAfter(start)) return@update false
            val campsite = readCampsite(tx, campsiteId) ?: return@update false
            val currentOccupancy = campsite.bookingOccupancy() ?: return@update false
            address = campsite.getString("location.address").orEmpty()
            updateBooking(tx, current) { schedule ->
                val otherBookings = readOtherBookings(tx, campsiteId, current.lotteryId)
                current.reserve(schedule, campsiteId, start, end, currentOccupancy, otherBookings = otherBookings)
            }
        }
    }

    /**
     * Moves a confirmed stay within the same campsite. The transaction verifies the session's
     * admin role, the selected reservation's original dates, and capacity on the new dates.
     * An administrator can choose dates outside the original lottery window.
     *
     * @return Task that returns `true` after committing. A missing reservation or invalid ID
     * returns `false`, while a stale edit, permissions failure, or unavailable stay fails the task.
     */
    fun reschedule(
        reservation: Reservation,
        start: LocalDateTime,
        end: LocalDateTime
    ): Task<Boolean> = updateTask(reservation.id) { tx, current ->
        val actorId = checkNotNull(sessionProfileId?.takeIf(::isDocumentId)) { "Sign in as an admin to edit a reservation." }
        check(end.isAfter(start)) { "Check-out must be after check-in." }
        check(current.status == ReservationStatus.RESERVED && current.lotteryId == reservation.lotteryId &&
            current.entrantId == reservation.entrantId && current.campsiteId == reservation.campsiteId &&
            current.bookingStart == reservation.bookingStart && current.bookingEnd == reservation.bookingEnd
        ) { "This reservation changed. Close the editor and reopen it to see the latest times." }
        val actor = tx.get(db.collection("users").document(actorId))
        check(actor.getString("userType")?.trim()?.equals("admin", ignoreCase = true) == true) {
            "Only an admin can change a confirmed reservation."
        }
        val occupancy = checkNotNull(readCampsite(tx, current.campsiteId)?.bookingOccupancy()) {
            "The campsite or its capacity could not be loaded."
        }
        val saved = updateBooking(tx, current) { schedule ->
            val otherBookings = readOtherBookings(tx, current.campsiteId, current.lotteryId)
            current.reschedule(schedule, start, end, occupancy, otherBookings)
        }
        check(saved) { "The campsite is full for those dates or this stay could not be found in its booking schedule." }
        true
    }

    /**
     * Entrant says no to their invitation.
     */
    fun decline(
        reservation: Reservation,
        onResult: (Boolean) -> Unit
    ) = update(reservation.id, onResult) { _, current ->
        current.decline()
    }

    /** Cancels a confirmed stay before check-in, releases its booked dates, and queues a notice after commit. */
    fun cancel(
        reservation: Reservation,
        onResult: (Boolean) -> Unit
    ) = update(reservation.id, onResult, onSaved = { saved ->
        notifyEntrant(
            buildReservationCancellation(
                entrantId = saved.entrantId,
                lotteryId = saved.lotteryId,
                campsiteName = saved.campsiteId,
                checkIn = saved.bookingStartDate,
                checkOut = saved.bookingEndDate
            )
        )
    }) { tx, current ->
        current.status == ReservationStatus.RESERVED &&
            updateBooking(tx, current) { schedule -> current.cancel(schedule) }
    }


    // ---------------------------------------------------------------
    // Owner actions
    // ---------------------------------------------------------------

    /**
     * Owner rejects an invitation or reservation.
     */
    fun reject(
        reservation: Reservation,
        onResult: (Boolean) -> Unit
    ) = update(reservation.id, onResult) { tx, current ->
        if (current.status == ReservationStatus.RESERVED) {
            updateBooking(tx, current) { schedule -> current.reject(schedule) }
        } else {
            current.reject()
        }
    }

    /** Owner/admin restores an invitation without reclaiming its old booking dates. */
    fun unreject(
        reservation: Reservation,
        onResult: (Boolean) -> Unit
    ) = update(reservation.id, onResult) { _, current ->
        current.unreject()
    }


    // ---------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------

    /** Applies a change to the persisted reservation and writes it only if the action succeeds. */
    private fun update(
        reservationId: String,
        onResult: (Boolean) -> Unit,
        onSaved: (Reservation) -> Unit = {},
        action: (Transaction, Reservation) -> Boolean
    ) {
        if (!isDocumentId(reservationId)) {
            onResult(false)
            return
        }

        var savedReservation: Reservation? = null
        updateTask(reservationId) { tx, current ->
            if (!action(tx, current)) return@updateTask false
            savedReservation = current
            true
        }.addOnSuccessListener { saved ->
            // TODO(notifications): Send owner notifications for reservations, cancellations, and declines.
            // TODO(notifications): Notify the entrant and owner after rejection or reinstatement.
            // Dispatch only after a successful commit, never from inside the transaction.
            if (saved) savedReservation?.let(onSaved)
            onResult(saved)
        }.addOnFailureListener { onResult(false) }
    }

    /** Reads the current reservation inside a transaction and persists it only when the supplied action succeeds. */
    private fun updateTask(
        reservationId: String,
        action: (Transaction, Reservation) -> Boolean
    ): Task<Boolean> {
        if (!isDocumentId(reservationId)) {
            return Tasks.forResult(false)
        }

        val reservationDoc = reservationRef.document(reservationId)

        return db.runTransaction { tx ->
            val current = tx.get(reservationDoc)
                .toObject(Reservation::class.java)
                ?.apply { id = reservationDoc.id }
                ?: return@runTransaction false

            if (!action(tx, current)) return@runTransaction false
            tx.set(reservationDoc, current)
            true
        }
    }

    /** Reads the schedule named by the persisted reservation and stages its write on success. */
    private fun updateBooking(
        tx: Transaction,
        reservation: Reservation,
        change: (BookingSchedule<Lottery>) -> Boolean
    ): Boolean {
        if (!isDocumentId(reservation.lotteryId)) return false
        val scheduleDoc = scheduleRepository.scheduleDoc(reservation.lotteryId)
        val snapshot = tx.get(scheduleDoc)
        val schedule = BookingScheduleRepository.fromSnapshot(snapshot) ?: return false
        if (schedule.registration.id != reservation.lotteryId || !change(schedule)) return false
        val fields = BookingScheduleRepository.toMap(schedule)
        // Make legacy schedules with bookings discoverable by campsite after their first update.
        if (snapshot.get("campsiteIds") == null) {
            val legacyCampsites = schedule.getBookings().map { it.campsiteId }.distinct()
            tx.set(scheduleDoc, fields + ("campsiteIds" to legacyCampsites))
        } else {
            tx.set(scheduleDoc, fields)
        }
        return true
    }

    /** Reads the campsite within the reservation transaction. */
    private fun readCampsite(tx: Transaction, campsiteId: String): DocumentSnapshot? {
        if (!isDocumentId(campsiteId)) return null
        return tx.get(db.collection("campsites").document(campsiteId)).takeIf { it.exists() }
    }

    /** Reads a positive campsite capacity representable as an [Int], or `null` when missing or invalid. */
    private fun DocumentSnapshot.bookingOccupancy(): Int? =
        getLong("occupancy")?.takeIf { it in 1L..Int.MAX_VALUE.toLong() }?.toInt()

    /**
     * Queries the server for other schedules that list [campsiteId] in their stored `campsiteIds`.
     * Rereads the results in the transaction to account for concurrent booking changes.
     * The caller applies campsite-specific filtering to the returned booking rows.
     */
    private fun readOtherBookings(tx: Transaction, campsiteId: String, lotteryId: String): List<BookingSchedule.Booking> {
        val query = db.collection("bookingSchedules").whereArrayContains("campsiteIds", campsiteId)
        val matching = Tasks.await(query.get(Source.SERVER), 15, TimeUnit.SECONDS)
        return matching.documents.filterNot { it.id == lotteryId }.flatMap { doc ->
            val snapshot = tx.get(doc.reference)
            if (!snapshot.exists()) emptyList()
            else checkNotNull(BookingScheduleRepository.fromSnapshot(snapshot)).getBookings()
        }
    }

    /** Checks that an ID can be used as one Firestore document path segment. */
    private fun isDocumentId(value: String): Boolean = value.isNotBlank() && '/' !in value

    /**
     * Sends a reservation query's results newest first and reports whether they came from cache.
     * A failed query or unreadable record calls [onError] and leaves the caller's previous list intact.
     */
    private fun listen(
        query: Query,
        onError: (Exception) -> Unit,
        onCacheStatus: (Boolean) -> Unit,
        onChange: (List<Reservation>) -> Unit
    ): ListenerRegistration =
        query.addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
            if (error != null) {
                onError(error)
                return@addSnapshotListener
            }
            if (snapshot == null) {
                onError(IllegalStateException("No reservation snapshot was returned."))
                return@addSnapshotListener
            }

            val reservations = try {
                snapshot.documents.map { doc ->
                    checkNotNull(doc.toObject(Reservation::class.java)) {
                        "Reservation ${doc.id} could not be read."
                    }.apply { id = doc.id }
                }.sortedByDescending { it.createdAt }
            } catch (exception: Exception) {
                onError(exception)
                return@addSnapshotListener
            }

            onCacheStatus(snapshot.metadata.isFromCache)
            onChange(reservations)
        }
}
