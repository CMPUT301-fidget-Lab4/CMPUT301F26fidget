package com.example.myapplication.data.firebase

import android.annotation.SuppressLint
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.firestore.firestore
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FieldValue
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import android.content.Context

import android.provider.Settings.Secure
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.feedback.Rating
import com.example.myapplication.features.feedback.Review
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.notification.AppNotification
import com.example.myapplication.features.notification.PENDING_NOTIFICATION_DRAWS
import com.example.myapplication.features.notification.PROFILE_CLEANUP_NOTIFICATION_TYPE
import com.example.myapplication.features.notification.SYSTEM_NOTIFICATIONS
import com.example.myapplication.features.profile.AuthState
import com.example.myapplication.features.profile.ProfileDeletionPlan
import com.example.myapplication.features.profile.User
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/** Client cleanup bound on transaction read paths and queued notices. */
private const val PROFILE_CLEANUP_LIMIT = 450
private const val PROFILE_CLEANUP_LIMIT_MESSAGE =
    "Profile cleanup exceeds the client transaction limit. Server cleanup is required."

/**
 * A published profile index. The instance identifies a particular publication even if
 * its profiles have the same values as those in an earlier snapshot.
 *
 * @param currentDeviceID Resolved profile ID for this session.
 * @property usersByDeviceId Loaded profiles keyed by Firestore document ID.
 */
class UserSnapshot internal constructor(
    internal val usersByDeviceId: Map<String, User>,
    currentDeviceID: String
) {
    /** Profiles in this snapshot as a list for browsing. */
    val users: List<User> = usersByDeviceId.values.toList()
    /** This session’s profile from the same index, or `null` if absent. */
    val currentUser: User? = findUser(currentDeviceID)

    /** Looks up the profile by its exact Firestore ID in this snapshot only. */
    fun findUser(deviceID: String): User? = usersByDeviceId[deviceID]
}

/**
 * Keeps user profiles indexed by Firestore document ID. Startup supplies the ID for the
 * active Firebase session, including a bound legacy ID when one exists.
 * The user listener supplies profile fields. The campsite listener supplies ownership information
 * for older listings. Screens and other repositories share these records through [findUser].
 *
 * @param currentDeviceID Identifies the profile exposed as [currentUser].
 */
class UserRepository(private val currentDeviceID: String, private val db: FirebaseFirestore = Firebase.firestore) {

    private val userDataBase = db.collection("users")
    private val _authState = MutableStateFlow<AuthState>(AuthState.Loading)
    /** Profile state for the active session, updated from non-cached results, errors, or local index changes. */
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    private var serverProfiles: List<User> = emptyList()
    private var campsiteIdsByOwner: Map<String, List<String>> = emptyMap()
    private val _userSnapshots = MutableStateFlow(UserSnapshot(emptyMap(), currentDeviceID))
    /** Latest accepted profile index, including replacements with equal profile values. */
    val userSnapshots: StateFlow<UserSnapshot> = _userSnapshots.asStateFlow()

    /** Profiles from the same device-ID index used by [findUser], exposed as a list for browsing. */
    val users: List<User> get() = userSnapshots.value.users
    /** Profile indexed under this device's ID, or null when the index contains no matching user. */
    val currentUser: User? get() = userSnapshots.value.currentUser

    /** Looks up [deviceID] in memory in O(1) average time. Returns null for an unknown or deleted profile. */
    fun findUser(deviceID: String): User? = userSnapshots.value.findUser(deviceID)

    /**
     * Receives the latest campsite document IDs grouped by owner from [CampsiteRepository].
     * When ownership changes, refreshes indexed profiles and the signed-in profile so older
     * registrations with incomplete campsite ID lists still appear under View my campsites.
     */
    internal fun updateCampsiteOwnership(idsByOwner: Map<String, List<String>>) {
        if (idsByOwner == campsiteIdsByOwner) return
        campsiteIdsByOwner = idsByOwner
        rebuildUserIndex()
        if (_authState.value is AuthState.LoggedIn) {
            currentUser?.let { _authState.value = AuthState.LoggedIn(it) }
        }
    }

