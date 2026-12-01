package com.example.myapplication.lottery

import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.features.booking.BookingSchedule.Booking
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.lottery.Registration
import com.example.myapplication.features.profile.User
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.*
import org.junit.Assert.*
import org.junit.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.*
import org.mockito.Mockito.*
import java.time.LocalDateTime

/** Executes the actual repository transaction body against fake document snapshots. */
class LotteryListingRepositoryTest {
    private val db = mock(FirebaseFirestore::class.java)
    private val tx = mock(Transaction::class.java)
    private val campCollection = mock(CollectionReference::class.java)
    private val scheduleCollection = mock(CollectionReference::class.java)
    private val copies = mutableMapOf<String, DocumentReference>()
    private val campsiteRefs = mutableMapOf<String, DocumentReference>()
    private val parents = mutableMapOf<String, DocumentSnapshot>()
    private val records = mutableMapOf<String, DocumentSnapshot>()
    private val schedule = mock(DocumentSnapshot::class.java)
    private val scheduleRef = mock(DocumentReference::class.java)
    private val start = LocalDateTime.of(2035, 1, 1, 0, 0)
    private val owner = User(userType = "campsite owner", deviceID = "owner")
    private val repository: LotteryRepository

    init {
        `when`(db.collection("campsites")).thenReturn(campCollection)
        `when`(db.collection("bookingSchedules")).thenReturn(scheduleCollection)
        listOf("a", "b").forEach { id ->
            val parentRef = mock(DocumentReference::class.java)
            val subcollection = mock(CollectionReference::class.java)
            val copy = mock(DocumentReference::class.java)
            val parent = mock(DocumentSnapshot::class.java)
            val record = mock(DocumentSnapshot::class.java)
            copies[id] = copy; parents[id] = parent; records[id] = record
            campsiteRefs[id] = parentRef
            `when`(campCollection.document(id)).thenReturn(parentRef)
            `when`(parentRef.collection("lottery")).thenReturn(subcollection)
            `when`(subcollection.document("current")).thenReturn(copy)
            `when`(tx.get(parentRef)).thenReturn(parent)
            `when`(tx.get(copy)).thenReturn(record)
            `when`(parent.exists()).thenReturn(true)
            `when`(parent.getString("ownerID")).thenReturn("owner")
            `when`(parent.getLong("occupancy")).thenReturn(4L)
            `when`(record.exists()).thenReturn(true)
            `when`(record.getString("id")).thenReturn("lot")
            `when`(record.getString("ownerId")).thenReturn("owner")
            `when`(record.getString("registrationStart")).thenReturn(start.toString())
            `when`(record.getString("registrationEnd")).thenReturn(start.plusDays(1).toString())
            `when`(record.get("campsiteIds")).thenReturn(listOf("a", "b"))
            `when`(record.get("waitlist")).thenReturn(listOf("one", "two"))
            `when`(record.getLong("numWinners")).thenReturn(1L)
        }
        `when`(scheduleCollection.document("lot")).thenReturn(scheduleRef)
        `when`(tx.get(scheduleRef)).thenReturn(schedule)
        `when`(schedule.exists()).thenReturn(true)
        `when`(schedule.id).thenReturn("lot")
        `when`(schedule.getString("lotteryId")).thenReturn("lot")
        `when`(schedule.get("campsiteIds")).thenReturn(listOf("a", "b"))
        `when`(schedule.getString("bookingStart")).thenReturn(start.plusDays(5).toString())
        `when`(schedule.getString("bookingEnd")).thenReturn(start.plusDays(8).toString())
        doAnswer { invocation ->
            invocation.getArgument<Transaction.Function<Any>>(0).apply(tx)
            @Suppress("UNCHECKED_CAST")
            (mock(Task::class.java) as Task<Any>)
        }.`when`(db).runTransaction<Any>(any())
        repository = LotteryRepository(db, sessionProfileId = "admin")
    }

    private fun save(user: User = owner, capacity: Int = 5, id: String = "lot") = repository.updateLottery(
        user, "a", Registration(start, start.plusDays(2)), 2, capacity, expectedLotteryId = id)

    private fun assertNoWrites() {
        copies.values.forEach { verify(tx, never()).update(eq(it), anyMap<String, Any>()) }
    }

