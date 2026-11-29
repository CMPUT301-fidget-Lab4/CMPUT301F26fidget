package com.example.myapplication.frontEnd.viewcontroller

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Opens the campsite flow and gives its screens a shared controller for this signed-in account. */
@Composable
internal fun CampsiteRoute(
    user: User?,
    ownedOnly: Boolean,
    campsiteRepository: CampsiteRepository,
    lotteryRepository: LotteryRepository,
    userRepository: UserRepository,
    feedbackRepository: FeedbackRepository?,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val controller = remember(context, user?.deviceID, campsiteRepository, lotteryRepository, userRepository, feedbackRepository) {
        CampsiteController(
            campsiteRepository = campsiteRepository,
            geocoder = AndroidAddressGeocoder(context),
            lotteryRepository = lotteryRepository,
            feedbackRepository = feedbackRepository,
            findUser = userRepository::findUser
        )
    }
    key(user?.deviceID) {
        CampsiteFlow(controller, user, ownedOnly, onBack)
    }
}

private enum class CampsiteStep { LIST, DETAILS, EDIT, REGISTER }

/**
 * Connects the campsite screens. Both dashboard buttons start at LIST. A row opens DETAILS,
 * Edit opens EDIT for that same campsite, and Register opens REGISTER from the list.
 * Back returns to the preceding screen, keeping the list's filters and scroll position.
 * Screen callbacks call [CampsiteController] for validation and repository work.
 *
 * @param ownedOnly True for “View my campsites”. False for “Search for campsites”.
 * @param onBack Returns from the list to the dashboard.
 */
@Composable
private fun CampsiteFlow(
    controller: CampsiteController,
    user: User?,
    ownedOnly: Boolean,
    onBack: () -> Unit
) {
    var step by rememberSaveable { mutableStateOf(CampsiteStep.LIST) }
    var campsiteName by rememberSaveable { mutableStateOf("") }
    val screenState = rememberSaveableStateHolder()
    val returnToList: () -> Unit = {
        screenState.removeState(CampsiteStep.DETAILS.name)
        step = CampsiteStep.LIST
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
            CampsiteListScreen(
                campsites = controller.visibleCampsites(user, ownedOnly),
                currentLottery = controller::currentLottery,
                bookingSchedules = controller.bookingSchedules,
                onRetrySchedules = controller::retryBookingSchedules,
                onOpenCampsite = { name ->
                    campsiteName = name
                    step = CampsiteStep.DETAILS
                },
                onRegisterCampsite = if (controller.canRegister(user)) {
                    { step = CampsiteStep.REGISTER }
                } else null,
                onBack = onBack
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
    val campsite = controller.findCampsite(campsiteName)
    val waitlist = controller.waitlistState(campsite, user)
    val canEdit = controller.isOwner(campsite, user)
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
            { CampsiteFeedbackStep(campsiteName, user, controller) }
        } else null
    )
}

/** Sends editor input to the controller and returns to details after a successful save. */
@Composable
internal fun EditCampsiteStep(campsiteName: String, user: User?, controller: CampsiteController, onBack: () -> Unit) {
    CampsiteFormSubmission("Could not save the campsite. Try again.", onBack) { isSaving, errorMessage, submit ->
        EditCampsiteScreen(
            campsite = controller.editableCampsite(campsiteName, user),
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
private fun CampsiteFeedbackStep(campsiteName: String, user: User?, controller: CampsiteController) {
    val feedback = remember(controller, campsiteName, user?.deviceID, user?.userType) {
        controller.feedbackFor(campsiteName, user)
    } ?: return

    DisposableEffect(feedback) {
        val stopObserving = feedback.observe()
        onDispose { stopObserving() }
    }
    key(campsiteName, user?.deviceID) {
        CampsiteFeedbackSection(
            state = feedback.state,
            onSubmitRating = if (feedback.canSubmit) feedback::submitRating else null,
            onSubmitReview = if (feedback.canSubmit) feedback::submitReview else null,
            onRemoveRating = if (feedback.canModerate) feedback::removeRating else null,
            onRemoveReview = if (feedback.canModerate) feedback::removeReview else null
        )
    }
}