    /**
     * Indexes the latest parsed profiles by device ID. For each owner, adds campsite IDs
     * observed by the campsite listener to any IDs already stored on the profile. This
     * updates the in-memory view returned by [findUser] without writing to Firestore.
     */
    private fun rebuildUserIndex() {
        val usersByDeviceId = serverProfiles.associate { profile ->
            val observedIds = campsiteIdsByOwner[profile.deviceID].orEmpty()
            val indexedProfile = if (observedIds.isEmpty()) profile else {
                val ids = profile.campsiteIds.toMutableSet()
                if (ids.addAll(observedIds)) profile.copy(campsiteIds = ids.toList()) else profile
            }
            profile.deviceID to indexedProfile
        }
        _userSnapshots.value = UserSnapshot(usersByDeviceId, currentDeviceID)
    }

    /**
     * Reads this device's already-loaded profile. All supported roles use the same
     * joined membership; owning or administering a lottery does not mean joining it.
     * [LotteryRepository] maintains membership in its join and leave transactions. This lookup
     * drops unavailable IDs, deduplicates lotteries, and returns them by latest registration start.
     */
    fun getJoinedLotteries(
        lotteries: Map<String, Lottery>,
        snapshot: UserSnapshot = userSnapshots.value
    ): List<Lottery> {
        val user = snapshot.currentUser ?: return emptyList()
        if (user.userType.trim().lowercase() !in setOf("entrant", "admin", "campsite owner")) return emptyList()
        return user.joinedLotteries.mapNotNull { lotteries[it.lotteryId] }
            .distinctBy { it.id }
            .sortedByDescending { it.period.registrationStart }
    }

    /**
     * Returns all known undrawn lotteries for an admin, resolving entrant IDs against the supplied
     * profile index. Other roles get an empty list. Registration may already be closed.
     */
    fun getAllActiveLotteryWaitlists(
        lotteries: Map<String, Lottery>,
        snapshot: UserSnapshot = userSnapshots.value
    ): List<Lottery> {
        if (snapshot.currentUser?.userType?.trim()?.equals("admin", true) != true) return emptyList()
        return lotteries.values.filterNot { it.drawn }.distinctBy { it.id }
            .sortedByDescending { it.period.registrationStart }
            .map { lottery -> lottery.copy(waitlist = lottery.waitlist.keys.associateWith(snapshot::findUser)) }
    }

    /**
     * Resolves waitlist IDs using the current user collection after checking access.
     * Missing profiles remain null so membership counts stay accurate. Embedded
     * profile copies are never used as a fallback for removed or changed users.
     */
    fun getLotteryWaitlist(
        lottery: Lottery?,
        campsites: Map<String, Campsite>,
        snapshot: UserSnapshot = userSnapshots.value
    ): Lottery? {
        if (lottery == null || !LotteryRepository.canViewLotteryWaitlist(snapshot.currentUser, lottery, campsites)) return null
        return lottery.copy(waitlist = lottery.waitlist.keys.associateWith(snapshot::findUser))
    }

    /**
     * Sends a set for [newUser] at its [User.deviceID]. The profile listener publishes
     * the resulting index and authentication state.
     */
    fun addUser(newUser: User) {
        userDataBase.document(newUser.deviceID).set(newUser)
    }