    @Test fun updatesExistingPrimaryAndSecondaryWithoutOverwritingMembership() {
        save()
        copies.values.forEach { ref ->
            @Suppress("UNCHECKED_CAST")
            val fields = ArgumentCaptor.forClass(Map::class.java) as ArgumentCaptor<Map<String, Any>>
            @Suppress("UNCHECKED_CAST")
            verify(tx).update(eq(ref), fields.capture())
            assertEquals(2, fields.value["numWinners"])
            assertEquals(5, fields.value["waitlistCapacity"])
            assertEquals(start.plusDays(2).toString(), fields.value["registrationEnd"])
            assertFalse(fields.value.containsKey("waitlist"))
            assertFalse(fields.value.containsKey("winners"))
            assertFalse(fields.value.containsKey("id"))
        }
    }

    @Test fun anotherOwnerCannotSaveAnyCopy() {
        assertThrows(IllegalStateException::class.java) { save(owner.copy(deviceID = "other")) }
        assertNoWrites()
    }

    @Test fun matchingDeviceIdWithEntrantRoleStillCannotSave() {
        assertThrows(IllegalStateException::class.java) { save(owner.copy(userType = "entrant")) }
        assertNoWrites()
    }

    @Test fun changedSecondaryOwnershipBlocksSaveButAdminCanSave() {
        `when`(parents.getValue("b").getString("ownerID")).thenReturn("other")
        assertThrows(IllegalStateException::class.java) { save() }
        assertNoWrites()
        save(User(userType = "admin", deviceID = "admin"))
        copies.values.forEach { verify(tx).update(eq(it), anyMap<String, Any>()) }
    }

    @Test fun latestMembershipAndOccupancyAreValidatedBeforeWriting() {
        assertThrows(IllegalStateException::class.java) { save(capacity = 1) }
        assertNoWrites()
        `when`(parents.getValue("b").getLong("occupancy")).thenReturn(1L)
        assertThrows(IllegalStateException::class.java) { save() }
        assertNoWrites()
    }

    @Test fun replacedOrDrawnLotteryCannotBeEditedThroughStaleForm() {
        assertThrows(IllegalStateException::class.java) { save(id = "old-lottery") }
        assertNoWrites()
        `when`(records.getValue("a").getBoolean("drawn")).thenReturn(true)
        assertThrows(IllegalStateException::class.java) { save() }
        assertNoWrites()
    }

    @Test fun laterCampsiteOverridesDoNotAllowRegistrationPastDefaultBookingStart() {
        val defaultStart = start.plusDays(1)
        val overrideStart = start.plusDays(4)
        `when`(schedule.getString("bookingStart")).thenReturn(defaultStart.toString())
        `when`(schedule.get("campsitePeriods")).thenReturn(listOf("a", "b").associateWith {
            mapOf("start" to overrideStart.toString(), "end" to overrideStart.plusDays(2).toString())
        })

        val error = assertThrows(IllegalStateException::class.java) { save() }
        assertEquals("Registration must close by the time booking starts.", error.message)
        assertNoWrites()
    }

    @Test fun invalidScheduleDoesNotSaveListing() {
        `when`(schedule.exists()).thenReturn(false)
        assertThrows(IllegalStateException::class.java) { save() }
        assertNoWrites()
    }

