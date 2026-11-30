package com.example.myapplication.campsite

import android.text.format.DateFormat
import androidx.compose.material3.R as MaterialResources
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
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
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.myapplication.core.datetime.AlbertaTime
import com.example.myapplication.data.firebase.CampsiteRepository
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.data.firebase.UserRepository
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.viewcontroller.CampsiteRoute
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestore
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

/** Exercises the real campsite route and repositories using mocked Firestore listener snapshots. */
@RunWith(AndroidJUnit4::class)
class CampsiteSnapshotUiTest {
    @get:Rule val compose = createComposeRule()

    /** Streams live capacity, waitlist, draw, and booking data while the route remains mounted. */
    @Test
    fun mountedListAndDetailsReactToCampsiteLotteryAndScheduleUpdates() {
        FirestoreSnapshots().use { fixture ->
            val user = User(userType = "campsite owner", deviceID = OWNER_ID, campsiteIds = listOf(CAMPSITE_ID))
            val users = mockk<UserRepository>()
            compose.setContent {
                CampsiteRoute(user, true, fixture.campsites, fixture.lotteries, users, null, onBack = {})
            }

            compose.runOnIdle { fixture.campsite(4) }
            rowText("campsiteCapacity").assertTextEquals("Campsite capacity: 4 people")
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
            listNode("filterDate").performClick()
            selectDate(date)
            listNode("filterApply").performClick()
            val checking = "Checking date availability. Showing matches without date filtering."
            scrollListTo(hasText(checking))
            compose.onNodeWithText(checking).assertExists()

            compose.runOnIdle { fixture.schedule(date.minusDays(1), date.plusDays(2)) }
            scrollListTo(hasText("Displaying 1 campsites"))
            listNode("campsiteRow_$CAMPSITE_ID").assertExists()

            compose.runOnIdle { fixture.schedule(date.plusDays(2), date.plusDays(5)) }
            scrollListTo(hasText("Displaying 0 campsites"))
            compose.onNodeWithTag("campsiteRow_$CAMPSITE_ID").assertDoesNotExist()
        }
    }

    /**
     * Switches to text entry if needed, then enters a locale-formatted date and confirms it.
     *
     * @param date The date the filter should select.
     */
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
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog()), useUnmergedTree = true)
            .performTextReplacement(dateDigits)
        compose.onNodeWithText("OK").performScrollTo().performClick()
    }

    private fun listNode(tag: String) = compose.onNodeWithTag(tag).also { scrollListTo(hasTestTag(tag)) }

    /**
     * Scrolls the fixture row into view and locates an unmerged tagged child.
     *
     * @param tag The child tag prefix, before the campsite ID.
     * @return The matching semantics interaction.
     */
    private fun rowText(tag: String) = compose.onNodeWithTag("${tag}_$CAMPSITE_ID", useUnmergedTree = true)
        .also { scrollListTo(hasTestTag("campsiteRow_$CAMPSITE_ID")) }

    private fun scrollListTo(matcher: SemanticsMatcher) {
        compose.onNodeWithTag("campsiteListScroll").performScrollToNode(matcher)
    }

    /** Feeds captured listeners into real repositories so Compose receives normal merged model updates. */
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

        /** Publishes the single catalog record with the supplied occupancy. */
        fun campsite(occupancy: Int) {
            val model = Campsite(name = CAMPSITE_ID, ownerID = OWNER_ID, occupancy = occupancy)
            val document = mockk<DocumentSnapshot> {
                every { id } returns CAMPSITE_ID
                every { toObject(Campsite::class.java) } returns model
            }
            campsiteListener.onEvent(snapshot(document), null)
        }

        /** Publishes the current lottery copy with matching campsite identity and draw state. */
        fun lottery(waitlistCount: Int, drawn: Boolean = false) {
            val now = LocalDateTime.now(AlbertaTime.zone)
            val campsiteRef = mockk<DocumentReference> {
                every { id } returns CAMPSITE_ID
            }
            val collection = mockk<CollectionReference> {
                every { parent } returns campsiteRef
            }
            val reference = mockk<DocumentReference> {
                every { parent } returns collection
            }
            val document = document("current", mapOf(
                "id" to LOTTERY_ID, "ownerId" to OWNER_ID, "campsiteIds" to listOf(CAMPSITE_ID),
                "waitlist" to List(waitlistCount) { "guest-$it" }, "waitlistCapacity" to 5L, "drawn" to drawn,
                "registrationStart" to now.minusDays(1).toString(), "registrationEnd" to now.plusDays(1).toString()
            ))
            every { document.reference } returns reference
            lotteryListener.onEvent(snapshot(document), null)
        }

        /** Publishes a booking window that can satisfy or invalidate the active date filter. */
        fun schedule(start: LocalDate, end: LocalDate) {
            val document = document(LOTTERY_ID, mapOf(
                "lotteryId" to LOTTERY_ID, "ownerId" to OWNER_ID, "campsiteIds" to listOf(CAMPSITE_ID),
                "bookingStart" to start.atStartOfDay().toString(), "bookingEnd" to end.atStartOfDay().toString()
            ))
            scheduleListener.onEvent(snapshot(document), null)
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

        private fun snapshot(document: DocumentSnapshot): QuerySnapshot {
            val snapshotMetadata = mockk<SnapshotMetadata> {
                every { isFromCache } returns false
                every { hasPendingWrites() } returns false
            }
            return mockk {
                every { documents } returns listOf(document)
                every { metadata } returns snapshotMetadata
            }
        }

        /** Closes both repositories and their registered listeners. */
        override fun close() {
            campsites.close()
            lotteries.close()
        }
    }

    /** IDs shared by the fake Firestore documents and Compose node assertions. */
    companion object {
        private const val CAMPSITE_ID = "Pine Ridge"
        private const val OWNER_ID = "owner"
        private const val LOTTERY_ID = "lottery"
    }
}
