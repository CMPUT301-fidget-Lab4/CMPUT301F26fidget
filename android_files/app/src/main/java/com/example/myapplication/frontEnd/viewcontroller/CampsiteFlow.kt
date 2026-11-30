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
import com.example.myapplication.frontEnd.screens.campsiteViews.CampsiteDetailsScreen
import com.example.myapplication.frontEnd.screens.campsiteViews.CampsiteFeedbackSection
import com.example.myapplication.frontEnd.screens.campsiteViews.CampsiteListScreen
import com.example.myapplication.frontEnd.screens.campsiteViews.EditCampsiteScreen
import com.example.myapplication.frontEnd.screens.campsiteViews.RegisterCampsiteScreen
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AppLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDateTime

/**
 * Binds the campsite destination to a controller scoped to the current profile and repositories.
 *
 * @param ownedOnly Limits the ordinary catalog flow to campsites owned by the current profile.
 * @param onBack Returns control to the parent navigation graph.
 * @param reviewCampsiteName Opens only the feedback page when supplied.
 * @param initialCampsiteName Starts the catalog flow at this campsite's details when supplied.
 */
@Composable
internal fun CampsiteRoute(
    user: User?,
    ownedOnly: Boolean,
    campsiteRepository: CampsiteRepository,
    lotteryRepository: LotteryRepository,
    userRepository: UserRepository,
    feedbackRepository: FeedbackRepository?,
    onBack: () -> Unit,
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
            CampsiteFlow(controller, user, ownedOnly, onBack, initialCampsiteName)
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

/** In-feature screens remembered within a single campsite graph destination. */
private enum class CampsiteStep { LIST, DETAILS, EDIT, REGISTER }

/**
 * Coordinates the catalog, details, and campsite forms within one navigation entry.
 *
 * The public catalog enables name search, shared filters, and a map. Opening a row or pin
 * shows details. The saved state holder retains catalog filters and scroll position while
 * the user visits details or the registration form. The screen callbacks delegate validation
 * and repository work to [CampsiteController].
 *
 * @param ownedOnly Selects the owner's catalog when true and the public catalog when false.
 * @param onBack Leaves the root graph entry from the catalog or from QR-opened details.
 * @param initialCampsiteName Opens details directly when supplied by the QR scanner.
 */
@Composable
private fun CampsiteFlow(
    controller: CampsiteController,
    user: User?,
    ownedOnly: Boolean,
    onBack: () -> Unit,
    initialCampsiteName: String?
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
                enableSearch = !ownedOnly
            )
        }
        CampsiteStep.DETAILS -> screenState.SaveableStateProvider(CampsiteStep.DETAILS.name) {
            CampsiteDetailsStep(
                campsiteName = campsiteName,
                user = user,
                controller = controller,
                onBack = returnToList,
                onEditCampsite = { step = CampsiteStep.EDIT }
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
    onEditCampsite: (String) -> Unit = {}
) {
    val snapshot by controller.snapshots.collectAsState()
    val lotterySnapshot = controller.lotterySnapshots?.collectAsState()?.value
    val (campsite, waitlist, canEdit) = controller.detailsState(snapshot, lotterySnapshot, campsiteName, user)
    DisposableEffect(controller, campsiteName, user?.deviceID) {
        onDispose { controller.clearWaitlist() }
    }
    SideEffect { controller.reconcileWaitlist(campsite, user) }

    CampsiteDetailsScreen(
        campsite = campsite,
        waitlist = waitlist,
        onBack = onBack,
        onWaitlistAction = { action -> controller.changeWaitlist(action, campsiteName, user, waitlist?.lotteryId) },
        onEdit = if (canEdit) { { onEditCampsite(campsiteName) } } else null,
        onPhotoChosen = if (canEdit) { { photo -> controller.updatePhoto(campsiteName, user, photo) } } else null,
        feedback = if (campsite != null && controller.hasFeedback) {
            { CampsiteFeedbackStep(campsiteName, user, controller, canEdit) }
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

/**
 * Coordinates one active form write in a composition-scoped coroutine.
 *
 * @param fallback Message shown when a failed write supplies no error text.
 * @param onSaved Invoked after the submitted write completes successfully.
 * @param content Receives the saving flag, current error, and a guarded callback for a suspend write.
 */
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

/**
 * Binds live feedback and its actions to the campsite and viewer on screen.
 *
 * Disposes feedback listeners when the section leaves composition. While a future check-in
 * is known, a coroutine reevaluates eligibility when that time arrives.
 */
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