    @Test fun adminCanSetEarlyBookingPeriodsWithoutChangingConfirmedBookings() {
        val users = mock(CollectionReference::class.java)
        val actorRef = mock(DocumentReference::class.java)
        val actor = mock(DocumentSnapshot::class.java)
        `when`(db.collection("users")).thenReturn(users)
        `when`(users.document("admin")).thenReturn(actorRef)
        `when`(tx.get(actorRef)).thenReturn(actor)
        `when`(actor.getString("userType")).thenReturn("admin")
        val confirmed = mapOf(
            "entrantId" to "winner", "campsiteId" to "b",
            "start" to start.plusDays(5).toString(), "end" to start.plusDays(6).toString()
        )
        `when`(schedule.get("bookings")).thenReturn(listOf(confirmed))
        val registrationEnd = start.plusDays(1)
        val earlyStart = registrationEnd.minusMinutes(30)
        val custom = Booking(campsiteId = "b", startDate = registrationEnd.minusMinutes(15), endDate = registrationEnd)
        val admin = User(deviceID = "admin", userType = "admin")

        assertThrows(IllegalStateException::class.java) {
            repository.updateBookingPeriods(owner, "a", earlyStart, registrationEnd.plusDays(5), lotteryId = "lot")
        }
        assertThrows(IllegalStateException::class.java) {
            repository.updateBookingPeriods(owner, "a", registrationEnd, registrationEnd.plusDays(5), mapOf("b" to custom), "lot")
        }
        assertThrows(IllegalStateException::class.java) {
            repository.updateBookingPeriods(admin, "a", earlyStart, earlyStart, lotteryId = "lot")
        }
        verify(tx, never()).set(eq(scheduleRef), any<Any>())

        repository.updateBookingPeriods(admin, "a", earlyStart, registrationEnd.plusHours(6), mapOf("b" to custom), "lot")
        @Suppress("UNCHECKED_CAST")
        val fields = ArgumentCaptor.forClass(Map::class.java) as ArgumentCaptor<Map<String, Any>>
        verify(tx).set(eq(scheduleRef), fields.capture())
        assertEquals(earlyStart.toString(), fields.value["bookingStart"])
        assertEquals(registrationEnd.plusHours(6).toString(), fields.value["bookingEnd"])
        assertEquals(mapOf("b" to mapOf("start" to custom.startDate.toString(), "end" to custom.endDate.toString())),
            fields.value["campsitePeriods"])
        assertEquals(listOf(confirmed), fields.value["bookings"])
    }

    @Test fun invalidRawInputNeverStartsAWriteTransaction() {
        val lottery = com.example.myapplication.features.lottery.Lottery(id = "lot", campsiteIds = listOf("a", "b"))
        val sites = listOf("a", "b").associateWith { com.example.myapplication.features.campsite.Campsite(ownerID = "owner", occupancy = 4) }
        val schedule = com.example.myapplication.features.booking.BookingSchedule(lottery, start.plusDays(5), start.plusDays(8))
        val result = repository.updateLotteryFromInput(owner, lottery, sites, start.toString(), start.plusDays(2).toString(), "", "5", schedule)
        assertFalse(result.isSuccessful)
        assertTrue(result.exception is IllegalArgumentException)
        verify(db, never()).runTransaction<Void>(any())
        assertNoWrites()
    }

    @Test fun validRawInputIsParsedAndSavedByRepository() {
        val lottery = com.example.myapplication.features.lottery.Lottery(id = "lot", campsiteIds = listOf("a", "b"))
        val sites = listOf("a", "b").associateWith { com.example.myapplication.features.campsite.Campsite(ownerID = "owner", occupancy = 4) }
        val schedule = com.example.myapplication.features.booking.BookingSchedule(lottery, start.plusDays(5), start.plusDays(8))
        repository.updateLotteryFromInput(owner, lottery, sites, start.toString(), start.plusDays(2).toString(), "2", "5", schedule)
        copies.values.forEach { ref ->
            @Suppress("UNCHECKED_CAST")
            val fields = ArgumentCaptor.forClass(Map::class.java) as ArgumentCaptor<Map<String, Any>>
            verify(tx).update(eq(ref), fields.capture())
            assertEquals(start.toString(), fields.value["registrationStart"])
            assertEquals(start.plusDays(2).toString(), fields.value["registrationEnd"])
            assertEquals(2, fields.value["numWinners"])
            assertEquals(5, fields.value["waitlistCapacity"])
            assertFalse(fields.value.containsKey("waitlist"))
            assertFalse(fields.value.containsKey("winners"))
        }
    }
    private fun withScheduleQuery(campsiteIds: List<String>, documents: List<DocumentSnapshot> = emptyList(),
        operation: () -> Unit) {
        val query = mock(Query::class.java)
        `when`(scheduleCollection.whereArrayContainsAny("campsiteIds", campsiteIds)).thenReturn(query)
        @Suppress("UNCHECKED_CAST")
        val read = mock(Task::class.java) as Task<QuerySnapshot>
        @Suppress("UNCHECKED_CAST")
        val aggregate = mock(Task::class.java) as Task<List<QuerySnapshot>>
        `when`(query.get(Source.SERVER)).thenReturn(read)
        val queryResult = mock(QuerySnapshot::class.java)
        `when`(queryResult.documents).thenReturn(documents)
        mockStatic(com.google.android.gms.tasks.Tasks::class.java).use { tasks ->
            tasks.`when`<Task<List<QuerySnapshot>>> {
                com.google.android.gms.tasks.Tasks.whenAllSuccess<QuerySnapshot>(listOf(read))
            }.thenReturn(aggregate)
            tasks.`when`<List<QuerySnapshot>> {
                com.google.android.gms.tasks.Tasks.await(aggregate, 15, java.util.concurrent.TimeUnit.SECONDS)
            }.thenReturn(listOf(queryResult))
            operation()
        }
    }

