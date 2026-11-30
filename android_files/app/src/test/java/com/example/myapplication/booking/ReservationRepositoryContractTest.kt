package com.example.myapplication.booking

import com.example.myapplication.features.booking.Reservation
import com.example.myapplication.features.booking.ReservationStatus
import com.example.myapplication.data.firebase.BookingScheduleRepository
import com.example.myapplication.data.firebase.ReservationRepository
import com.google.android.gms.tasks.*
import com.google.firebase.firestore.*
import org.junit.Assert.*
import org.junit.Test
import org.mockito.ArgumentMatchers.*
import org.mockito.Mockito.*
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/** Exercises reservation transactions with controlled Firestore snapshots, staged writes, and commit results. */
class ReservationRepositoryContractTest {
    /** The transaction uses current campsite capacity and leaves the persisted invitation unchanged on rejection. */
    @Test fun staleCallerCapacityCannotOverbookAnAuthoritativelyFullCampsite() {
        val f = Fixture()
        f.reserve(callerCapacity = 100)
        assertEquals(false, f.result)
        f.assertNoWrites()
        assertEquals(ReservationStatus.INVITED, f.persisted.status)
    }

    /** A full period blocks only overlapping dates, so a later booking is saved alongside the original booking. */
    @Test fun fullCampsiteStillAllowsDatesWithoutOverlap() {
        val f = Fixture()
        f.reserve(callerCapacity = 100, start = f.start.plusDays(3), end = f.start.plusDays(4))
        assertEquals(true, f.result)
        val saved = f.savedReservation()!!
        assertEquals(ReservationStatus.RESERVED, saved.status)
        assertEquals(f.start.plusDays(3).toString(), saved.bookingStart)
        assertEquals(f.start.plusDays(4).toString(), saved.bookingEnd)
        val bookings = f.savedSchedule()!!["bookings"] as List<*>
        assertEquals(2, bookings.size)
        assertTrue(bookings.contains(mapOf("entrantId" to "entrant", "campsiteId" to "camp", "start" to saved.bookingStart, "end" to saved.bookingEnd)))
    }

    @Test fun deletedCampsiteCannotBeBookedFromRetainedSchedule() {
        val f = Fixture(campExists = false)
        f.reserve(callerCapacity = 100, start = f.start.plusDays(3), end = f.start.plusDays(4))
        assertEquals(false, f.result)
        f.assertNoWrites()
        assertEquals(ReservationStatus.INVITED, f.persisted.status)
    }

    /** A stale invitation does not supersede a profile deletion recorded in the live reservation. */
    @Test fun latestDeletedProfileReasonBlocksStaleInvitationWithoutAnyWrites() {
        val f = Fixture(reason = "PROFILE_DELETED")
        f.reserve(callerCapacity = 100, start = f.start.plusDays(3), end = f.start.plusDays(4))
        assertEquals(false, f.result)
        f.assertNoWrites()
        assertEquals("PROFILE_DELETED", f.persisted.cancellationReason)
    }

    /** A staged write can exist even when commit fails. The supplied reservation retains its original values. */
    @Test fun failedCommitReportsFailureWithoutMutatingCallerObject() {
        val f = Fixture(commitFails = true)
        val before = f.stale.copy()
        f.reserve(callerCapacity = 100, start = f.start.plusDays(3), end = f.start.plusDays(4))
        assertEquals(false, f.result)
        assertEquals(before, f.stale)
        assertNotNull(f.savedReservation()) // A requested write is not a committed record.
        assertEquals(ReservationStatus.INVITED, f.persisted.status)
    }

    /** Decline, rejection of an invitation, and restoration leave the schedule unread and untouched. */
    @Test fun declineAndUnrejectOnlyReadAndWriteTheReservation() {
        val decline = Fixture()
        decline.decline()
        assertEquals(true, decline.result)
        assertEquals(ReservationStatus.DECLINED, decline.savedReservation()?.status)
        decline.assertScheduleUntouched()

        val reject = Fixture()
        reject.reject()
        assertEquals(true, reject.result)
        assertEquals(ReservationStatus.REJECTED, reject.savedReservation()?.status)
        reject.assertScheduleUntouched()

        val unreject = Fixture(status = ReservationStatus.REJECTED)
        unreject.unreject()
        assertEquals(true, unreject.result)
        assertEquals(ReservationStatus.INVITED, unreject.savedReservation()?.status)
        unreject.assertScheduleUntouched()
    }

