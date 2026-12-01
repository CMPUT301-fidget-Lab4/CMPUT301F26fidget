package com.example.myapplication.frontEnd.viewcontroller

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.example.myapplication.core.datetime.AlbertaTime
import com.example.myapplication.data.firebase.CampsiteRepository
import com.example.myapplication.data.firebase.FeedbackRepository
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.data.firebase.UserRepository
import com.example.myapplication.data.geocoding.AndroidAddressGeocoder
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.campsiteViews.CampsiteCoHostSection
import com.example.myapplication.frontEnd.screens.campsiteViews.CampsiteCoHostManagementActions
import com.example.myapplication.frontEnd.screens.campsiteViews.CampsiteDetailsScreen
import com.example.myapplication.frontEnd.screens.campsiteViews.CampsiteFeedbackSection
import com.example.myapplication.frontEnd.screens.campsiteViews.CampsiteListScreen
import com.example.myapplication.frontEnd.screens.campsiteViews.EditCampsiteScreen
import com.example.myapplication.frontEnd.screens.campsiteViews.RegisterCampsiteScreen
import com.example.myapplication.frontEnd.screens.campsiteViews.coHostAvailabilityTime
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AppLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDateTime

/** Opens the campsite flow and gives its screens a shared controller for this signed-in account. */
@Composable
internal fun CampsiteRoute(
    user: User?,
    ownedOnly: Boolean,
    campsiteRepository: CampsiteRepository,
    lotteryRepository: LotteryRepository,
    userRepository: UserRepository,
    feedbackRepository: FeedbackRepository?,
    onBack: () -> Unit,
    onAdminImageView: () -> Unit,
    reviewCampsiteName: String? = null,
    initialCampsiteName: String? = null
) {
    val context = LocalContext.current
    val profiles = if (feedbackRepository != null) userRepository.userSnapshots.collectAsState() else null
    val controller = remember(context, user?.deviceID, campsiteRepository, lotteryRepository, userRepository, feedbackRepository) {
        CampsiteController(
            campsiteRepository = campsiteRepository,
            geocoder = AndroidAddressGeocoder(context),
            lotteryRepository = lotteryRepository,
            feedbackRepository = feedbackRepository,
            findUser = { id -> profiles?.value?.findUser(id) }
        )
    }
    key(user?.deviceID) {
        if (reviewCampsiteName == null) {
            CampsiteFlow(controller, user, ownedOnly, onBack, initialCampsiteName, onAdminImageView, user)
        } else {
            CampsiteReviewPage(reviewCampsiteName, user, controller, onBack)
        }
    }
}

/** Opens the existing campsite feedback section directly from a reservation. */
@Composable
private fun CampsiteReviewPage(campsiteName: String, user: User?, controller: CampsiteController, onBack: () -> Unit) {
    val snapshot by controller.snapshots.collectAsState()
    AdaptiveContent(maxWidth = AppLayout.FormWidth) {
        Column(
            Modifier.fillMaxSize().padding(AppLayout.Medium),
            verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
        ) {
            Text(campsiteName, style = MaterialTheme.typography.headlineSmall)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                val campsite = snapshot.campsitesMap[campsiteName]
                if (campsite != null && controller.hasFeedback) {
                    CampsiteFeedbackStep(campsiteName, user, controller, controller.canManageCampsite(campsite, user))
                } else {
                    Text("Campsite feedback is unavailable.")
                }
            }
            Button(onClick = onBack) { Text("Back") }
        }
    }
}

private enum class CampsiteStep { LIST, DETAILS, EDIT, REGISTER }

/**
 * Connects the campsite screens. Both dashboard entries start at LIST with name search, filters,
 * and a map scoped to the route's campsites. Selecting a campsite from a row or pin opens DETAILS.
 * Edit opens EDIT for that same campsite, and Register opens REGISTER from the list.
 * Back returns to the preceding screen, keeping the list's filters and scroll position.
 * Screen callbacks call [CampsiteController] for validation and repository work.
 *
 * @param ownedOnly True for “View my campsites”. False for “Search for campsites”.
 * @param onBack Returns from the list to the dashboard.
 * @param initialCampsiteName Opens details directly when supplied by the QR scanner.
 */