    @Test fun creationPersistsOptInAndActualCreatorOnEveryCopy() {
        records.values.forEach { `when`(it.exists()).thenReturn(false) }
        `when`(schedule.exists()).thenReturn(false)
        withScheduleQuery(listOf("a", "b")) {
            repository.createLottery(User(deviceID = "admin-creator", userType = "admin"), "lot", listOf("a", "b"),
                Registration(start, start.plusDays(2)), 2, 5, start.plusDays(5), start.plusDays(8),
                acceptsCoHosts = true)
        }
        copies.forEach { (id, ref) ->
            @Suppress("UNCHECKED_CAST")
            val fields = ArgumentCaptor.forClass(Map::class.java) as ArgumentCaptor<Map<String, Any>>
            verify(tx).set(eq(ref), fields.capture())
            assertEquals("admin-creator", fields.value["createdById"])
            assertEquals("owner", fields.value["ownerId"])
            assertEquals("lot", fields.value["id"])
            assertEquals(listOf("a", "b"), fields.value["campsiteIds"])
            assertEquals(id == "a", fields.value["isPrimary"])
            assertEquals(true, fields.value["acceptsCoHosts"])
            assertEquals(false, fields.value["allowsCustomCoHostPeriods"])
            assertEquals(emptyList<String>(), fields.value["coHostedCampsiteIds"])
            assertTrue(fields.value["registrationStartAt"] is com.google.firebase.Timestamp)
        }
    }

    private val contributor = User(userType = "campsite owner", deviceID = "contributor")

    @Test fun creationNotifiesTheInvitedOwnerWithoutAddingTheirCampsite() {
        records.values.forEach { `when`(it.exists()).thenReturn(false) }
        `when`(schedule.exists()).thenReturn(false)
        `when`(parents.getValue("b").getString("ownerID")).thenReturn(contributor.deviceID)
        val notifications = mock(CollectionReference::class.java)
        val invitation = mock(DocumentReference::class.java)
        `when`(db.collection("notifications/system/items")).thenReturn(notifications)
        `when`(notifications.document("cohost_lot_b")).thenReturn(invitation)

        withScheduleQuery(listOf("a", "b")) {
            repository.createLottery(owner, "lot", listOf("a"), Registration(start, start.plusDays(2)), 2, 5,
                start.plusDays(5), start.plusDays(8), acceptsCoHosts = true, invitedCampsiteIds = listOf("b"))
        }
        @Suppress("UNCHECKED_CAST")
        val noticeFields = ArgumentCaptor.forClass(Map::class.java) as ArgumentCaptor<Map<String, Any>>
        verify(tx).set(eq(invitation), noticeFields.capture())
        assertEquals("CO_HOST_INVITATION", noticeFields.value["type"])
        assertEquals("PENDING", noticeFields.value["inviteStatus"])
        assertEquals(contributor.deviceID, noticeFields.value["userId"])
        assertEquals(start.plusDays(5).toString(), noticeFields.value["bookingStart"])
        assertEquals(start.plusDays(8).toString(), noticeFields.value["bookingEnd"])
        assertEquals(start.toString(), noticeFields.value["registrationStart"])
        assertEquals(start.plusDays(2).toString(), noticeFields.value["registrationEnd"])
        assertEquals(false, noticeFields.value["allowsCustomCoHostPeriods"])
        verify(tx, never()).set(eq(copies.getValue("b")), any<Any>())
        verify(tx, never()).update(eq(campsiteRefs.getValue("b")), eq("inLottery"), any<Any>())
    }

