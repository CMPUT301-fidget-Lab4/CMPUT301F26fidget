package com.example.myapplication.frontEnd.screens.campsiteViews

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.core.datetime.AlbertaTime
import com.example.myapplication.features.feedback.Rating
import com.example.myapplication.features.feedback.Review
import java.time.Instant
import java.time.format.DateTimeFormatter

private val reviewDateFormat = DateTimeFormatter.ofPattern("MMM d, yyyy")

/**
 * Ratings, reviews, and the latest feedback result supplied by the campsite controller.
 *
 * @property authorNames Display names keyed by the reviewer's or rater's device ID.
 * @property ownRating The signed-in user's saved rating, used to initialize the star picker.
 * @property ownReview The signed-in user's saved review, used to initialize the text field.
 * @property eligibilityMessage Explains when reviews open or why eligibility could not be checked.
 * @property message Result of the last submission or removal shown to this viewer.
 * @property submitting Whether the viewer's stars and review are being saved.
 */
internal data class CampsiteFeedbackState(
    val reviews: List<Review>,
    val ratings: List<Rating>,
    val authorNames: Map<String, String>,
    val ownRating: Rating?,
    val ownReview: Review?,
    val eligibilityMessage: String?,
    val message: Message?,
    val submitting: Boolean
) {
    /** Text from the latest feedback action. [isError] selects the error or confirmation color. */
    data class Message(val text: String, val isError: Boolean)
}

/**
 * Shows live ratings and reviews and keeps the viewer's draft stars and text.
 *
 * Actions are available when the caller supplies their callbacks. The screen can group a
 * review and rating by entrant so an administrator can edit either type of feedback.
 *
 * @param onSubmitFeedback Receives the chosen stars and trimmed optional review.
 * @param onEditFeedback Receives the existing records and proposed values for moderation.
 * @param onSetReviewLike Sets the viewer's like for the selected review ID.
 * @param onSaveReviewReply Saves reply text against the selected review ID.
 */
@Composable
internal fun CampsiteFeedbackSection(
    state: CampsiteFeedbackState,
    viewerId: String?,
    onSubmitFeedback: ((Int, String) -> Unit)?,
    onEditFeedback: ((Rating?, Review?, Int?, String, (String?) -> Unit) -> Unit)?,
    onSetReviewLike: ((String, Boolean, (String?) -> Unit) -> Unit)?,
    onSaveReviewReply: ((String, String, (String?) -> Unit) -> Unit)?
) {
    val (reviews, ratings, authorNames, ownRating, ownReview, eligibilityMessage, message, submitting) = state
    val ratingsByEntrant = remember(ratings) { ratings.associateBy { it.entrantId } }
    val reviewsByEntrant = remember(reviews) { reviews.associateBy { it.entrantId } }
    val canModerate = onEditFeedback != null
    val entrants = if (canModerate) reviewsByEntrant.keys + ratingsByEntrant.keys else reviewsByEntrant.keys
    var editing by remember { mutableStateOf<FeedbackEditTarget?>(null) }
    var replyingTo by remember { mutableStateOf<Review?>(null) }

    var selectedStars by remember(ownRating?.stars) { mutableStateOf(ownRating?.stars ?: 0) }
    val savedText = ownReview?.text.orEmpty()
    var draft by remember(savedText) { mutableStateOf(savedText) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("campsiteFeedback")
    ) {
        HorizontalDivider(Modifier.padding(vertical = 12.dp))

        Text("Ratings and reviews", style = MaterialTheme.typography.titleMedium)

        val average = if (ratings.isEmpty()) 0.0 else ratings.map { it.stars }.average()
        Text(
            text = if (ratings.isEmpty()) "No ratings yet"
            else "${formatCampsiteRating(average)} from ${ratings.size} ${if (ratings.size == 1) "rating" else "ratings"}",
            modifier = Modifier.testTag("ratingSummary")
        )

        message?.let {
            Spacer(Modifier.height(8.dp))
            Text(
                text = it.text,
                color = if (it.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("feedbackMessage")
            )
        }

        if (onSubmitFeedback != null) {
            Spacer(Modifier.height(12.dp))
            Text(if (ownRating == null) "Rate your stay" else "Your rating", fontWeight = FontWeight.Bold)

            StarPicker(selected = selectedStars, onSelect = { selectedStars = it }, enabled = !submitting)

            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = draft,
                onValueChange = { if (it.length <= Review.MAX_LENGTH) draft = it },
                label = { Text("Review text (optional)") },
                placeholder = { Text("What was your stay like?") },
                enabled = !submitting,
                minLines = 3,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("reviewInput")
            )

            Button(
                enabled = !submitting && Rating.isValidStars(selectedStars) &&
                    (selectedStars != ownRating?.stars || draft.trim() != savedText),
                onClick = { onSubmitFeedback(selectedStars, draft.trim()) },
                modifier = Modifier.testTag("submitFeedbackButton")
            ) {
                Text(when {
                    submitting -> "Saving…"
                    ownRating != null || ownReview != null -> "Update review"
                    else -> "Post review"
                })
            }
        } else if (eligibilityMessage != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = eligibilityMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("feedbackNotEligible")
            )
        }

        Spacer(Modifier.height(16.dp))
        if (!canModerate) Text("Reviews", fontWeight = FontWeight.Bold)

        if (entrants.isEmpty()) {
            Text("No reviews yet.", modifier = Modifier.testTag("noReviews"))
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                entrants.forEach { entrantId ->
                    val review = reviewsByEntrant[entrantId]
                    val rating = ratingsByEntrant[entrantId]
                    key(entrantId) {
                        ReviewCard(
                            review = review,
                            rating = rating,
                            authorNames = authorNames,
                            viewerId = viewerId,
                            onSetLike = onSetReviewLike,
                            onReply = onSaveReviewReply?.let { { reviewToReply -> replyingTo = reviewToReply } },
                            onEdit = onEditFeedback?.let { { editing = FeedbackEditTarget(rating, review) } }
                        )
                    }
                }
            }
        }
    }
    val target = editing
    if (onEditFeedback != null && target != null) {
        EditFeedbackDialog(
            target = target,
            onSave = { stars, text, result -> onEditFeedback(target.rating, target.review, stars, text, result) },
            onDismiss = { editing = null }
        )
    }
    val reviewToReply = replyingTo
    if (onSaveReviewReply != null && reviewToReply != null && viewerId != null) {
        ReviewReplyDialog(
            existingText = reviewToReply.replies[viewerId]?.text.orEmpty(),
            onSave = { text, result -> onSaveReviewReply(reviewToReply.id, text, result) },
            onDismiss = { replyingTo = null }
        )
    }
}

