package com.example.myapplication.campsite

import android.text.format.DateFormat
import androidx.compose.material3.R as MaterialResources
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasImeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.input.ImeAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.myapplication.core.datetime.AlbertaTime
import com.example.myapplication.data.firebase.CampsiteRepository
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.data.firebase.UserRepository
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.campsite.CampsiteLocation
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.LotteryViews.lotteryInfoDateFormat
import com.example.myapplication.frontEnd.viewcontroller.CampsiteRoute
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.GeoPoint
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SnapshotMetadata
import io.mockk.every
import io.mockk.mockk
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Firestore snapshots pass through the real repositories and campsite route. */
@RunWith(AndroidJUnit4::class)
class CampsiteSnapshotUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun mountedListAndDetailsReactToCampsiteLotteryAndScheduleUpdates() {
        FirestoreSnapshots().use { fixture ->
            val user = User(userType = "campsite owner", deviceID = OWNER_ID, campsiteIds = listOf(CAMPSITE_ID))
            val users = mockk<UserRepository>()
            compose.setContent {
                CampsiteRoute(user, true, fixture.campsites, fixture.lotteries, users, null, onBack = {}, onAdminImageView = {})
            }

            compose.runOnIdle { fixture.campsite(4) }
            rowText("campsiteCapacity").assertTextEquals("Campsite capacity: 4 people")
            compose.onNodeWithTag("campsiteRow_$OTHER_CAMPSITE_ID").assertDoesNotExist()
            listNode("registerNewCampsite").assertExists()
            listNode("campsiteSearchQuery").performTextReplacement("Lake")
            compose.onNodeWithText("No campsites match your search.").assertExists()
            listNode("clearCampsiteSearch").performClick()

            listNode("campsiteSearchMap").performClick()
            compose.onNodeWithTag("campsiteMapPin_$OTHER_CAMPSITE_ID").assertDoesNotExist()
            compose.onNodeWithTag("registerNewCampsite").assertExists()
            compose.onNodeWithTag("campsiteMapPin_$CAMPSITE_ID").performClick()
            compose.onNodeWithTag("campsiteMapOpenDetails").performClick()
            compose.onNodeWithTag("campsiteDetailsOccupancy").assertTextEquals("4")
            compose.onNodeWithTag("returnFromCampsiteDetails").performScrollTo().performClick()
            compose.onNodeWithTag("campsiteSearchList").performClick()

            compose.runOnIdle { fixture.campsite(6) }
            rowText("campsiteCapacity").assertTextEquals("Campsite capacity: 6 people")

            compose.runOnIdle { fixture.lottery(waitlistCount = 1) }
            rowText("campsiteWaitlist").assertTextEquals("Waitlist: 1 / 5 joined")
            compose.runOnIdle { fixture.lottery(waitlistCount = 2) }
            rowText("campsiteWaitlist").assertTextEquals("Waitlist: 2 / 5 joined")

            listNode("campsiteRow_$CAMPSITE_ID").performClick()
            compose.onNodeWithTag("campsiteDetailsOccupancy").assertTextEquals("6")
            compose.runOnIdle { fixture.campsite(8) }
            compose.onNodeWithTag("campsiteDetailsOccupancy").assertTextEquals("8")
            compose.runOnIdle { fixture.lottery(waitlistCount = 2, drawn = true) }
            compose.onNodeWithTag("waitlistStatus").assertTextEquals("The lottery has already been drawn.")
            compose.onNodeWithTag("returnFromCampsiteDetails").performScrollTo().performClick()

            rowText("campsiteCapacity").assertTextEquals("Campsite capacity: 8 people")
            compose.onNodeWithText("No active lottery", useUnmergedTree = true).assertExists()

            val date = LocalDate.of(2035, 1, 7)
            listNode("searchFilters").performClick()
            compose.onNodeWithTag("searchFirstNight").performScrollTo().performClick()
            selectDate(date)
            compose.onNodeWithTag("applySearchFilters").performClick()
            val checking = "Checking date availability. Showing matches without date filtering."
            scrollListTo(hasText(checking))
            compose.onNodeWithText(checking).assertExists()

            compose.runOnIdle { fixture.schedule(date.minusDays(1), date.plusDays(2)) }
            scrollListTo(hasText("Displaying 1 campsite"))
            listNode("campsiteRow_$CAMPSITE_ID").assertExists()

            compose.runOnIdle { fixture.schedule(date.plusDays(2), date.plusDays(5)) }
            scrollListTo(hasText("No campsites with availability for these dates match your search."))
            compose.onNodeWithTag("campsiteRow_$CAMPSITE_ID").assertDoesNotExist()
        }
    }

    @Test
    fun detailsShowOnlyTheViewedCampsitesBookingTimesFromTheActiveLottery() {
        FirestoreSnapshots().use { fixture ->
            val user = User(userType = "entrant", deviceID = "visitor")
            val users = mockk<UserRepository>()
            val registrationEnd = LocalDateTime.now(AlbertaTime.zone).plusDays(2)
                .withHour(18).withMinute(30).withSecond(0).withNano(0)
            val defaultStart = registrationEnd.toLocalDate().plusDays(1)
            val defaultEnd = defaultStart.plusDays(3)
            val campsiteStart = defaultStart.plusDays(5).atTime(14, 0)
            val campsiteEnd = defaultStart.plusDays(8).atTime(11, 0)
            val lotteryCampsites = listOf(CAMPSITE_ID, OTHER_CAMPSITE_ID)

            compose.setContent {
                CampsiteRoute(
                    user, false, fixture.campsites, fixture.lotteries, users, null,
                    onBack = {}, onAdminImageView = {}, initialCampsiteName = OTHER_CAMPSITE_ID
                )
            }

            compose.runOnIdle {
                fixture.campsite(4)
                fixture.lottery(waitlistCount = 0, campsiteIds = lotteryCampsites, registrationEnd = registrationEnd)
            }
            compose.onNodeWithTag("campsiteDetailsName").assertTextEquals(OTHER_CAMPSITE_ID)
            compose.onNodeWithTag("campsiteRegistrationEnds")
                .assertTextEquals(registrationEnd.format(lotteryInfoDateFormat))
            compose.onNodeWithTag("campsiteBookingStarts").assertDoesNotExist()

            compose.runOnIdle {
                fixture.schedule(
                    defaultStart, defaultEnd, lotteryCampsites,
                    overrides = mapOf(OTHER_CAMPSITE_ID to (campsiteStart to campsiteEnd)),
                    includeOlderSchedule = true
                )
            }
            compose.onNodeWithText("Booking times").assertExists()
            compose.onNodeWithTag("campsiteBookingStarts").performScrollTo()
                .assertTextEquals(campsiteStart.format(lotteryInfoDateFormat))
            compose.onNodeWithTag("campsiteBookingEnds")
                .assertTextEquals(campsiteEnd.format(lotteryInfoDateFormat))
            compose.onNodeWithText(defaultStart.atStartOfDay().format(lotteryInfoDateFormat)).assertDoesNotExist()
            compose.onNodeWithText(defaultEnd.atStartOfDay().format(lotteryInfoDateFormat)).assertDoesNotExist()
        }
    }

    private fun selectDate(date: LocalDate) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val switchToInput = context.getString(MaterialResources.string.m3c_date_picker_switch_to_input_mode)
        val toggle = compose.onAllNodes(hasContentDescription(switchToInput))
        if (toggle.fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithContentDescription(switchToInput).performClick()
        }
        val locale = context.resources.configuration.locales[0]
        val pattern = DateFormat.getBestDateTimePattern(locale, "yMd")
            .replace(Regex("y+"), "yyyy").replace(Regex("M+"), "MM").replace(Regex("d+"), "dd")
        val dateDigits = date.format(DateTimeFormatter.ofPattern(pattern, locale)).filter(Char::isDigit)
        val dateInput = hasSetTextAction() and hasImeAction(ImeAction.Done) and hasAnyAncestor(isDialog())
        compose.onNode(dateInput, useUnmergedTree = true)
            .performTextReplacement(dateDigits)
        compose.onNodeWithText("OK").performScrollTo().performClick()
    }

    private fun listNode(tag: String) = compose.onNodeWithTag(tag).also { scrollListTo(hasTestTag(tag)) }

    private fun rowText(tag: String) = compose.onNodeWithTag("${tag}_$CAMPSITE_ID", useUnmergedTree = true)
        .also { scrollListTo(hasTestTag("campsiteRow_$CAMPSITE_ID")) }

    private fun scrollListTo(matcher: SemanticsMatcher) {
        compose.onNodeWithTag("campsiteListScroll").performScrollToNode(matcher)
    }

    private class FirestoreSnapshots : AutoCloseable {
        private lateinit var campsiteListener: EventListener<QuerySnapshot>
        private lateinit var lotteryListener: EventListener<QuerySnapshot>
        private lateinit var scheduleListener: EventListener<QuerySnapshot>
        private val db = mockk<FirebaseFirestore>()
        val lotteries: LotteryRepository
        val campsites: CampsiteRepository

        init {
            val campsiteQuery = mockk<CollectionReference>()
            val lotteryQuery = mockk<Query>()
            val scheduleQuery = mockk<CollectionReference>()
            val registration = mockk<ListenerRegistration>(relaxed = true)
            every { db.collection("campsites") } returns campsiteQuery
            every { db.collectionGroup("lottery") } returns lotteryQuery
            every { db.collection("bookingSchedules") } returns scheduleQuery
            every { campsiteQuery.addSnapshotListener(any<EventListener<QuerySnapshot>>()) } answers {
                campsiteListener = firstArg()
                registration
            }
            every { lotteryQuery.addSnapshotListener(any<EventListener<QuerySnapshot>>()) } answers {
                lotteryListener = firstArg()
                registration
            }
            every { scheduleQuery.addSnapshotListener(MetadataChanges.INCLUDE, any<EventListener<QuerySnapshot>>()) } answers {
                scheduleListener = secondArg()
                registration
            }
            var repository: CampsiteRepository? = null
            lotteries = LotteryRepository(db, campsiteLookup = { id -> repository?.findCampsite(id) })
            campsites = CampsiteRepository(db, sharedLotteryRepository = lotteries)
            repository = campsites
        }

        fun campsite(occupancy: Int) {
            val own = Campsite(
                name = CAMPSITE_ID, ownerID = OWNER_ID, occupancy = occupancy,
                location = CampsiteLocation("Canmore, AB", GeoPoint(51.1, -115.4))
            )
            val other = Campsite(
                name = OTHER_CAMPSITE_ID, ownerID = "other-owner", occupancy = 4,
                location = CampsiteLocation("Calgary, AB", GeoPoint(51.0, -114.1))
            )
            campsiteListener.onEvent(snapshot(campsiteDocument(own), campsiteDocument(other)), null)
        }

        private fun campsiteDocument(model: Campsite): DocumentSnapshot =
            mockk {
                every { id } returns model.name
                every { toObject(Campsite::class.java) } returns model
            }

        fun lottery(
            waitlistCount: Int,
            drawn: Boolean = false,
            campsiteIds: List<String> = listOf(CAMPSITE_ID),
            registrationEnd: LocalDateTime = LocalDateTime.now(AlbertaTime.zone).plusDays(1)
        ) {
            val now = LocalDateTime.now(AlbertaTime.zone)
            val documents = campsiteIds.map { campsiteId ->
                val campsiteRef = mockk<DocumentReference> {
                    every { id } returns campsiteId
                }
                val collection = mockk<CollectionReference> {
                    every { parent } returns campsiteRef
                }
                val reference = mockk<DocumentReference> {
                    every { parent } returns collection
                }
                val document = document("current", mapOf(
                    "id" to LOTTERY_ID, "ownerId" to OWNER_ID, "campsiteIds" to campsiteIds,
                    "isPrimary" to (campsiteId == campsiteIds.first()),
                    "waitlist" to List(waitlistCount) { "guest-$it" }, "waitlistCapacity" to 5L, "drawn" to drawn,
                    "registrationStart" to now.minusDays(1).toString(), "registrationEnd" to registrationEnd.toString()
                ))
                every { document.reference } returns reference
                document
            }
            lotteryListener.onEvent(snapshot(*documents.toTypedArray()), null)
        }

        fun schedule(
            start: LocalDate,
            end: LocalDate,
            campsiteIds: List<String> = listOf(CAMPSITE_ID),
            overrides: Map<String, Pair<LocalDateTime, LocalDateTime>> = emptyMap(),
            includeOlderSchedule: Boolean = false
        ) {
            val active = document(LOTTERY_ID, mapOf(
                "lotteryId" to LOTTERY_ID, "ownerId" to OWNER_ID, "campsiteIds" to campsiteIds,
                "bookingStart" to start.atStartOfDay().toString(), "bookingEnd" to end.atStartOfDay().toString(),
                "campsitePeriods" to overrides.mapValues { (_, dates) ->
                    mapOf("start" to dates.first.toString(), "end" to dates.second.toString())
                }
            ))
            val schedules = if (includeOlderSchedule) {
                val older = document("previous-lottery", mapOf(
                    "lotteryId" to "previous-lottery", "ownerId" to OWNER_ID, "campsiteIds" to campsiteIds,
                    "bookingStart" to start.minusDays(10).atStartOfDay().toString(),
                    "bookingEnd" to start.minusDays(5).atStartOfDay().toString()
                ))
                snapshot(older, active)
            } else snapshot(active)
            scheduleListener.onEvent(schedules, null)
        }

        private fun document(documentId: String, fields: Map<String, Any>): DocumentSnapshot {
            val document = mockk<DocumentSnapshot>()
            every { document.id } returns documentId
            every { document.exists() } returns true
            every { document.contains(any<String>()) } answers { fields.containsKey(firstArg<String>()) }
            every { document.get(any<String>()) } answers { fields[firstArg<String>()] }
            every { document.getString(any<String>()) } answers { fields[firstArg<String>()] as? String }
            every { document.getLong(any<String>()) } answers { fields[firstArg<String>()] as? Long }
            every { document.getBoolean(any<String>()) } answers { fields[firstArg<String>()] as? Boolean }
            return document
        }

        private fun snapshot(vararg entries: DocumentSnapshot): QuerySnapshot {
            val snapshotMetadata = mockk<SnapshotMetadata> {
                every { isFromCache } returns false
                every { hasPendingWrites() } returns false
            }
            return mockk {
                every { documents } returns entries.toList()
                every { metadata } returns snapshotMetadata
            }
        }

        override fun close() {
            campsites.close()
            lotteries.close()
        }
    }

    companion object {
        private const val CAMPSITE_ID = "Pine Ridge"
        private const val OTHER_CAMPSITE_ID = "Lake View"
        private const val OWNER_ID = "owner"
        private const val LOTTERY_ID = "lottery"
    }
}