    /**
     * Discovers the profile's Firestore relationships using server reads, then commits cleanup
     * and surviving profiles' inbox notices in one transaction. Successful deletion also removes
     * the profile from the local index and resets authentication state when it was the active profile.
     *
     * @param user Profile whose document ID identifies the target.
     * @return The cleanup task. Invalid IDs, changed relationships, and the client cleanup limit can fail it.
     */
    fun deleteUser(user: User): Task<Void> {
        val userId = user.deviceID
        if (userId.isBlank() || '/' in userId) {
            return Tasks.forException(IllegalArgumentException("Invalid profile ID"))
        }
        val messages = db.collection("messages")
        val reads = listOf(
            userDataBase,
            db.collection("campsites"),
            db.collection("bookingSchedules"),
            db.collection("reservations"),
            db.collectionGroup("lottery"),
            db.collection(SYSTEM_NOTIFICATIONS).whereEqualTo("userId", userId),
            messages.whereEqualTo("senderId", userId),
            messages.whereEqualTo("recipientId", userId),
            db.collection(PENDING_NOTIFICATION_DRAWS).whereArrayContains("remainingEntrantIds", userId),
            db.collection("ratings").whereEqualTo("entrantId", userId),
            db.collection("reviews").whereEqualTo("entrantId", userId)
        ).map { it.get(Source.SERVER) }
        return Tasks.whenAllSuccess<QuerySnapshot>(reads)
            .onSuccessTask { snapshots ->
                val discovered = snapshots.flatMap { it.documents }.associateBy { it.reference.path }
                val preview = ProfileDeletionPlan.build(userId, discovered.mapValues { it.value.data.orEmpty() })
                val linkedReads = readProfileDeletionLinks(preview)
                if (linkedReads.isEmpty()) {
                    commitProfileDeletion(userId, discovered)
                } else {
                    Tasks.whenAllSuccess<QuerySnapshot>(linkedReads).onSuccessTask { linkedSnapshots ->
                        val linked = linkedSnapshots.flatMap { it.documents }.associateBy { it.reference.path }
                        commitProfileDeletion(userId, discovered + linked)
                    }
                }
            }.addOnSuccessListener {
                serverProfiles = serverProfiles.filterNot { it.deviceID == userId }
                _userSnapshots.value = UserSnapshot(userSnapshots.value.usersByDeviceId - userId, currentDeviceID)
                if (currentDeviceID == userId) {
                    _authState.value = AuthState.NotRegistered
                }
            }
    }

    /** Finds other parties' messages, feedback, and draw alerts tied to the affected records. */
    private fun readProfileDeletionLinks(plan: ProfileDeletionPlan.Cleanup): List<Task<QuerySnapshot>> = buildList {
        for (id in plan.removedCampsiteIds) {
            add(db.collection("ratings").whereEqualTo("campsiteId", id).get(Source.SERVER))
            add(db.collection("reviews").whereEqualTo("campsiteId", id).get(Source.SERVER))
            add(db.collection("messages").whereEqualTo("campsiteId", id).get(Source.SERVER))
        }
        for (id in plan.removedLotteryIds) {
            add(db.collection("messages").whereEqualTo("lotteryId", id).get(Source.SERVER))
            add(db.collection(SYSTEM_NOTIFICATIONS).whereEqualTo("lotteryId", id).get(Source.SERVER))
        }
        for (path in plan.changes.keys.filter { it.startsWith("reservations/") }) {
            add(db.collection("messages").whereEqualTo("reservationId", path.substringAfter('/')).get(Source.SERVER))
        }
    }

