package com.example.myapplication.data.firebase

import android.util.Log
import com.example.myapplication.features.feedback.FeedbackEligibility
import com.example.myapplication.features.feedback.Rating
import com.example.myapplication.features.feedback.RatingTotals
import com.example.myapplication.features.booking.Reservation
import com.example.myapplication.features.booking.ReservationStatus
import com.example.myapplication.features.feedback.Review
import com.example.myapplication.features.profile.User
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Firebase
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Transaction
import com.google.firebase.firestore.firestore
import java.time.LocalDateTime
import java.util.Locale

/**
 * Saves, loads and removes campsite ratings and reviews.
 *
 * Ratings live in "ratings" and reviews in "reviews", one document per
 * entrant per campsite (see [Rating.idFor] and [Review.idFor]).
 *
 * The campsite document keeps ratingTotal, ratingCount and rating (the
 * average). Every rating change updates them in the same transaction, so the
 * average shown on the campsite is always correct.
 *
 * Results are reported as an error message, or null on success, so screens
 * can show it directly (US 01.13.01 asks for an error if a rating can't be saved).
 *
 * @property db The Firestore instance to use.
 *
 * major role - central part
 * implements - contains logic for story
 * The user stories this file works with are:
 * US 01.01.04 & 01.01.05 (see campsite rating and details) | major role
 * US 01.13.01 (give a rating) | implements
 * US 01.13.02 (post a review) | implements
 * US 03.09.01 (admin removes ratings that violate policy) | implements
 * US 03.10.01 (admin removes reviews that violate policy) | implements
 *
 */
