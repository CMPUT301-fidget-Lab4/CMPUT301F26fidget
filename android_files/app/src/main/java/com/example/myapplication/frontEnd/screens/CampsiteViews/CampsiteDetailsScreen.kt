package com.example.myapplication.frontEnd.screens.campsiteViews

import android.graphics.Bitmap
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.lottery.JoinWaitlistResult
import com.example.myapplication.frontEnd.screens.LotteryViews.lotteryInfoDateFormat
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AppLayout
import com.example.myapplication.frontEnd.viewcontroller.CampsiteWaitlistAction
import com.example.myapplication.frontEnd.viewcontroller.CampsiteWaitlistState
import com.example.myapplication.frontEnd.viewcontroller.CampsiteWaitlistStatus
import com.example.myapplication.frontEnd.viewcontroller.CampsiteLotteryTiming
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.example.myapplication.features.profile.User

/**
 * Displays the campsite selected from either list. The route supplies [campsite] and the actions
 * available to the current user. A missing campsite displays a message and a Back button.
 *
 * When [waitlist] has status [CampsiteWaitlistStatus.OPEN], the screen displays Join Waitlist.
 * Tapping it invokes [onWaitlistAction] with [CampsiteWaitlistAction.JOIN]. The campsite
 * controller rechecks the displayed lottery and the viewer's eligibility before requesting entry.
 *
 * @param feedback Optional ratings and reviews shown below the campsite's details.
 * @param onEdit Opens editing when the viewer can manage the campsite.
 * @param onPhotoChosen Receives the processed photo when the viewer can replace it.
 * @param onBack Returns to the previous destination.
 */