    /** Both release paths abort when the matching booking cannot be identified. */
    @Test fun confirmedStayWithoutItsExactBookingCannotBeCancelledOrRejected() {
        val cancel = Fixture(status = ReservationStatus.RESERVED)
        cancel.cancel()
        assertEquals(false, cancel.result)
        cancel.assertNoWrites()

        val reject = Fixture(status = ReservationStatus.RESERVED)
        reject.reject()
        assertEquals(false, reject.result)
        reject.assertNoWrites()
    }

    /** Unreadable occupancy data prevents a booking rather than replacing the stored schedule. */
    @Test fun malformedBookingRowsBlockNewReservationsAndNeverRewriteTheSchedule() {
        val f = Fixture(malformedBookings = true)
        f.reserve(callerCapacity = 100, start = f.start.plusDays(3), end = f.start.plusDays(4))
        assertEquals(false, f.result)
        f.assertNoWrites()
    }

    /** An admin can move a confirmed stay outside the default window while keeping the default window itself unchanged. */
    @Test fun adminReschedulesOutsideTheLotteryWindowInBothRecords() {
        val f = Fixture(status = ReservationStatus.RESERVED, actorRole = "admin")
        val start = f.start.minusDays(1).withHour(15)
        val end = f.start.withHour(10)
        f.reschedule(start, end)

        assertEquals(true, f.result)
        val saved = f.savedReservation()!!
        assertEquals(ReservationStatus.RESERVED, saved.status)
        assertEquals(start.toString(), saved.bookingStart)
        assertEquals(end.toString(), saved.bookingEnd)
        assertEquals(listOf(mapOf(
            "entrantId" to "entrant", "campsiteId" to "camp", "start" to start.toString(), "end" to end.toString()
        )), f.savedSchedule()?.get("bookings"))
        assertEquals(f.start.toString(), f.savedSchedule()?.get("bookingStart"))
    }

    @Test fun aNonAdminCannotRescheduleAConfirmedStay() {
        val f = Fixture(status = ReservationStatus.RESERVED, actorRole = "campsite owner")
        f.reschedule(f.start.minusDays(1), f.start)
        assertEquals(false, f.result)
        f.assertNoWrites()
    }

    /** Both administrative and entrant writes include occupied dates in other schedules. */
    @Test fun bothBookingPathsHonorCapacityUsedByAnotherLottery() {
        val admin = Fixture(status = ReservationStatus.RESERVED, actorRole = "admin", peerBooking = true)
        admin.reschedule(admin.start.plusDays(3), admin.start.plusDays(4))
        assertEquals(false, admin.result)
        admin.assertNoWrites()

        val entrant = Fixture(peerBooking = true)
        entrant.reserve(callerCapacity = 100, start = entrant.start.plusDays(3), end = entrant.start.plusDays(4))
        assertEquals(false, entrant.result)
        entrant.assertNoWrites()
    }

    /** An admin edit based on earlier dates leaves a concurrent move intact. */
    @Test fun staleAdminEditDoesNotOverwriteAConcurrentReschedule() {
        val f = Fixture(status = ReservationStatus.RESERVED, actorRole = "admin")
        f.persisted.bookingEnd = f.start.plusDays(3).toString()
        f.reschedule(f.start.minusDays(1), f.start)
        assertEquals(false, f.result)
        f.assertNoWrites()
    }