class FeedbackRepository(
    private val db: FirebaseFirestore = Firebase.firestore
) {
    private val ratingsCollection = db.collection("ratings")
    private val reviewsCollection = db.collection("reviews")
    private val reservationsCollection = db.collection("reservations")
    private val campsitesCollection = db.collection("campsites")

    /** Thrown inside a task chain when the entrant hasn't stayed at the campsite yet. */
    private class NotEligibleException : Exception("Stay has not started")


    // ---------------------------------------------------------------
    // Eligibility
    // ---------------------------------------------------------------

    /** Observes the first confirmed check-in so changes to a stay update the review form. */
    internal fun listenForCheckIn(
        user: User,
        campsiteId: String,
        onResult: (Result<LocalDateTime?>) -> Unit
    ): ListenerRegistration {
        if (!isValidDocumentId(user.deviceID) || !isValidDocumentId(campsiteId)) {
            onResult(Result.success(null))
            return ListenerRegistration {}
        }
        return viewerStays(user.deviceID, campsiteId).addSnapshotListener { snapshot, error ->
            if (error != null || snapshot == null) {
                onResult(Result.failure(error ?: IllegalStateException("Could not load the reservation.")))
            } else {
                val reservations = snapshot.documents.mapNotNull { it.readReservation() }
                onResult(Result.success(FeedbackEligibility.earliestCheckIn(reservations, user.deviceID, campsiteId)))
            }
        }
    }
    /** Builds the query for an entrant's reserved stays at one campsite. */
    private fun viewerStays(entrantId: String, campsiteId: String): Query =
        reservationsCollection.whereEqualTo("entrantId", entrantId)
            .whereEqualTo("campsiteId", campsiteId)
            .whereEqualTo("status", ReservationStatus.RESERVED.name)

    /** Finds reserved stays that already qualify the user to give feedback. */
    private fun findEligibleStays(user: User, campsiteId: String): Task<List<DocumentReference>> {
        if (!isValidDocumentId(user.deviceID) || !isValidDocumentId(campsiteId)) {
            return Tasks.forResult(emptyList())
        }

        return viewerStays(user.deviceID, campsiteId)
            .get()
            .continueWith { task ->
                task.result.documents.mapNotNull { document ->
                    document.reference.takeIf { document.hasEligibleStay(user.deviceID, campsiteId) }
                }
            }
    }

    /** Checks whether this reservation document is a stay that has already started
     * for the given entrant and campsite.
     */
    private fun DocumentSnapshot.hasEligibleStay(entrantId: String, campsiteId: String): Boolean {
        val reservation = readReservation()
        return reservation != null && FeedbackEligibility.hasStayStarted(listOf(reservation), entrantId, campsiteId)
    }

    /** Converts this document to a [Reservation]. */
    private fun DocumentSnapshot.readReservation(): Reservation? =
        try {
            toObject(Reservation::class.java)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Skipping unreadable reservation $id", e)
            null
        }

    /** Rechecks the stay and campsite in the same transaction that saves the feedback. */
    private fun saveWithEligibleStay(
        user: User,
        campsiteId: String,
        save: (Transaction, DocumentSnapshot) -> Unit
    ): Task<Void> = findEligibleStays(user, campsiteId).onSuccessTask { stays ->
        if (stays.isEmpty()) {
            Tasks.forException<Void>(NotEligibleException())
        } else {
            db.runTransaction<Void> { transaction ->
                if (stays.none { transaction.get(it).hasEligibleStay(user.deviceID, campsiteId) }) {
                    throw NotEligibleException()
                }
                val campsite = transaction.get(campsitesCollection.document(campsiteId))
                check(campsite.exists()) { "Campsite $campsiteId no longer exists." }
                save(transaction, campsite)
                null
            }
        }
    }


    // ---------------------------------------------------------------
    // Entrant actions
    // ---------------------------------------------------------------

    /**
     * Saves an entrant's stars, optional review, and any change to the campsite's
     * average in one transaction. A blank review removes any previously saved text.
     *
     * @param stars From 1 to 5.
     * @param onResult null if saved, otherwise a message to show the user.
     */
    fun submitFeedback(
        user: User,
        campsiteId: String,
        stars: Int,
        text: String,
        onResult: (String?) -> Unit
    ) {
        val rating = Rating.create(campsiteId, user, stars)
        if (rating == null || !isValidDocumentId(campsiteId)) {
            onResult("Choose a rating from ${Rating.MIN_STARS} to ${Rating.MAX_STARS} stars.")
            return
        }
        val body = text.trim()
        if (body.length > Review.MAX_LENGTH) {
            onResult("Write a review of up to ${Review.MAX_LENGTH} characters.")
            return
        }

        saveWithEligibleStay(user, campsiteId) { transaction, campsite ->
            val ratingDocument = ratingsCollection.document(rating.id)
            val reviewDocument = reviewsCollection.document(Review.idFor(campsiteId, user.deviceID))
            val savedRating = transaction.get(ratingDocument)
            val savedReview = transaction.get(reviewDocument)
            val oldStars = savedRating.getLong("stars")?.toInt()

            if (oldStars != rating.stars) {
                val totals = readTotals(campsite).replace(oldStars, rating.stars)
                val updatedRating = rating.copy(createdAt = savedRating.getLong("createdAt") ?: rating.createdAt)
                transaction.set(ratingDocument, updatedRating)
                transaction.update(campsite.reference, totalsFields(totals))
            }

            when {
                body.isEmpty() && savedReview.exists() -> transaction.delete(reviewDocument)
                body.isNotEmpty() && body != savedReview.getString("text") -> {
                    val review = checkNotNull(Review.create(campsiteId, user, body, now = rating.updatedAt))
                    if (savedReview.exists()) {
                        transaction.update(reviewDocument, "text", review.text, "updatedAt", review.updatedAt)
                    } else {
                        transaction.set(reviewDocument, review)
                    }
                }
                else -> Unit
            }
        }
            .addOnSuccessListener { onResult(null) }
            .addOnFailureListener { error ->
                onResult(messageFor(error, "feedback", "You can rate and review this campsite once your stay has started."))
            }
    }


    /** Sets the viewer's single like without changing other viewers' reactions. */
    internal fun setReviewLike(user: User, reviewId: String, liked: Boolean, onResult: (String?) -> Unit) {
        if (!isValidDocumentId(reviewId) || !isValidDocumentId(user.deviceID)) {
            onResult("Sign in and reopen the review to react.")
            return
        }
        reviewsCollection.document(reviewId).update(
            FieldPath.of("likes", user.deviceID),
            if (liked) true else FieldValue.delete()
        )
            .addOnSuccessListener { onResult(null) }
            .addOnFailureListener { onResult(messageFor(it, "reaction", null)) }
    }

    /** Saves the viewer's reply. Firestore checks the current campsite ownership and profile role. */
    internal fun saveReviewReply(user: User, reviewId: String, text: String, onResult: (String?) -> Unit) {
        val role = user.userType.trim().lowercase(Locale.ROOT)
        if (role != "admin" && role != "campsite owner") {
            onResult("Only the campsite owner or an admin can reply.")
            return
        }
        val body = text.trim()
        if (body.isEmpty() || body.length > Review.MAX_LENGTH) {
            onResult("Write a reply of up to ${Review.MAX_LENGTH} characters.")
            return
        }
        if (!isValidDocumentId(reviewId) || !isValidDocumentId(user.deviceID)) {
            onResult("Reopen the review to reply.")
            return
        }
        reviewsCollection.document(reviewId).update(
            FieldPath.of("replies", user.deviceID),
            mapOf("text" to body, "authorRole" to role, "updatedAt" to FieldValue.serverTimestamp())
        )
            .addOnSuccessListener { onResult(null) }
            .addOnFailureListener { error ->
                onResult(
                    if ((error as? FirebaseFirestoreException)?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        "Only the campsite owner or an admin can reply."
                    } else messageFor(error, "reply", null)
                )
            }
    }

    // ---------------------------------------------------------------
    // Admin actions
    // ---------------------------------------------------------------

    /** Edits or removes the selected parts of one entrant's feedback in a single transaction. */
    internal fun editFeedback(
        admin: User,
        rating: Rating?,
        review: Review?,
        stars: Int?,
        text: String,
        onResult: (String?) -> Unit
    ) {
        if (!isAdmin(admin)) {
            onResult("Only admins can edit another entrant's feedback.")
            return
        }

        val body = text.trim()
        val ratingEdit = rating?.takeIf { it.stars != stars }
        val reviewEdit = review?.takeIf { it.text != body }
        if (ratingEdit != null && stars != null && !Rating.isValidStars(stars)) {
            onResult("Choose a rating from ${Rating.MIN_STARS} to ${Rating.MAX_STARS} stars.")
            return
        }
        if (reviewEdit != null && body.length > Review.MAX_LENGTH) {
            onResult("Write a review of up to ${Review.MAX_LENGTH} characters.")
            return
        }

        db.runTransaction<Void> { transaction ->
            val savedRating = ratingEdit?.let { original ->
                val saved = transaction.get(ratingsCollection.document(original.id))
                check(saved.getLong("stars") == original.stars.toLong() &&
                    saved.getString("campsiteId") == original.campsiteId &&
                    saved.getString("entrantId") == original.entrantId
                ) { "This rating changed. Reopen the editor to see the latest stars." }
                saved
            }
            val savedReview = reviewEdit?.let { original ->
                val saved = transaction.get(reviewsCollection.document(original.id))
                check(saved.getString("text") == original.text &&
                    saved.getString("campsiteId") == original.campsiteId &&
                    saved.getString("entrantId") == original.entrantId
                ) { "This review changed. Reopen the editor to see the latest text." }
                saved
            }
            val campsite = ratingEdit?.let { transaction.get(campsitesCollection.document(it.campsiteId)) }
            val now = System.currentTimeMillis()

            if (savedRating != null && campsite != null) {
                if (stars == null) {
                    transaction.delete(savedRating.reference)
                } else {
                    check(campsite.exists() && Rating.isValidStars(ratingEdit.stars)) {
                        "That rating or its campsite could not be loaded."
                    }
                    transaction.update(savedRating.reference, "stars", stars, "updatedAt", now)
                }
                if (campsite.exists()) {
                    val totals = readTotals(campsite).replace(ratingEdit.stars, stars)
                    transaction.update(campsite.reference, totalsFields(totals))
                }
            }
            if (savedReview != null) {
                if (body.isEmpty()) transaction.delete(savedReview.reference)
                else transaction.update(savedReview.reference, "text", body, "updatedAt", now)
            }
            null
        }
            .addOnSuccessListener { onResult(null) }
            .addOnFailureListener { error -> onResult(messageFor(error, "feedback changes", null)) }
    }


    // ---------------------------------------------------------------
    // Reading
    // ---------------------------------------------------------------

    /**
     * Listens to a campsite's reviews, with the most liked first and newer posts breaking ties.
     *
     * @return Call remove() on this to stop listening.
     */
    fun listenToReviews(
        campsiteId: String,
        onChange: (List<Review>) -> Unit
    ): ListenerRegistration =
        listen(reviewsCollection.whereEqualTo("campsiteId", campsiteId), Review::class.java) { reviews ->
            onChange(reviews.sortedWith(compareByDescending<Review> { it.likes.size }
                .thenByDescending { it.createdAt }
                .thenBy { it.id }))
        }

    /**
     * Listens to a campsite's ratings, most recently updated first.
     *
     * @return Call remove() on this to stop listening.
     */
    fun listenToRatings(
        campsiteId: String,
        onChange: (List<Rating>) -> Unit
    ): ListenerRegistration =
        listen(ratingsCollection.whereEqualTo("campsiteId", campsiteId), Rating::class.java) { ratings ->
            onChange(ratings.sortedByDescending { it.updatedAt })
        }


    // ---------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------

    /** Subscribes to a rating or review query, skips unreadable documents, and returns a registration to remove on exit. */
    private fun <T : Any> listen(
        query: Query,
        type: Class<T>,
        onChange: (List<T>) -> Unit
    ): ListenerRegistration =
        query.addSnapshotListener { snapshot, error ->
            if (error != null || snapshot == null) {
                if (error != null) Log.e(TAG, "Could not load ${type.simpleName}s", error)
                return@addSnapshotListener
            }

            // Skip unreadable documents instead of failing the whole list
            val items = snapshot.documents.mapNotNull { document ->
                try {
                    document.toObject(type)
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Skipping unreadable ${type.simpleName} ${document.id}", e)
                    null
                }
            }
            onChange(items)
        }

    /** Loads the campsite's saved sum and count of stars, defaulting each absent field to zero. */
    private fun readTotals(campsite: DocumentSnapshot): RatingTotals =
        RatingTotals(
            total = campsite.getLong("ratingTotal") ?: 0,
            count = campsite.getLong("ratingCount") ?: 0
        )

    /** Prepares the average, sum and count that a rating transaction writes together on the campsite. */
    private fun totalsFields(totals: RatingTotals): Map<String, Any> = mapOf(
        "rating" to totals.average,
        "ratingTotal" to totals.total,
        "ratingCount" to totals.count
    )

    /** Turns a failure into something to show the user, and logs the real cause. */
    private fun messageFor(error: Exception, what: String, notEligibleMessage: String?): String {
        Log.e(TAG, "Could not save $what", error)
        return when {
            error is NotEligibleException && notEligibleMessage != null -> notEligibleMessage
            (error as? FirebaseFirestoreException)?.code == FirebaseFirestoreException.Code.UNAVAILABLE ->
                "Couldn't connect. Check your internet connection and try again."
            error is IllegalStateException && error.message != null -> error.message!!
            else -> "Could not save your $what. Please try again."
        }
    }

    /** Checks the profile role before allowing moderation of a rating or review. */
    private fun isAdmin(user: User): Boolean =
        user.userType.trim().equals("admin", ignoreCase = true)

    /** Document IDs must have a nonwhitespace character and no path separator. */
    private fun isValidDocumentId(value: String): Boolean =
        value.isNotBlank() && '/' !in value

    private companion object {
        const val TAG = "Feedback"
    }
}