    private fun coHostingSetup(contributed: Boolean) {
        val campsiteIds = if (contributed) listOf("a", "b") else listOf("a")
        val primary = records.getValue("a")
        `when`(primary.getBoolean("acceptsCoHosts")).thenReturn(true)
        `when`(primary.get("waitlist")).thenReturn(emptyList<String>())
        `when`(primary.get("campsiteIds")).thenReturn(campsiteIds)
        `when`(primary.get("coHostedCampsiteIds")).thenReturn(if (contributed) listOf("b") else emptyList<String>())
        `when`(primary.data).thenReturn(mapOf("id" to "lot", "isPrimary" to true, "waitlist" to emptyList<String>()))
        `when`(parents.getValue("b").getString("ownerID")).thenReturn(contributor.deviceID)
        `when`(records.getValue("b").exists()).thenReturn(contributed)
        `when`(schedule.get("campsiteIds")).thenReturn(campsiteIds)
    }

    @Test fun contributorCanOnlyEditTheirOwnFlexiblePeriodAfterRegistrationCloses() {
        coHostingSetup(contributed = true)
        val custom = Booking(campsiteId = "b", startDate = start.plusDays(4), endDate = start.plusDays(7))
        val primary = records.getValue("a")
        assertThrows(IllegalStateException::class.java) {
            repository.updateCoHostedBookingPeriod(contributor, "lot", "a", custom)
        }
        `when`(primary.getBoolean("allowsCustomCoHostPeriods")).thenReturn(true)
        assertThrows(IllegalStateException::class.java) {
            repository.updateCoHostedBookingPeriod(owner, "lot", "a", custom)
        }
        assertThrows(IllegalStateException::class.java) {
            repository.updateCoHostedBookingPeriod(contributor, "lot", "a",
                custom.copy(startDate = start, endDate = start.plusDays(2)))
        }
        withScheduleQuery(listOf("b")) {
            repository.updateCoHostedBookingPeriod(contributor, "lot", "a", custom)
        }
        verify(tx).update(scheduleRef, FieldPath.of("coHostPeriodEditCampsiteId"), "b",
            FieldPath.of("campsitePeriods", "b"), mapOf(
                "start" to custom.startDate.toString(), "end" to custom.endDate.toString()
            ))
    }

    @Test fun contributionCommitsTheSharedListingAndScheduleMembership() {
        coHostingSetup(contributed = false)
        withScheduleQuery(listOf("b")) {
            repository.changeCoHostedCampsite(contributor, "lot", "a", "b", add = true,
                expectedBookingStart = start.plusDays(5), expectedBookingEnd = start.plusDays(8))
        }
        val changes = mapOf(
            "campsiteIds" to listOf("a", "b"),
            "coHostedCampsiteIds" to listOf("b"),
            "coHostChangeCampsiteId" to "b"
        )
        verify(tx).update(copies.getValue("a"), changes)
        verify(tx).set(copies.getValue("b"), changes + mapOf(
            "id" to "lot", "isPrimary" to false, "waitlist" to emptyList<String>(), "campsiteOwnerId" to "contributor"
        ))
        verify(tx).update(campsiteRefs.getValue("b"), "inLottery", true)
        verify(tx).update(scheduleRef, "campsiteIds", listOf("a", "b"))
    }

    @Test fun withdrawalClearsOnlyTheContributedCampsite() {
        coHostingSetup(contributed = true)
        repository.changeCoHostedCampsite(contributor, "lot", "a", "b", add = false)

        verify(tx).delete(copies.getValue("b"))
        verify(tx).update(copies.getValue("a"), mapOf(
            "campsiteIds" to listOf("a"), "coHostedCampsiteIds" to emptyList<String>(),
            "coHostChangeCampsiteId" to "b"
        ))
        verify(tx).update(campsiteRefs.getValue("b"), "inLottery", false)
        verify(tx).update(scheduleRef, "campsiteIds", listOf("a"))
    }