    /**
     * Rereads the discovered graph and resolves deterministic invitation and alert paths before
     * building the final deletion plan. Fails if structural relationships, affected ownership, or
     * affected conversations changed while the initial reads were in progress.
     */
    private fun commitProfileDeletion(userId: String, discovered: Map<String, DocumentSnapshot>): Task<Void> {
        val fields = discovered.mapValues { it.value.data.orEmpty() }
        val target = userDataBase.document(userId)
        val preview = ProfileDeletionPlan.build(userId, fields)
        val scope = ProfileDeletionPlan.discover(userId, fields)
        val paths = scope.paths + target.path
        check(paths.size <= PROFILE_CLEANUP_LIMIT) { PROFILE_CLEANUP_LIMIT_MESSAGE }
        val noticePrefix = "profile_cleanup_${UUID.randomUUID()}"
        return db.runTransaction<Void> { transaction ->
            val docs = mutableMapOf<String, Map<String, Any?>>()
            val readPaths = mutableSetOf<String>()

            /** Reads paths absent from this transaction’s read set and enforces the cleanup limit. */
            fun readMissing(requiredPaths: Iterable<String>) {
                val missing = requiredPaths.toSet() - readPaths
                check(readPaths.size + missing.size <= PROFILE_CLEANUP_LIMIT) { PROFILE_CLEANUP_LIMIT_MESSAGE }
                for (path in missing) {
                    val ref = if (path == target.path) target else discovered[path]?.reference ?: db.document(path)
                    val document = transaction.get(ref)
                    if (document.exists()) docs[path] = document.data.orEmpty()
                    readPaths.add(path)
                }
            }

            readMissing(paths)
            if (target.path !in docs) return@runTransaction null

            val profileFields = listOf("joinedLotteries", "campsiteIds")
            check(profileFields.all { docs[target.path]?.get(it) == fields[target.path]?.get(it) } &&
                ProfileDeletionPlan.structuralRelationshipsMatch(scope.structuralLotteryPaths, fields, docs)) {
                "Profile relationships changed during cleanup. Retry profile deletion."
            }
            check(preview.removedCampsiteIds.all { id ->
                val path = "campsites/$id"
                listOf("ownerID", "inLottery").all { docs[path]?.get(it) == fields[path]?.get(it) }
            }) { "A related campsite changed during cleanup. Retry profile deletion." }

            val queriedDrawIds = paths.filter { it.substringBeforeLast('/') == PENDING_NOTIFICATION_DRAWS }
                .map { it.substringAfterLast('/') }
            val structuralDrawIds = scope.structuralLotteryPaths.mapNotNull { fields[it]?.get("id").asDocumentId() }
            val affectedDrawIds = ProfileDeletionPlan.participatingLotteryIds(userId, fields) +
                ProfileDeletionPlan.participatingLotteryIds(userId, docs) + queriedDrawIds + structuralDrawIds
            // A draw or delivery may have created these records since the discovery queries ran.
            readMissing(affectedDrawIds.flatMap { id ->
                listOf("$PENDING_NOTIFICATION_DRAWS/$id", "$SYSTEM_NOTIFICATIONS/${id}_$userId", "reservations/${id}_$userId")
            })

            val current = ProfileDeletionPlan.build(userId, docs)
            check(current.removedCampsiteIds == preview.removedCampsiteIds &&
                current.removedLotteryIds == preview.removedLotteryIds) {
                "The records tied to this profile changed during cleanup. Retry profile deletion."
            }
            readMissing(removedLotteryResultPaths(current.removedLotteryIds, docs))
            readMissing(current.removedReservationIds.flatMap { id ->
                val reservation = docs["reservations/$id"]
                val entrantId = reservation?.get("entrantId").asDocumentId()
                val campsiteId = reservation?.get("campsiteId").asDocumentId()
                if (entrantId == null || campsiteId == null) emptyList()
                else listOf(
                    "campsites/$campsiteId",
                    "ratings/${Rating.idFor(campsiteId, entrantId)}",
                    "reviews/${Review.idFor(campsiteId, entrantId)}"
                )
            })

            val plan = ProfileDeletionPlan.build(userId, docs)
            val changedReservations = plan.changes.keys.filter { it.startsWith("reservations/") }
            check(changedReservations.all { path ->
                fields[path]?.get("lastMessageId").asDocumentId() == docs[path]?.get("lastMessageId").asDocumentId()
            }) { "A related conversation changed during cleanup. Retry profile deletion." }
            readMissing(plan.notices.keys.map { "users/$it" })
            val notices = plan.notices.filterKeys { "users/$it" in docs }
            val now = System.currentTimeMillis()
            check(readPaths.size + notices.size <= PROFILE_CLEANUP_LIMIT) { PROFILE_CLEANUP_LIMIT_MESSAGE }

            for ((path, update) in plan.changes) {
                if (update == null) transaction.delete(db.document(path))
                else transaction.update(db.document(path), update)
            }
            notices.entries.forEachIndexed { index, (recipientId, message) ->
                val id = "${noticePrefix}_$index"
                transaction.set(
                    db.document("$SYSTEM_NOTIFICATIONS/$id"),
                    AppNotification(
                        id = id,
                        userId = recipientId,
                        type = PROFILE_CLEANUP_NOTIFICATION_TYPE,
                        message = message,
                        createdAt = now
                    )
                )
            }
            null
        }
    }