@Composable
internal fun CampsiteDetailsScreen(
    campsite: Campsite?,
    waitlist: CampsiteWaitlistState?,
    onBack: () -> Unit,
    onWaitlistAction: (CampsiteWaitlistAction) -> Unit,
    feedback: (@Composable () -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    onPhotoChosen: ((String) -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    currentUser: User?,
    coHosting: (@Composable () -> Unit)? = null,
    deleteError: String? = null,
    lotteryTiming: CampsiteLotteryTiming? = null
) = AdaptiveContent {

    var showDeleteWarning by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(AppLayout.Medium),
        verticalArrangement = Arrangement.Top,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {

        if (campsite == null) {
            Text(
                text = "Campsite not found",
                modifier = Modifier.testTag("campsiteNotFound")
            )
        }

        else {

            CampsiteDetails(campsite, onEdit, onPhotoChosen, showRating = feedback == null)
            Spacer(modifier = Modifier.height(AppLayout.Medium))
            CampsiteLotteryCard(
                inLottery = campsite.inLottery,
                timing = lotteryTiming,
                waitlist = waitlist,
                onWaitlistAction = onWaitlistAction,
                coHosting = coHosting
            )
            feedback?.invoke()

            Spacer(modifier = Modifier.height(AppLayout.Medium))
            CampsiteQrCode(campsite.name)

            if (currentUser != null && currentUser.userType == "admin") {
                if (onDelete != null) {
                    Spacer(Modifier.height(AppLayout.Medium))
                    Button(onClick = { showDeleteWarning = true }, modifier = Modifier.testTag("deleteCampsiteButton"),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Red, contentColor = Color.White)) {
                        Text("Delete Campsite")
                    }
                }
                if (deleteError != null) {
                    Text(deleteError, color = MaterialTheme.colorScheme.error)
                }
                if (showDeleteWarning) {
                    AlertDialog(
                        onDismissRequest = { showDeleteWarning = false },
                        title = { Text("Delete Campsite?") },
                        text = { Text("This action cannot be undone.") },
                        confirmButton = {
                            TextButton(onClick = { showDeleteWarning = false; onDelete?.invoke() },
                                modifier = Modifier.testTag("confirmDeleteCampsite")) { Text("Confirm") }
                        },
                        dismissButton = {
                            TextButton(onClick = { showDeleteWarning = false },
                                modifier = Modifier.testTag("cancelCampsiteDelete")) { Text("Cancel") }
                        }
                    )
                }

            }
        }

        Spacer(modifier = Modifier.height(AppLayout.Medium))

        Button(
            onClick = onBack,
            modifier = Modifier.testTag(
                "returnFromCampsiteDetails"
            )
        ) {
            Text("Back")
        }
    }
}

@Composable
private fun CampsiteLotteryCard(
    inLottery: Boolean,
    timing: CampsiteLotteryTiming?,
    waitlist: CampsiteWaitlistState?,
    onWaitlistAction: (CampsiteWaitlistAction) -> Unit,
    coHosting: (@Composable () -> Unit)?
) {
    val showWaitlist = waitlist != null &&
        (waitlist.status != CampsiteWaitlistStatus.UNAVAILABLE || waitlist.joinResult != null)
    OutlinedCard(modifier = Modifier.fillMaxWidth().testTag("campsiteLotteryCard")) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(AppLayout.Medium),
            verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Lottery", style = MaterialTheme.typography.titleMedium)
                if (timing != null) {
                    Text("Alberta time", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (timing != null) {
                Text("Booking times", style = MaterialTheme.typography.titleSmall)
                val booking = timing.bookingPeriod
                if (booking != null) {
                    LotteryTime("Starts", booking.startDate.format(lotteryInfoDateFormat), "campsiteBookingStarts")
                    LotteryTime("Ends", booking.endDate.format(lotteryInfoDateFormat), "campsiteBookingEnds")
                } else {
                    Text(
                        if (timing.checkingBookingTimes) "Loading booking times…" else "Booking times are unavailable.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                HorizontalDivider()
                LotteryTime("Registration ends", timing.registrationEnd.format(lotteryInfoDateFormat),
                    "campsiteRegistrationEnds")
            } else if (!showWaitlist || (inLottery && waitlist?.status == CampsiteWaitlistStatus.LOADING)) {
                Text(
                    if (inLottery) "This campsite is in a lottery" else "This campsite is not in a lottery right now",
                    modifier = Modifier.testTag("campsiteDetailsLottery")
                )
            }
            if (showWaitlist && waitlist != null) CampsiteWaitlist(waitlist, onWaitlistAction)
            coHosting?.invoke()
        }
    }
}

@Composable
private fun LotteryTime(label: String, formattedTime: String, tag: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(formattedTime, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(tag))
    }
}

/**
 * Renders the status and latest result supplied by the controller. The Join and Leave buttons send
 * [onAction] the corresponding [CampsiteWaitlistAction] when [CampsiteWaitlistState.actionEnabled] is true.
 */
@Composable
private fun CampsiteWaitlist(
    state: CampsiteWaitlistState,
    onAction: (CampsiteWaitlistAction) -> Unit
) {
    when (state.status) {
        CampsiteWaitlistStatus.LOADING -> {
            CircularProgressIndicator(modifier = Modifier.testTag("lotteryLoadingIndicator"))
        }
        CampsiteWaitlistStatus.JOINED -> {
            Text("You are on the waitlist.", modifier = Modifier.testTag("alreadyOnWaitlist"))
            if (state.canChangeMembership) {
                OutlinedButton(
                    enabled = state.actionEnabled,
                    modifier = Modifier.testTag("leaveWaitlistButton"),
                    onClick = { onAction(CampsiteWaitlistAction.LEAVE) }
                ) {
                    Text(if (state.pending == CampsiteWaitlistAction.LEAVE) "Leaving..." else "Leave waitlist")
                }
            }
        }
        CampsiteWaitlistStatus.OPEN -> {
            Button(
                enabled = state.actionEnabled,
                modifier = Modifier.testTag("joinWaitlistButton"),
                onClick = { onAction(CampsiteWaitlistAction.JOIN) }
            ) {
                Text(if (state.pending == CampsiteWaitlistAction.JOIN) "Joining..." else "Join Waitlist")
            }
        }
        CampsiteWaitlistStatus.LOAD_FAILED -> WaitlistStatus("Could not load lottery details.")
        CampsiteWaitlistStatus.UNAVAILABLE -> WaitlistStatus("Lottery details are unavailable.")
        CampsiteWaitlistStatus.DRAWN -> WaitlistStatus("The lottery has already been drawn.")
        CampsiteWaitlistStatus.NOT_OPEN -> WaitlistStatus("Waitlist registration has not opened yet.")
        CampsiteWaitlistStatus.CLOSED -> WaitlistStatus("Waitlist registration has closed.")
        CampsiteWaitlistStatus.FULL -> WaitlistStatus("The waitlist is full.")
        CampsiteWaitlistStatus.INELIGIBLE -> WaitlistStatus("You are not eligible to join this lottery's waitlist.")
    }

    if (state.refreshFailed) {
        Text("Lottery details could not refresh. Showing the last loaded details.")
    }

    state.leaveResult?.let { success ->
        Spacer(modifier = Modifier.height(AppLayout.Small))
        val message = if (success) {
            "You have left this lottery's waitlist."
        } else {
            "Could not leave the waitlist. It may have been drawn or changed. Please try again."
        }
        Text(message, modifier = Modifier.testTag("waitlistLeaveMessage"))
    }

    state.joinResult?.let { result ->
        Spacer(modifier = Modifier.height(AppLayout.Small))
        val message = when (result) {
            JoinWaitlistResult.JOINED -> "Successfully joined the waitlist."
            JoinWaitlistResult.LISTING_CHANGED -> "This listing changed. Review the current lottery before joining."
            JoinWaitlistResult.INELIGIBLE -> "Could not join. The waitlist may be full, closed, or already joined."
            JoinWaitlistResult.FAILED -> "Could not save your entry. Try again."
        }
        Text(message, modifier = Modifier.testTag("waitlistJoinMessage"))
    }
}

/**
 * Displays a waitlist status message with the shared status test tag.
 *
 * @param message Text explaining the current waitlist status.
 */
@Composable
private fun WaitlistStatus(message: String) {
    Text(message, modifier = Modifier.testTag("waitlistStatus"))
}

/**
 * Displays the campsite photo, location, amenities, occupancy, and rating.
 * Tags and rules appear when the campsite supplies them.
 *
 * @param campsite Campsite whose listing details are displayed.
 */
@Composable
private fun CampsiteDetails(
    campsite: Campsite,
    onEdit: (() -> Unit)?,
    onPhotoChosen: ((String) -> Unit)?,
    showRating: Boolean
) {

    val photo = rememberCampsitePhoto(campsite.photo)

    Text(
        text = campsite.name,
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.testTag("campsiteDetailsName")
    )

    if (onEdit != null) {
        Spacer(Modifier.height(AppLayout.Small))
        Button(onClick = onEdit, modifier = Modifier.testTag("editCampsiteButton")) {
            Text("Edit campsite")
        }
    }

    Spacer(modifier = Modifier.height(AppLayout.Medium))

    Box(
        modifier = Modifier.fillMaxWidth().animateContentSize(),
        contentAlignment = Alignment.Center
    ) {
        when (photo) {
            CampsitePhotoState.Loading -> Text("Loading photo...")
            CampsitePhotoState.Unavailable -> Text(
                text = "No photo",
                modifier = Modifier.testTag("campsiteDetailsNoPhoto")
            )
            is CampsitePhotoState.Ready -> CampsitePhoto(photo.bitmap, campsite.name)
        }
    }

    if (onPhotoChosen != null) {
        Spacer(Modifier.height(AppLayout.Small))
        CampsitePhotoPicker(photo = campsite.photo, onPhotoChosen = onPhotoChosen, showPreview = false)
    }

    Spacer(modifier = Modifier.height(AppLayout.Medium))

    DetailRow(
        label = "Location",
        value = campsite.location?.address
            ?.ifBlank { "Not provided" }
            ?: "Not provided",
        tag = "campsiteDetailsAddress"
    )

    DetailRow(
        label = "Description (amenities)",
        value = campsite.description.ifBlank {
            "Not provided"
        },
        tag = "campsiteDetailsDescription"
    )

    DetailRow(
        label = "Maximum occupancy",
        value = campsite.occupancy.toString(),
        tag = "campsiteDetailsOccupancy"
    )

    if (showRating) {
        DetailRow(
            label = "Rating",
            value = if (campsite.rating > 0.0) formatCampsiteRating(campsite.rating) else "No ratings yet",
            tag = "campsiteDetailsRating"
        )
    }

    if (campsite.tags.isNotEmpty()) {
        DetailRow(
            label = "Tags",
            value = campsite.tags.joinToString(),
            tag = "campsiteDetailsTags"
        )
    }

    if (campsite.termsAndConditions.isNotBlank()) {
        DetailRow(
            label = "Rules and policies",
            value = campsite.termsAndConditions,
            tag = "campsiteDetailsRules"
        )
    }
}

/**
 * Displays a photo at its original aspect ratio and limits its width for portrait images.
 *
 * @param bitmap Decoded campsite photo.
 * @param campsiteName Name used in the photo's accessibility description.
 */
@Composable
private fun CampsitePhoto(bitmap: Bitmap, campsiteName: String) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val aspectRatio = image.width.toFloat() / image.height
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // Portrait images use a narrower column so that even a tall photo has a bounded height.
        val photoWidth = maxWidth * minOf(aspectRatio, 1f)
        Image(
            bitmap = image,
            contentDescription = "Photo of $campsiteName",
            contentScale = ContentScale.Fit,
            modifier = Modifier.width(photoWidth).aspectRatio(aspectRatio).testTag("campsiteDetailsPhoto")
        )
    }
}

/**
 * Displays a campsite detail as a label and a value.
 *
 * @param label Text describing the detail.
 * @param value Formatted value or placeholder to display.
 * @param tag Test tag attached to the value.
 */
@Composable
private fun DetailRow(
    label: String,
    value: String,
    tag: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = AppLayout.Small)
    ) {
        Text(
            text = label,
            fontWeight = FontWeight.Bold
        )

        Text(
            text = value,
            modifier = Modifier.testTag(tag)
        )
    }
}
