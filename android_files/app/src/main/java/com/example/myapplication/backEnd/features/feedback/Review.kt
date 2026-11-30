package com.example.myapplication.features.feedback

import com.example.myapplication.features.profile.User
import com.google.firebase.Timestamp

/**
 * One entrant's written review of one campsite (US 01.13.02).
 *
 * Stored separately from [Rating] so an entrant can leave stars with optional text.
 * Each entrant has at most one written review per campsite. The document ID is
 * "<campsiteId>_<entrantId>".
 *
 * Every field has a default so Firestore's toObject() works.
 *
 * @property id Firestore document id, see [idFor].
 * @property campsiteId The campsite being reviewed.
 * @property entrantId Device ID of the entrant who wrote it.
 * @property text The review.
 * @property createdAt When it was first posted, in milliseconds.
 * @property updatedAt When the review text was last edited, in epoch milliseconds.
 * @property likes Profiles that liked the review, keyed by profile ID.
 * @property replies Replies by the campsite owner or administrators, keyed by author profile ID.
 */
data class Review(
    var id: String = "",
    var campsiteId: String = "",
    var entrantId: String = "",
    var text: String = "",
    var createdAt: Long = System.currentTimeMillis(),
    var updatedAt: Long = createdAt,
    var likes: Map<String, Boolean> = emptyMap(),
    var replies: Map<String, ReviewReply> = emptyMap()
) {
    /** true if the review has been edited since it was posted. */
    val edited: Boolean
        @com.google.firebase.firestore.Exclude get() = updatedAt > createdAt

    /** Builds review records with their stable campsite and entrant document ID. */
    companion object {
        /** Longest review allowed, in characters. */
        const val MAX_LENGTH = 1000

        /** The document ID for an entrant's review of a campsite. */
        fun idFor(campsiteId: String, entrantId: String): String = "${campsiteId}_$entrantId"

        /**
         * Builds a review after checking the text and IDs.
         * Whether the entrant has stayed at the campsite is checked separately,
         * see [FeedbackEligibility].
         *
         * @param campsiteId Document ID of the reviewed campsite.
         * @param entrant Profile that authored the review.
         * @param text Text to trim and validate against [MAX_LENGTH].
         * @param now Modification timestamp in epoch milliseconds.
         * @param createdAt Original timestamp when editing, or `null` for a new review.
         * @return The review, or null if the input is invalid.
         */
        fun create(
            campsiteId: String,
            entrant: User,
            text: String,
            now: Long = System.currentTimeMillis(),
            createdAt: Long? = null
        ): Review? {
            val body = text.trim()
            if (campsiteId.isBlank() || entrant.deviceID.isBlank()) return null
            if (body.isEmpty() || body.length > MAX_LENGTH) return null

            return Review(
                id = idFor(campsiteId, entrant.deviceID),
                campsiteId = campsiteId,
                entrantId = entrant.deviceID,
                text = body,
                createdAt = createdAt ?: now,
                updatedAt = now
            )
        }
    }
}

/**
 * A reply stored under its author's profile ID in [Review.replies].
 *
 * @property text The reply body.
 * @property authorRole The role saved at the time of the reply.
 * @property updatedAt The server timestamp, or `null` while unavailable.
 */
data class ReviewReply(
    var text: String = "",
    var authorRole: String = "",
    var updatedAt: Timestamp? = null
)