    @Test fun withdrawalAlsoClearsAnyCampsiteSpecificStayWindow() {
        coHostingSetup(contributed = true)
        `when`(schedule.get("campsitePeriods")).thenReturn(mapOf("b" to mapOf(
            "start" to start.plusDays(5).toString(), "end" to start.plusDays(7).toString()
        )))
        repository.changeCoHostedCampsite(contributor, "lot", "a", "b", add = false)

        verify(tx).update(eq(scheduleRef), eq(FieldPath.of("campsiteIds")), eq(listOf("a")),
            eq(FieldPath.of("campsitePeriods", "b")), any())
    }

    @Test fun contributionRejectsChangedDatesAndAnotherOwnersCampsite() {
        coHostingSetup(contributed = false)
        assertThrows(IllegalStateException::class.java) {
            repository.changeCoHostedCampsite(contributor, "lot", "a", "b", add = true,
                expectedBookingStart = start.plusDays(6))
        }
        assertThrows(IllegalStateException::class.java) {
            repository.changeCoHostedCampsite(contributor.copy(deviceID = "other"), "lot", "a", "b", add = true)
        }
        assertNoWrites()
        verify(tx, never()).set(eq(copies.getValue("b")), any<Any>())
    }

    @Test fun contributionRejectsAnOverlappingStayFromAnEarlierLottery() {
        coHostingSetup(contributed = false)
        val earlier = mock(DocumentSnapshot::class.java)
        val earlierRef = mock(DocumentReference::class.java)
        `when`(earlier.id).thenReturn("earlier")
        `when`(earlier.reference).thenReturn(earlierRef)
        `when`(earlier.exists()).thenReturn(true)
        `when`(earlier.getString("lotteryId")).thenReturn("earlier")
        `when`(earlier.getString("bookingStart")).thenReturn(start.plusDays(6).toString())
        `when`(earlier.getString("bookingEnd")).thenReturn(start.plusDays(10).toString())
        `when`(earlier.get("campsiteIds")).thenReturn(listOf("b"))
        `when`(tx.get(earlierRef)).thenReturn(earlier)
        withScheduleQuery(listOf("b"), listOf(earlier)) {
            val failure = assertThrows(IllegalStateException::class.java) {
                repository.changeCoHostedCampsite(contributor, "lot", "a", "b", add = true)
            }
            assertEquals("The booking period overlaps an existing schedule for b.", failure.message)
        }
        assertNoWrites()
    }

    @Test fun optInRequiresFutureRegistrationAndFitsTheSharedWaitlistLimit() {
        val sites = (1..9).associate { "camp$it" to Campsite(ownerID = owner.deviceID, occupancy = 4) }
        val registrationEnd = start.plusDays(1).toString()
        assertNotNull(repository.validateLotteryOptions(owner, sites, "camp1", emptyList(), "1", "5",
            start.toString(), registrationEnd, "lot", now = start, acceptsCoHosts = true))
        assertNotNull(repository.validateLotteryOptions(owner, sites, "camp1", sites.keys.drop(1), "1", "5",
            start.toString(), registrationEnd, "lot", now = start.minusDays(1), acceptsCoHosts = true))
        assertNull(repository.validateLotteryOptions(owner, sites, "camp1", sites.keys.drop(1), "1", "5",
            start.toString(), registrationEnd, "lot", now = start))
    }

    @Test fun sharedSettingsBelongToTheHostAndContributionClosesAtRegistration() {
        val lottery = Lottery(id = "lot", ownerId = owner.deviceID, createdById = owner.deviceID,
            period = Registration(start, start.plusDays(1)), campsiteIds = listOf("a", "b"),
            acceptsCoHosts = true, coHostedCampsiteIds = listOf("b"))
        val campsites = mapOf("a" to Campsite(ownerID = owner.deviceID), "b" to Campsite(ownerID = contributor.deviceID))
        assertTrue(LotteryRepository.canEditLotteryListing(owner, lottery, campsites))
        assertFalse(LotteryRepository.canEditLotteryListing(contributor, lottery, campsites))
        assertTrue(lottery.isAcceptingCoHosts(start.minusSeconds(1)))
        assertFalse(lottery.isAcceptingCoHosts(start))
        assertFalse(lottery.copy(acceptsCoHosts = false).isAcceptingCoHosts(start.minusSeconds(1)))
    }
}
