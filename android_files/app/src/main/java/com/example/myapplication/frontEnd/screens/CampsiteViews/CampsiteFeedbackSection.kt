package com.example.myapplication.frontEnd.screens.campsiteViews

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
 * @property showStayRequired Whether to explain that the user's stay must have started before they can give feedback.
 * @property message Result of the last submission or removal shown to this viewer.
 */
internal data class CampsiteFeedbackState(
    val reviews: List<Review>,
    val ratings: List<Rating>,
    val authorNames: Map<String, String>,
    val ownRating: Rating?,
    val ownReview: Review?,
    val showStayRequired: Boolean,
    val message: Message?
) {
    /** Text from the latest feedback action. [isError] selects the error or confirmation color. */
    data class Message(val text: String, val isError: Boolean)
}

/**
 * Shows saved ratings and reviews from [state] and holds the user's in-progress stars and text.
 * Submission buttons call the controller with the selected stars or draft review. Admin removal
 * buttons pass the selected rating or review document ID. A missing callback hides its action.
 */
@Composable
internal fun CampsiteFeedbackSection(
    state: CampsiteFeedbackState,
    onSubmitRating: ((Int) -> Unit)?,
    onSubmitReview: ((String) -> Unit)?,
    onRemoveRating: ((String) -> Unit)?,
    onRemoveReview: ((String) -> Unit)?
) {
    val (reviews, ratings, authorNames, ownRating, ownReview, showStayRequired, message) = state
    val starsByEntrant = remember(ratings) { ratings.associate { it.entrantId to it.stars } }

    var selectedStars by remember(ownRating?.stars) { mutableStateOf(ownRating?.stars ?: 0) }
    var draft by remember(ownReview?.id, ownReview?.updatedAt) { mutableStateOf(ownReview?.text.orEmpty()) }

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
            else "%.1f / 5 from %d rating%s".format(average, ratings.size, if (ratings.size == 1) "" else "s"),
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

        if (onSubmitRating != null && onSubmitReview != null) {
            Spacer(Modifier.height(12.dp))
            Text(if (ownRating == null) "Rate your stay" else "Your rating", fontWeight = FontWeight.Bold)

            StarPicker(selected = selectedStars, onSelect = { selectedStars = it })

            Button(
                enabled = selectedStars > 0 && selectedStars != ownRating?.stars,
                onClick = { onSubmitRating(selectedStars) },
                modifier = Modifier.testTag("submitRatingButton")
            ) {
                Text(if (ownRating == null) "Submit rating" else "Update rating")
            }

            Spacer(Modifier.height(12.dp))
            Text(if (ownReview == null) "Write a review" else "Your review", fontWeight = FontWeight.Bold)

            OutlinedTextField(
                value = draft,
                onValueChange = { if (it.length <= Review.MAX_LENGTH) draft = it },
                placeholder = { Text("What was your stay like?") },
                minLines = 3,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("reviewInput")
            )

            Button(
                enabled = draft.isNotBlank() && draft.trim() != ownReview?.text,
                onClick = { onSubmitReview(draft) },
                modifier = Modifier.testTag("submitReviewButton")
            ) {
                Text(if (ownReview == null) "Post review" else "Update review")
            }
        } else if (showStayRequired) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "You can rate and review this campsite once your stay here has started.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("feedbackNotEligible")
            )
        }

        Spacer(Modifier.height(16.dp))
        Text("Reviews", fontWeight = FontWeight.Bold)

        if (reviews.isEmpty()) {
            Text("No reviews yet.", modifier = Modifier.testTag("noReviews"))
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                reviews.forEach { review ->
                    ReviewCard(
                        review = review,
                        name = authorNames[review.entrantId] ?: "Former user",
                        stars = starsByEntrant[review.entrantId],
                        onRemove = onRemoveReview?.let { remove -> { remove(review.id) } }
                    )
                }
            }
        }

        if (onRemoveRating != null && ratings.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Text("All ratings", fontWeight = FontWeight.Bold)

            ratings.forEach { rating ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("adminRatingRow")
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(authorNames[rating.entrantId] ?: "Former user")
                        Text(starText(rating.stars), color = MaterialTheme.colorScheme.primary)
                    }
                    TextButton(
                        onClick = { onRemoveRating(rating.id) },
                        modifier = Modifier.testTag("removeRatingButton")
                    ) {
                        Text("Remove rating")
                    }
                }
            }
        }
    }
}

/**
 * Five tappable stars. Tapping the third star selects 3.
 */
@Composable
private fun StarPicker(selected: Int, onSelect: (Int) -> Unit) {
    Row {
        for (star in Rating.MIN_STARS..Rating.MAX_STARS) {
            Text(
                text = if (star <= selected) "★" else "☆",
                fontSize = 32.sp,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clickable { onSelect(star) }
                    .padding(4.dp)
                    .testTag("star_$star")
            )
        }
    }
}

/**
 * One review, with the reviewer's stars if they also rated,
 * and a remove button for admins.
 */
@Composable
private fun ReviewCard(
    review: Review,
    name: String,
    stars: Int?,
    onRemove: (() -> Unit)?
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("reviewCard")
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (stars != null) {
                    Text(starText(stars), color = MaterialTheme.colorScheme.primary)
                }
            }

            Text(review.text)

            val date = Instant.ofEpochMilli(review.updatedAt).atZone(AlbertaTime.zone).format(reviewDateFormat)
            Text(
                text = if (review.edited) "$date (edited)" else date,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (onRemove != null) {
                TextButton(
                    onClick = onRemove,
                    modifier = Modifier.testTag("removeReviewButton")
                ) {
                    Text("Remove review")
                }
            }
        }
    }
}

/** Renders a rating as filled and empty stars within the supported rating range. */
private fun starText(stars: Int): String =
    "★".repeat(stars.coerceIn(0, Rating.MAX_STARS)) + "☆".repeat(Rating.MAX_STARS - stars.coerceIn(0, Rating.MAX_STARS))