/** Selects a whole star count from one to five when input is enabled. */
@Composable
private fun StarPicker(
    selected: Int,
    onSelect: (Int) -> Unit,
    tagPrefix: String = "star",
    enabled: Boolean = true
) {
    Row {
        for (star in Rating.MIN_STARS..Rating.MAX_STARS) {
            Text(
                text = if (star <= selected) "★" else "☆",
                fontSize = 32.sp,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clickable(enabled = enabled) { onSelect(star) }
                    .padding(4.dp)
                    .testTag("${tagPrefix}_$star")
            )
        }
    }
}

/** Shows one review and its interactions, or a stars-only entry in the admin list. */
@Composable
private fun ReviewCard(
    review: Review?,
    rating: Rating?,
    authorNames: Map<String, String>,
    viewerId: String?,
    onSetLike: ((String, Boolean, (String?) -> Unit) -> Unit)?,
    onReply: ((Review) -> Unit)?,
    onEdit: (() -> Unit)?
) {
    val entrantId = review?.entrantId ?: rating?.entrantId
    var liking by remember(review?.createdAt) { mutableStateOf(false) }
    var likeError by remember(review?.createdAt) { mutableStateOf<String?>(null) }
    Card(Modifier.fillMaxWidth().testTag("reviewCard")) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(authorNames[entrantId] ?: "Former user", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (rating != null) {
                    Text(starText(rating.stars), color = MaterialTheme.colorScheme.primary)
                }
            }
            review?.let { Text(it.text) }
            val updatedAt = review?.updatedAt ?: rating?.updatedAt
            if (updatedAt != null) {
                val date = Instant.ofEpochMilli(updatedAt).atZone(AlbertaTime.zone).format(reviewDateFormat)
                Text(
                    text = if (review?.edited == true) "$date (edited)" else date,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (review != null) {
                    val likes = review.likes.size
                    if (onSetLike == null) {
                        Text(
                            text = if (likes == 1) "1 like" else "$likes likes",
                            style = MaterialTheme.typography.labelMedium
                        )
                    } else {
                        val liked = viewerId in review.likes
                        FilterChip(
                            selected = liked,
                            enabled = !liking,
                            onClick = {
                                if (!liking) {
                                    liking = true
                                    likeError = null
                                    onSetLike(review.id, !liked) { error ->
                                        liking = false
                                        likeError = error
                                    }
                                }
                            },
                            label = { Text(if (liked) "Liked · $likes" else "Like · $likes") },
                            modifier = Modifier.testTag("likeReview_${review.id}")
                        )
                    }
                    if (onReply != null) {
                        TextButton(
                            onClick = { onReply(review) },
                            modifier = Modifier.testTag("replyToReview_${review.id}")
                        ) {
                            Text(if (viewerId in review.replies) "Edit reply" else "Reply")
                        }
                    }
                }
                if (onEdit != null) {
                    TextButton(onClick = onEdit, modifier = Modifier.testTag("editReviewButton")) {
                        Text("Edit review")
                    }
                }
            }
            likeError?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            review?.replies?.entries?.sortedWith(compareBy({ it.value.updatedAt }, { it.key }))?.forEach { (id, reply) ->
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                val role = if (reply.authorRole == "admin") "Admin" else "Campsite owner"
                val author = authorNames[id]
                Text(if (author == null) "$role reply" else "$author · $role", style = MaterialTheme.typography.labelMedium)
                Text(reply.text, modifier = Modifier.testTag("reviewReply"))
            }
        }
    }
}