@Composable
private fun CampsiteFlow(
    controller: CampsiteController,
    user: User?,
    ownedOnly: Boolean,
    onBack: () -> Unit,
    initialCampsiteName: String?,
    onAdminImageView: () -> Unit,
    currentUser: User?
) {
    var step by rememberSaveable(initialCampsiteName) {
        mutableStateOf(if (initialCampsiteName == null) CampsiteStep.LIST else CampsiteStep.DETAILS)
    }
    var campsiteName by rememberSaveable(initialCampsiteName) { mutableStateOf(initialCampsiteName.orEmpty()) }
    val screenState = rememberSaveableStateHolder()
    val returnToList: () -> Unit = {
        if (initialCampsiteName != null) {
            onBack()
        } else {
            screenState.removeState(CampsiteStep.DETAILS.name)
            step = CampsiteStep.LIST
        }
    }
    val returnToDetails: () -> Unit = { step = CampsiteStep.DETAILS }
    val goBack = when (step) {
        CampsiteStep.LIST -> onBack
        CampsiteStep.DETAILS, CampsiteStep.REGISTER -> returnToList
        CampsiteStep.EDIT -> returnToDetails
    }
    BackHandler(enabled = step != CampsiteStep.LIST, onBack = goBack)

    when (step) {
        CampsiteStep.LIST -> screenState.SaveableStateProvider(CampsiteStep.LIST.name) {
            val snapshot by controller.snapshots.collectAsState()
            val list = controller.listState(snapshot, user, ownedOnly)
            CampsiteListScreen(
                campsites = list.campsites,
                currentLottery = controller::currentLottery,
                bookingSchedules = list.bookingSchedules,
                onRetrySchedules = controller::retryBookingSchedules,
                onOpenCampsite = { name ->
                    campsiteName = name
                    step = CampsiteStep.DETAILS
                },
                onRegisterCampsite = if (controller.canRegister(user)) {
                    { step = CampsiteStep.REGISTER }
                } else null,
                onBack = onBack,
                onAdminImageView = onAdminImageView,
                currentUser = currentUser,
                enableSearch = true
            )
        }
        CampsiteStep.DETAILS -> screenState.SaveableStateProvider(CampsiteStep.DETAILS.name) {
            CampsiteDetailsStep(
                campsiteName = campsiteName,
                user = user,
                controller = controller,
                onBack = returnToList,
                onEditCampsite = { step = CampsiteStep.EDIT },
                onDeleted = returnToList
            )
        }
        CampsiteStep.EDIT -> EditCampsiteStep(campsiteName, user, controller, returnToDetails)
        CampsiteStep.REGISTER -> RegisterCampsiteStep(user, controller, returnToList)
    }
}

/**
 * Binds the selected campsite and its actions to the details screen.
 * [CampsiteWaitlistStatus] tells the screen which button or message to show.
 * [CampsiteWaitlistAction] tells the controller which button the user tapped. The
 * controller checks the displayed lottery ID before sending the request.
 */
@Composable
internal fun CampsiteDetailsStep(
    campsiteName: String,
    user: User?,
    controller: CampsiteController,
    onBack: () -> Unit,
    onEditCampsite: (String) -> Unit = {},
    onDeleted: () -> Unit = {}
) {

    var deleteError by remember(campsiteName) { mutableStateOf<String?>(null) }

    val snapshot by controller.snapshots.collectAsState()
    val lotterySnapshot = controller.lotterySnapshots?.collectAsState()?.value
    val lottery = snapshot.campsitesMap[campsiteName]?.let(controller::currentLottery)
    val deadline = lottery?.takeIf { it.acceptsCoHosts }?.period?.registrationStart
    val now = coHostAvailabilityTime(listOfNotNull(deadline))
    val coHosting = controller.coHostingOptions(snapshot, lottery, user, now)
    val management = controller.coHostManagement(snapshot, lottery, campsiteName, user, now)
    val (campsite, waitlist, canEdit) = controller.detailsState(snapshot, lotterySnapshot, campsiteName, user)
    DisposableEffect(controller, campsiteName, user?.deviceID) {
        onDispose { controller.clearWaitlist() }
    }
    SideEffect { controller.reconcileWaitlist(campsite, user) }

    CampsiteDetailsScreen(
        campsite = campsite,
        waitlist = waitlist,
        lotteryTiming = lottery?.let { controller.lotteryTiming(snapshot.bookingSchedules, it, campsiteName) },
        onBack = onBack,
        onDelete = {
            deleteError = null
            controller.deleteCampsite(campsiteName, user).addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    onDeleted()
                } else {
                    deleteError = (task.exception as? IllegalStateException)?.message
                        ?: "Could not delete the campsite. Try again."
                }
            }
        },
        deleteError = deleteError,
        currentUser = user,
        onWaitlistAction = { action -> controller.changeWaitlist(action, campsiteName, user, waitlist?.lotteryId) },
        onEdit = if (canEdit) { { onEditCampsite(campsiteName) } } else null,
        onPhotoChosen = if (canEdit) { { photo -> controller.updatePhoto(campsiteName, user, photo) } } else null,
        feedback = if (campsite != null && controller.hasFeedback) {
            { CampsiteFeedbackStep(campsiteName, user, controller, canEdit) }
        } else null,
        coHosting = if (user != null) {
            {
                CampsiteCoHostSection(coHosting?.copy(contributed = coHosting.contributed.filterNot {
                    it.id == management?.campsiteId
                })) { options, selected, add ->
                    controller.changeCoHostedCampsites(user, options, selected, add)
                }
                CampsiteCoHostManagementActions(management) { scope, period ->
                    controller.changeCoHostManagement(user, scope, period)
                }
            }
        } else null
    )
}