    /** Holds separate inputs and transaction snapshots so tests can observe requested writes independently of commit results. */
    private class Fixture(
        campExists: Boolean = true,
        reason: String = "",
        private val commitFails: Boolean = false,
        status: ReservationStatus = ReservationStatus.INVITED,
        malformedBookings: Boolean = false,
        actorRole: String? = null,
        peerBooking: Boolean = false
    ) {
        val start = LocalDateTime.of(2035, 1, 5, 0, 0)
        val persisted = Reservation(
            id = "r", lotteryId = "lot", entrantId = "entrant", status = status, cancellationReason = reason,
            campsiteId = "camp", bookingStart = start.toString(), bookingEnd = start.plusDays(2).toString()
        )
        val stale = persisted.copy(cancellationReason = "")
        var result: Boolean? = null
        private val db = mock(FirebaseFirestore::class.java)
        private val tx = mock(Transaction::class.java)
        private val reservationRef = mock(DocumentReference::class.java)
        private val scheduleRef = mock(DocumentReference::class.java)
        private val repo: ReservationRepository
        @Suppress("UNCHECKED_CAST") private val task = mock(Task::class.java) as Task<Boolean>
        @Suppress("UNCHECKED_CAST") private val scheduleQueryTask = mock(Task::class.java) as Task<QuerySnapshot>
        private val scheduleQueryResult = mock(QuerySnapshot::class.java)

        init {
            val reservations = mock(CollectionReference::class.java)
            val schedules = mock(CollectionReference::class.java)
            val campsites = mock(CollectionReference::class.java)
            val users = mock(CollectionReference::class.java)
            val actorRef = mock(DocumentReference::class.java)
            val actor = mock(DocumentSnapshot::class.java)
            val campRef = mock(DocumentReference::class.java)
            val camp = mock(DocumentSnapshot::class.java)
            val reservation = mock(DocumentSnapshot::class.java)
            val schedule = mock(DocumentSnapshot::class.java)
            val scheduleQuery = mock(Query::class.java)
            `when`(db.collection("reservations")).thenReturn(reservations)
            `when`(db.collection("bookingSchedules")).thenReturn(schedules)
            `when`(db.collection("campsites")).thenReturn(campsites)
            `when`(db.collection("users")).thenReturn(users)
            `when`(users.document("actor")).thenReturn(actorRef)
            `when`(tx.get(actorRef)).thenReturn(actor)
            `when`(actor.getString("userType")).thenReturn(actorRole)
            `when`(schedules.whereArrayContains("campsiteIds", "camp")).thenReturn(scheduleQuery)
            `when`(scheduleQuery.get(Source.SERVER)).thenReturn(scheduleQueryTask)
            `when`(reservations.document("r")).thenReturn(reservationRef)
            `when`(reservationRef.id).thenReturn("r")
            `when`(schedules.document("lot")).thenReturn(scheduleRef)
            `when`(campsites.document("camp")).thenReturn(campRef)
            `when`(tx.get(campRef)).thenReturn(camp)
            `when`(camp.exists()).thenReturn(campExists)
            `when`(camp.getLong("occupancy")).thenReturn(1L)
            `when`(tx.get(reservationRef)).thenReturn(reservation)
            `when`(reservation.toObject(Reservation::class.java)).thenAnswer { persisted.copy() }
            `when`(tx.get(scheduleRef)).thenReturn(schedule)
            `when`(schedule.exists()).thenReturn(true)
            `when`(schedule.id).thenReturn("lot")
            `when`(schedule.getString("lotteryId")).thenReturn("lot")
            `when`(schedule.getString("ownerId")).thenReturn("owner")
            `when`(schedule.getString("bookingStart")).thenReturn(start.toString())
            `when`(schedule.getString("bookingEnd")).thenReturn(start.plusDays(8).toString())
            `when`(schedule.get("campsiteIds")).thenReturn(listOf("camp"))
            val storedBookings = listOf(
                mapOf("entrantId" to if (actorRole == null) "other" else "entrant",
                    "campsiteId" to "camp", "start" to start.toString(), "end" to start.plusDays(2).toString())
            )
            `when`(schedule.get("bookings")).thenReturn(
                if (malformedBookings) storedBookings + "malformed booking" else storedBookings
            )
            val otherSchedule = mock(DocumentSnapshot::class.java)
            val otherRef = mock(DocumentReference::class.java)
            `when`(scheduleQueryResult.documents).thenReturn(if (peerBooking) listOf(schedule, otherSchedule) else listOf(schedule))
            if (peerBooking) {
                `when`(otherSchedule.reference).thenReturn(otherRef)
                `when`(tx.get(otherRef)).thenReturn(otherSchedule)
                `when`(otherSchedule.exists()).thenReturn(true)
                `when`(otherSchedule.id).thenReturn("other-lottery")
                `when`(otherSchedule.getString("lotteryId")).thenReturn("other-lottery")
                `when`(otherSchedule.getString("bookingStart")).thenReturn(start.plusDays(3).toString())
                `when`(otherSchedule.getString("bookingEnd")).thenReturn(start.plusDays(4).toString())
                `when`(otherSchedule.get("campsiteIds")).thenReturn(listOf("camp"))
                `when`(otherSchedule.get("bookings")).thenReturn(listOf(mapOf(
                    "entrantId" to "other", "campsiteId" to "camp",
                    "start" to start.plusDays(3).toString(), "end" to start.plusDays(4).toString()
                )))
            }
            var computed = false
            var bodyFailure: Exception? = null
            doAnswer { call ->
                try { computed = call.getArgument<Transaction.Function<Boolean>>(0).apply(tx) == true }
                catch(e: Exception) { bodyFailure = e }
                task
            }.`when`(db).runTransaction<Boolean>(any())
            doAnswer { call ->
                if (!commitFails && bodyFailure == null) call.getArgument<OnSuccessListener<Boolean>>(0).onSuccess(computed)
                task
            }.`when`(task).addOnSuccessListener(any())
            doAnswer { call ->
                val error = bodyFailure ?: if (commitFails) IllegalStateException("simulated commit failure") else null
                if (error != null) call.getArgument<OnFailureListener>(0).onFailure(error)
                task
            }.`when`(task).addOnFailureListener(any())
            repo = ReservationRepository(BookingScheduleRepository(db), db, sessionProfileId = "actor")
        }
        fun reserve(callerCapacity: Int, start: LocalDateTime = this.start, end: LocalDateTime = this.start.plusDays(1)) = withScheduleQuery {
            repo.reserve(stale, "camp", start, end, callerCapacity) { result = it }
        }
        fun reschedule(start: LocalDateTime, end: LocalDateTime) = withScheduleQuery {
            repo.reschedule(stale, start, end)
                .addOnSuccessListener { result = it }
                .addOnFailureListener { result = false }
        }
        private fun withScheduleQuery(action: () -> Unit) {
            mockStatic(Tasks::class.java).use { tasks ->
                tasks.`when`<QuerySnapshot> { Tasks.await(scheduleQueryTask, 15, TimeUnit.SECONDS) }
                    .thenReturn(scheduleQueryResult)
                action()
            }
        }
        fun cancel() = repo.cancel(stale) { result = it }
        fun reject() = repo.reject(stale) { result = it }
        fun decline() = repo.decline(stale) { result = it }
        fun unreject() = repo.unreject(stale) { result = it }
        /** Finds the reservation supplied to the transaction, including staging before a failed commit. */
        fun savedReservation(): Reservation? = mockingDetails(tx).invocations.firstOrNull { it.method.name == "set" && it.arguments[0] === reservationRef }?.arguments?.get(1) as? Reservation
        /** Finds the schedule fields staged by the transaction before its outcome is delivered. */
        @Suppress("UNCHECKED_CAST") fun savedSchedule(): Map<String, Any>? = mockingDetails(tx).invocations.firstOrNull { it.method.name == "set" && it.arguments[0] === scheduleRef }?.arguments?.get(1) as? Map<String, Any>
        fun assertNoWrites() { verify(tx, never()).set(any(DocumentReference::class.java), any<Any>()) }
        /** Verifies that an action never reads the schedule and does not stage a schedule write. */
        fun assertScheduleUntouched() {
            verify(tx, never()).get(scheduleRef)
            assertNull(savedSchedule())
        }
    }
}