/**
 * Edits the viewer's existing reply or starts a new one.
 *
 * Keeps the dialog open on a write error and closes it after the save callback succeeds.
 */
@Composable
private fun ReviewReplyDialog(
    existingText: String,
    onSave: (String, (String?) -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    var draft by remember { mutableStateOf(existingText) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val body = draft.trim()
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (existingText.isEmpty()) "Reply to review" else "Edit reply") },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = {
                    if (it.length <= Review.MAX_LENGTH) {
                        draft = it
                        error = null
                    }
                },
                label = { Text("Reply") },
                enabled = !saving,
                minLines = 3,
                isError = error != null,
                supportingText = error?.let { message -> { Text(message) } },
                modifier = Modifier.fillMaxWidth().testTag("reviewReplyInput")
            )
        },
        confirmButton = {
            Button(
                enabled = !saving && body.isNotEmpty() && body != existingText,
                onClick = {
                    if (saving) return@Button
                    saving = true
                    onSave(body) { result ->
                        saving = false
                        if (result == null) onDismiss() else error = result
                    }
                },
                modifier = Modifier.testTag("saveReviewReply")
            ) {
                Text(when {
                    saving -> "Saving…"
                    existingText.isEmpty() -> "Post reply"
                    else -> "Save reply"
                })
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) { Text("Cancel") }
        }
    )
}

/** Holds either or both existing records for one entrant in the moderation dialog. */
private data class FeedbackEditTarget(val rating: Rating?, val review: Review?)

/**
 * Edits or clears the selected entrant's rating or review.
 *
 * Disables submission while saving and keeps the draft available if the repository reports an error.
 */
@Composable
private fun EditFeedbackDialog(
    target: FeedbackEditTarget,
    onSave: (Int?, String, (String?) -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    val savedStars = target.rating?.stars
    val savedText = target.review?.text.orEmpty()
    var stars by remember { mutableStateOf(savedStars) }
    var draft by remember { mutableStateOf(savedText) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val body = draft.trim()

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Edit review") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (target.rating != null) {
                    Text("Rating", style = MaterialTheme.typography.titleSmall)
                    StarPicker(
                        selected = stars ?: 0,
                        onSelect = {
                            stars = it
                            error = null
                        },
                        tagPrefix = "adminRatingStar",
                        enabled = !saving
                    )
                    TextButton(
                        enabled = !saving && stars != null,
                        onClick = {
                            stars = null
                            error = null
                        }
                    ) { Text("Remove rating") }
                }
                if (target.review != null) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = {
                            if (it.length <= Review.MAX_LENGTH) {
                                draft = it
                                error = null
                            }
                        },
                        label = { Text("Review text") },
                        supportingText = { Text("Clear the text to remove it.") },
                        enabled = !saving,
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth().testTag("adminReviewInput")
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                enabled = !saving && (stars != savedStars || body != savedText),
                modifier = Modifier.testTag("saveReviewEdit"),
                onClick = {
                    if (saving) return@Button
                    saving = true
                    error = null
                    onSave(stars, body) { result ->
                        saving = false
                        if (result == null) onDismiss() else error = result
                    }
                }
            ) { Text(if (saving) "Saving…" else "Save changes") }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) { Text("Cancel") }
        }
    )
}

/** Renders the supplied count with filled and empty stars for a single rating. */
private fun starText(stars: Int): String =
    "★".repeat(stars.coerceIn(0, Rating.MAX_STARS)) + "☆".repeat(Rating.MAX_STARS - stars.coerceIn(0, Rating.MAX_STARS))

/**
 * Formats the campsite's aggregate rating to one decimal place against the supported maximum.
 *
 * @param average Mean of the site's saved rating scores.
 */
internal fun formatCampsiteRating(average: Double): String =
    "%.1f / %.1f".format(average, Rating.MAX_STARS.toDouble())