/** Sends editor input to the controller and returns to details after a successful save. */
@Composable
internal fun EditCampsiteStep(campsiteName: String, user: User?, controller: CampsiteController, onBack: () -> Unit) {
    val snapshot by controller.snapshots.collectAsState()
    CampsiteFormSubmission("Could not save the campsite. Try again.", onBack) { isSaving, errorMessage, submit ->
        EditCampsiteScreen(
            campsite = snapshot.campsitesMap[campsiteName]?.takeIf { controller.canManageCampsite(it, user) },
            isSaving = isSaving,
            errorMessage = errorMessage,
            onSave = { address, description, occupancy, tags, policies ->
                submit { controller.saveCampsiteEdits(campsiteName, user, address, description, occupancy, tags, policies) }
            },
            onBack = onBack
        )
    }
}

/** Sends registration input to the controller and returns to the list after a successful save. */
@Composable
internal fun RegisterCampsiteStep(user: User?, controller: CampsiteController, onBack: () -> Unit) {
    CampsiteFormSubmission("Could not register the campsite. Try again.", onBack) { isSaving, errorMessage, submit ->
        RegisterCampsiteScreen(
            registrationUserId = user?.deviceID?.takeIf { controller.canRegister(user) },
            isSaving = isSaving,
            errorMessage = errorMessage,
            onSave = { draft -> submit { controller.registerCampsite(user, draft) } },
            onBack = onBack
        )
    }
}

/** Keeps the active form's save button and error message in sync with its controller request. */
@Composable
private fun CampsiteFormSubmission(
    fallback: String,
    onSaved: () -> Unit,
    content: @Composable (Boolean, String, (suspend () -> Unit) -> Unit) -> Unit
) {
    var errorMessage by rememberSaveable { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    content(isSaving, errorMessage) { save ->
        if (!isSaving) {
            errorMessage = ""
            isSaving = true
            scope.launch {
                try {
                    save()
                    onSaved()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    errorMessage = error.message ?: fallback
                } finally {
                    isSaving = false
                }
            }
        }
    }
}

/** Binds the feedback section and its draft fields to the campsite and viewer on screen. */
@Composable
private fun CampsiteFeedbackStep(campsiteName: String, user: User?, controller: CampsiteController, canReply: Boolean) {
    val feedback = remember(controller, campsiteName, user?.deviceID, user?.userType) {
        controller.feedbackFor(campsiteName, user)
    } ?: return

    DisposableEffect(feedback) {
        val stopObserving = feedback.observe()
        onDispose { stopObserving() }
    }
    LaunchedEffect(feedback, feedback.checkIn) {
        val checkIn = feedback.checkIn ?: return@LaunchedEffect
        while (true) {
            val remaining = Duration.between(LocalDateTime.now(AlbertaTime.zone), checkIn)
            if (remaining <= Duration.ZERO) break
            delay(remaining.coerceAtMost(Duration.ofMinutes(5)).toMillis().coerceAtLeast(1L))
        }
        feedback.refreshCheckIn()
    }
    key(campsiteName, user?.deviceID) {
        CampsiteFeedbackSection(
            state = feedback.state,
            viewerId = user?.deviceID,
            onSubmitFeedback = if (feedback.canSubmit) feedback::submitFeedback else null,
            onEditFeedback = if (feedback.canModerate) feedback::editFeedback else null,
            onSetReviewLike = if (user != null) feedback::setReviewLike else null,
            onSaveReviewReply = if (canReply) feedback::saveReviewReply else null
        )
    }
}