    /** Builds deterministic inbox paths for potentially delivered results of the removed lotteries. */
    private fun removedLotteryResultPaths(
        removedLotteryIds: Set<String>,
        docs: Map<String, Map<String, Any?>>
    ): Set<String> = buildSet {
        for (lotteryId in removedLotteryIds) {
            val recipients = docs.values.asSequence().filter { it["id"] == lotteryId }
                .flatMap { it.listField("waitlist") + it.listField("winners") } +
                docs["$PENDING_NOTIFICATION_DRAWS/$lotteryId"].orEmpty().listField("remainingEntrantIds").asSequence()
            recipients.mapNotNull { it.asDocumentId() }.forEach { id ->
                add("$SYSTEM_NOTIFICATIONS/${lotteryId}_$id")
            }
        }
    }

    /** Reads a list from stored fields, treating absent or nonlist values as empty. */
    private fun Map<String, Any?>.listField(field: String): List<*> =
        (get(field) as? List<*>).orEmpty()

    /** Extracts a string suitable for use as one document path segment, if present. */
    private fun Any?.asDocumentId(): String? =
        (this as? String)?.takeIf { it.isNotBlank() && '/' !in it }

    /**
     * Stops listening for user changes in Firestore.
     *
     * Call when this repository is no longer used. This releases the listener without
     * deleting user data, clearing the last loaded state, or cancelling pending writes.
     */
    fun close() = userListener.remove()

    /**
     * Updates editable profile fields on the existing document. Membership and ownership
     * fields belong to their respective transactional writers. Clearing the profile image
     * removes its stored field in the same write as any other profile changes.
     *
     * @param newUser Profile values from the editor.
     * @param oldUser Original values used to identify the document and changed fields.
     * @return Task for the update, or a completed task if no editable field changed.
     */
    fun updateUser(newUser: User, oldUser: User): Task<Void> {
        val fields = buildMap<String, Any> {
            if (newUser.name != oldUser.name) put("name", newUser.name)
            if (newUser.email != oldUser.email) put("email", newUser.email)
            if (newUser.phoneNumber != oldUser.phoneNumber) put("phoneNumber", newUser.phoneNumber)
            if (newUser.lotteryAlertsEnabled != oldUser.lotteryAlertsEnabled) {
                put("lotteryAlertsEnabled", newUser.lotteryAlertsEnabled)
            }
            if (newUser.profileImage != oldUser.profileImage) {
                val image = newUser.profileImage
                put("profileImage", if (image.isEmpty()) FieldValue.delete() else image)
            }
        }
        return if (fields.isEmpty()) Tasks.forResult(null)
        else userDataBase.document(oldUser.deviceID).update(fields)
    }

    /**
     * Reads [Secure.ANDROID_ID] from the [context] content resolver. Startup resolves
     * its active Firestore profile through Firebase Authentication and profile bindings.
     */
    @SuppressLint("HardwareIds")
    fun getDeviceID(context: Context): String {
        return Secure.getString(
            context.contentResolver,
            Secure.ANDROID_ID
        )
    }

    /**
     * Replaces the index on each non-cached user snapshot, dropping profiles absent from that snapshot.
     * A listener failure sets [authState] to an error while retaining the last indexed profiles.
     */
    private val userListener = userDataBase.addSnapshotListener(MetadataChanges.INCLUDE) { snapshots, error ->
        if (error != null) {
            _authState.value = AuthState.Error
            return@addSnapshotListener
        }

        // Cached profiles may have been deleted on another device. Authenticate only
        // after a server snapshot, including when an empty server result matches cache.
        if (snapshots == null || snapshots.metadata.isFromCache) return@addSnapshotListener
        serverProfiles = snapshots.documents.mapNotNull { document ->
            try {
                document.toObject(User::class.java)
            } catch (e: Exception) {
                Log.e("UserRepository", "Skipping doc ${document.id}: ${e.message}", e)
                null
            }
        }
        rebuildUserIndex()
        _authState.value = currentUser?.let { AuthState.LoggedIn(it) } ?: AuthState.NotRegistered
    }
}
