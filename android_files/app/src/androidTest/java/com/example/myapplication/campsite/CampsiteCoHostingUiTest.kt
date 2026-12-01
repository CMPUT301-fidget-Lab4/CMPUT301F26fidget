package com.example.myapplication.campsite

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.core.datetime.AlbertaTime
import com.example.myapplication.data.firebase.BookingScheduleRepository
import com.example.myapplication.data.firebase.CampsiteRepository
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.features.booking.BookingSchedule
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.lottery.Registration
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.campsiteViews.CampsiteListScreen
import com.example.myapplication.frontEnd.viewcontroller.CampsiteController
import com.example.myapplication.frontEnd.viewcontroller.CampsiteDetailsStep
import com.google.android.gms.tasks.Tasks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.LocalDateTime
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class CampsiteCoHostingUiTest {
    @get:Rule val compose = createComposeRule()

    private val owner = User(userType = "campsite owner", deviceID = "contributor")
    private val host = User(userType = "campsite owner", deviceID = "host")
    private val now = LocalDateTime.now(AlbertaTime.zone)
    private val lottery = Lottery(
        id = "shared-draw",
        ownerId = host.deviceID,
        createdById = host.deviceID,
        period = Registration(now.plusDays(1), now.plusDays(2)),
        numWinners = 2,
        campsiteIds = listOf("Ridge", "Grove"),
        acceptsCoHosts = true,
        coHostedCampsiteIds = listOf("Grove")
    )
    private val ridge = Campsite(name = "Ridge", ownerID = host.deviceID, occupancy = 4).apply {
        lotteryCollection = listOf(lottery)
    }

    @Test
    fun searchShowsTheCoHostBadgeOnlyToOtherOwnersBeforeRegistration() {
        val viewer = mutableStateOf(owner)
        val summary = mutableStateOf(lottery)
        compose.setContent {
            CampsiteListScreen(
                campsites = mapOf("Ridge" to ridge),
                onOpenCampsite = {},
                onBack = {},
                currentLottery = { summary.value },
                enableSearch = true,
                onAdminImageView = {},
                currentUser = viewer.value
            )
        }
        compose.onNodeWithTag("campsiteListScroll").performScrollToNode(hasTestTag("campsiteRow_Ridge"))
        val badge = compose.onNodeWithTag("coHostOpportunity_Ridge", useUnmergedTree = true)
        badge.assertIsDisplayed()

        compose.runOnIdle { viewer.value = host }
        badge.assertDoesNotExist()
        compose.runOnIdle { viewer.value = User(userType = "entrant", deviceID = "camper") }
        badge.assertDoesNotExist()
        compose.runOnIdle {
            viewer.value = owner
            val extraSites = List(LotteryRepository.MAX_CO_HOSTED_LOTTERY_CAMPSITES - lottery.campsiteIds.size) {
                "Campsite $it"
            }
            val fullList = (lottery.campsiteIds + extraSites).associateWith { null }
            summary.value = lottery.copy(campsites = fullList)
        }
        badge.assertDoesNotExist()
        compose.runOnIdle {
            summary.value = lottery.copy(period = Registration(now.minusDays(1), now.plusDays(1)))
        }
        badge.assertDoesNotExist()
    }

    @Test
    fun detailsConfirmSelectedCampsitesAndReportPartialSuccess() {
        val stayStart = now.plusDays(3).toLocalDate().atStartOfDay()
        val stayEnd = stayStart.plusDays(2)
        val ownedSites = listOf("Meadow", "Brook", "Grove", "Booked", "Too Small").associateWith { name ->
            Campsite(name = name, ownerID = owner.deviceID, occupancy = if (name == "Too Small") 1 else 4)
        }
        val sites = ownedSites + ("Ridge" to ridge)
        val sharedSchedule = BookingSchedule(lottery, stayStart, stayEnd)
        val previousSchedule = BookingSchedule(
            Lottery(id = "previous", campsiteIds = listOf("Booked"), drawn = true), stayStart, stayEnd
        )
        val campsiteRepository = mockk<CampsiteRepository>()
        val snapshot = CampsiteRepository.Snapshot(
            sites, BookingScheduleRepository.Catalog(schedules = listOf(sharedSchedule, previousSchedule))
        )
        every { campsiteRepository.snapshots } returns MutableStateFlow(snapshot)
        every { campsiteRepository.findCampsite(any()) } answers { sites[firstArg<String>()] }
        val lotteryRepository = mockk<LotteryRepository>()
        every { lotteryRepository.snapshots } returns MutableStateFlow(
            LotteryRepository.Snapshot(allLotteries = mapOf(lottery.id to lottery), lotteriesLoaded = true)
        )
        every { lotteryRepository.availableCampsiteNames(owner, sites) } returns
            listOf("Meadow", "Brook", "Booked", "Too Small")
        every {
            lotteryRepository.changeCoHostedCampsite(owner, lottery.id, "Ridge", "Meadow", true, stayStart, stayEnd)
        } returns Tasks.forResult(null)
        every {
            lotteryRepository.changeCoHostedCampsite(owner, lottery.id, "Ridge", "Brook", true, stayStart, stayEnd)
        } returns Tasks.forException(IllegalStateException("This campsite already has an active lottery."))
        every {
            lotteryRepository.changeCoHostedCampsite(owner, lottery.id, "Ridge", "Grove", false, null, null)
        } returns Tasks.forResult(null)
        val controller = CampsiteController(campsiteRepository, mockk(), lotteryRepository)

        compose.setContent { CampsiteDetailsStep("Ridge", owner, controller, onBack = {}) }
        compose.onNodeWithTag("addMyCampsites").performScrollTo().performClick()
        compose.onNodeWithText("Booking times for selected campsites").assertIsDisplayed()
        compose.onNodeWithTag("coHostChoice_Booked").assertDoesNotExist()
        compose.onNodeWithTag("coHostChoice_Too Small").assertDoesNotExist()
        val confirm = compose.onNodeWithTag("confirmCoHostChange")
        confirm.assertIsNotEnabled()
        compose.onNodeWithTag("coHostChoice_Meadow").performClick()
        compose.onNodeWithTag("coHostChoice_Brook").performClick()
        confirm.performClick()
        val result = compose.onNodeWithTag("coHostChangeResult").performScrollTo()
        result.assertTextContains("Added Meadow.", substring = true)
        result.assertTextContains("Could not add Brook.", substring = true)
        verify(exactly = 1) {
            lotteryRepository.changeCoHostedCampsite(owner, lottery.id, "Ridge", "Meadow", true, stayStart, stayEnd)
            lotteryRepository.changeCoHostedCampsite(owner, lottery.id, "Ridge", "Brook", true, stayStart, stayEnd)
        }

        compose.onNodeWithTag("removeMyCampsites").performScrollTo().performClick()
        compose.onNodeWithTag("coHostChoice_Grove").performClick()
        confirm.performClick()
        compose.onNodeWithTag("coHostChangeResult").performScrollTo().assertTextContains("Removed Grove.")
        verify(exactly = 1) {
            lotteryRepository.changeCoHostedCampsite(owner, lottery.id, "Ridge", "Grove", false, null, null)
        }
    }

    @Test
    fun contributorCanEditFlexibleDatesAndLeaveBeforeRegistration() {
        val stayStart = now.plusDays(3).toLocalDate().atStartOfDay()
        val stayEnd = stayStart.plusDays(2)
        val grove = Campsite(name = "Grove", ownerID = owner.deviceID, occupancy = 4)
        val fixed = lottery
        val flexible = lottery.copy(allowsCustomCoHostPeriods = true)
        val sites = mapOf("Ridge" to ridge, "Grove" to grove)
        fun snapshot(listing: Lottery): CampsiteRepository.Snapshot =
            CampsiteRepository.Snapshot(
                sites + ("Grove" to grove.copyWithRelations(listOf(listing), emptyList())),
                BookingScheduleRepository.Catalog(schedules = listOf(BookingSchedule(listing, stayStart, stayEnd)))
            )
        val snapshots = MutableStateFlow(snapshot(fixed))
        val campsiteRepository = mockk<CampsiteRepository>()
        every { campsiteRepository.snapshots } returns snapshots
        every { campsiteRepository.findCampsite(any()) } answers { sites[firstArg<String>()] }
        val lotteryRepository = mockk<LotteryRepository>()
        every { lotteryRepository.snapshots } returns MutableStateFlow(LotteryRepository.Snapshot(lotteriesLoaded = true))
        every { lotteryRepository.availableCampsiteNames(owner, any()) } returns emptyList()
        every {
            lotteryRepository.updateCoHostedBookingPeriod(
                owner, lottery.id, "Ridge", BookingSchedule.Booking(campsiteId = "Grove", startDate = stayStart, endDate = stayEnd)
            )
        } returns Tasks.forResult(null)
        every { lotteryRepository.changeCoHostedCampsite(owner, lottery.id, "Ridge", "Grove", false) } returns Tasks.forResult(null)
        val controller = CampsiteController(campsiteRepository, mockk(), lotteryRepository)

        compose.setContent { CampsiteDetailsStep("Grove", owner, controller, onBack = {}) }
        compose.onNodeWithTag("editCoHostBookingTimes").assertDoesNotExist()
        compose.onNodeWithTag("leaveCoHostedLottery").assertExists()
        compose.runOnIdle { snapshots.value = snapshot(flexible) }
        compose.onNodeWithTag("editCoHostBookingTimes").performScrollTo().performClick()
        compose.onNodeWithTag("saveCoHostBookingTimes").performClick()
        compose.onNodeWithTag("coHostManagementResult").assertTextContains("Booking times updated.")
        compose.onNodeWithTag("leaveCoHostedLottery").performScrollTo().performClick()
        compose.onNodeWithTag("confirmLeaveCoHostedLottery").performClick()
        compose.onNodeWithTag("coHostManagementResult").assertTextContains("Your campsite left the lottery.")

        compose.runOnIdle {
            snapshots.value = snapshot(flexible.copy(period = Registration(now.minusDays(1), now.plusDays(1))))
        }
        compose.onNodeWithTag("editCoHostBookingTimes").assertDoesNotExist()
        compose.onNodeWithTag("leaveCoHostedLottery").assertDoesNotExist()
    }
}
