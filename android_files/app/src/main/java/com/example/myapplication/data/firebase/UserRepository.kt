package com.example.myapplication.data.firebase

import android.annotation.SuppressLint
import android.util.Log
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import com.google.firebase.Firebase
import com.google.firebase.firestore.firestore
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FieldValue
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import android.content.Context

import android.provider.Settings.Secure
import androidx.compose.runtime.mutableStateOf
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.profile.AuthState
import com.example.myapplication.features.profile.ProfileDeletionPlan
import com.example.myapplication.features.profile.User
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Keeps user profiles indexed by Firestore document ID, which is the user's Android device ID.
 * The user listener supplies profile fields. The campsite listener supplies ownership information
 * for older listings. Screens and other repositories share these records through [findUser].
 *
 * @param currentDeviceID Identifies the profile exposed as [currentUser].
 */
class UserRepository(private val currentDeviceID: String, private val db: FirebaseFirestore = Firebase.firestore) {

    private val userDataBase = db.collection("users")
    /** Sign-in state for this device, updated when the user listener receives a server snapshot or fails. */
    val authState = MutableStateFlow<AuthState>(AuthState.Loading)

    private var serverProfiles: List<User> = emptyList()
    private var campsiteIdsByOwner: Map<String, List<String>> = emptyMap()
    private var usersByDeviceId by mutableStateOf<Map<String, User>>(emptyMap(), referentialEqualityPolicy())

    /** Profiles from the same device-ID index used by [findUser], exposed as a list for browsing. */
    val users: List<User> by derivedStateOf { usersByDeviceId.values.toList() }
    /** Profile indexed under this device's ID, or null when the index contains no matching user. */
    val currentUser: User? get() = findUser(currentDeviceID)

    /** Looks up [deviceID] in memory in O(1) average time. Returns null for an unknown or deleted profile. */
    fun findUser(deviceID: String): User? = usersByDeviceId[deviceID]

    /**
     * Receives the latest campsite document IDs grouped by owner from [CampsiteRepository].
     * When ownership changes, refreshes indexed profiles and the signed-in profile so older
     * registrations with incomplete campsite ID lists still appear under View my campsites.
     */
    internal fun updateCampsiteOwnership(idsByOwner: Map<String, List<String>>) {
        if (idsByOwner == campsiteIdsByOwner) return
        campsiteIdsByOwner = idsByOwner
        rebuildUserIndex()
        if (authState.value is AuthState.LoggedIn) {
            currentUser?.let { authState.value = AuthState.LoggedIn(it) }
        }
    }

    /**
     * Indexes the latest parsed profiles by device ID. For each owner, adds campsite IDs
     * observed by the campsite listener to any IDs already stored on the profile. This
     * updates the in-memory view returned by [findUser] without writing to Firestore.
     */
    private fun rebuildUserIndex() {
        usersByDeviceId = serverProfiles.associate { profile ->
            val observedIds = campsiteIdsByOwner[profile.deviceID].orEmpty()
            val indexedProfile = if (observedIds.isEmpty()) profile else {
                val ids = profile.campsiteIds.toMutableSet()
                if (ids.addAll(observedIds)) profile.copy(campsiteIds = ids.toList()) else profile
            }
            profile.deviceID to indexedProfile
        }
    }

    /**
     * Reads this device's already-loaded profile. All supported roles use the same
     * joined membership; owning or administering a lottery does not mean joining it.
     * LotteryRepository maintains joinedLotteries in its join/leave transactions.
     * Resolve IDs against live lottery records without another Firestore read.
     */
    fun getJoinedLotteries(lotteries: Map<String, Lottery>): List<Lottery> {
        val user = currentUser ?: return emptyList()
        if (user.userType.trim().lowercase() !in setOf("entrant", "admin", "campsite owner")) return emptyList()
        return user.joinedLotteries.mapNotNull { lotteries[it.lotteryId] }
            .distinctBy { it.id }
            .sortedByDescending { it.period.registrationStart }
    }

    /** Admin-only overview, including each active lottery's campsites and current member profiles. */
    fun getAllActiveLotteryWaitlists(lotteries: Map<String, Lottery>): List<Lottery> {
        if (currentUser?.userType?.trim()?.equals("admin", true) != true) return emptyList()
        return lotteries.values.filterNot { it.drawn }.distinctBy { it.id }
            .sortedByDescending { it.period.registrationStart }
            .map { lottery -> lottery.copy(waitlist = lottery.waitlist.keys.associateWith(::findUser)) }
    }

    /**
     * Resolves waitlist IDs using the current user collection after checking access.
     * Missing profiles remain null so membership counts stay accurate. Embedded
     * profile copies are never used as a fallback for removed or changed users.
     */
    fun getLotteryWaitlist(lottery: Lottery?, campsites: Map<String, Campsite>): Lottery? {
        if (lottery == null || !LotteryRepository.canViewLotteryWaitlist(currentUser, lottery, campsites)) return null
        return lottery.copy(waitlist = lottery.waitlist.keys.associateWith(::findUser))
    }

    /**
     * Adds a user to Firestore.
     *
     * @param newUser The user to save. [User.deviceID] is used as the document ID.
     */
    fun addUser(newUser: User) {
        userDataBase.document(newUser.deviceID).set(newUser)
    }

    /**
     * Deletes a profile and applies related cleanup through [ProfileDeletionPlan].
     *
     * Discovers records on the server and re-reads them in a transaction. Reads the
     * pending result, notification, and invitation paths for the user's lotteries
     * even if those records do not exist yet, so a concurrent draw or delivery can cause a retry.
     * Commits cleanup and profile deletion together.
     *
     * The transaction limit is applied to affected records, including derived paths.
     * Legacy relationship arrays still require discovery reads. Records newly linked
     * after discovery may require a fresh attempt or server-side cleanup.
     *
     * On success, removes the deleted user from the local list. Clears the current
     * profile and authentication state only when deleting this device's profile;
     * deleting another user does not log out the current administrator. Failure
     * does not explicitly clear local profile state.
     *
     * @param user Profile to delete, identified by [User.deviceID].
     * @return Task that succeeds after cleanup commits, or fails for an invalid ID,
     * failed server access, the document limit, or transaction errors.
     */
    fun deleteUser(user: User): Task<Void> {
        val userId = user.deviceID
        if (userId.isBlank() || '/' in userId) {
            return Tasks.forException(IllegalArgumentException("Invalid profile ID"))
        }
        val limitError = "Profile cleanup exceeds the client transaction limit. Server cleanup is required."
        val messages = db.collection("messages")
        val reads = listOf(
            userDataBase,
            db.collection("campsites"),
            db.collection("bookingSchedules"),
            db.collection("reservations"),
            db.collectionGroup("lottery"),
            db.collection("notifications").whereEqualTo("userId", userId),
            messages.whereEqualTo("senderId", userId),
            messages.whereEqualTo("recipientId", userId),
            db.collection("lotteryDrawResults").whereArrayContains("remainingEntrantIds", userId)
        ).map { it.get(Source.SERVER) }
        return Tasks.whenAllSuccess<QuerySnapshot>(reads)
            .onSuccessTask { snapshots ->
                val discovered = snapshots.flatMap { it.documents }.associateBy { it.reference.path }
                val fields = discovered.mapValues { (_, snapshot) -> snapshot.data.orEmpty() }
                val target = userDataBase.document(userId)
                val scope = ProfileDeletionPlan.discover(userId, fields)
                val refs = (scope.paths - target.path).associateWith { discovered[it]?.reference ?: db.document(it) } +
                    (target.path to target)
                check(refs.size <= 450) { limitError }
                db.runTransaction<Void> { transaction ->
                    val docs = refs.values.map { transaction.get(it) }
                        .filter { it.exists() }.associateTo(mutableMapOf()) { it.reference.path to it.data.orEmpty() }

                    // A join or leave writes the profile and lottery copies together. Restart
                    // discovery if those links or the affected lottery's identity have moved.
                    val profileFields = listOf("joinedLotteries", "campsiteIds")
                    check(profileFields.all { docs[target.path]?.get(it) == fields[target.path]?.get(it) } &&
                        ProfileDeletionPlan.structuralRelationshipsMatch(scope.structuralLotteryPaths, fields, docs)) {
                        "Profile relationships changed during cleanup. Retry profile deletion."
                    }

                    val queriedDrawIds = refs.keys.filter { it.startsWith("lotteryDrawResults/") }
                        .map { it.substringAfter('/') }
                    val affectedDrawIds = ProfileDeletionPlan.participatingLotteryIds(userId, fields) +
                        ProfileDeletionPlan.participatingLotteryIds(userId, docs) + queriedDrawIds
                    val additionalPaths = affectedDrawIds.flatMap { id ->
                        val recipientDocumentId = "${id}_$userId"
                        listOf("lotteryDrawResults/$id", "notifications/$recipientDocumentId", "reservations/$recipientDocumentId")
                    }.filterNot { it in refs }
                    check(refs.size + additionalPaths.size <= 450) { limitError }
                    for (path in additionalPaths) {
                        val document = transaction.get(db.document(path))
                        if (document.exists()) docs[path] = document.data.orEmpty()
                    }
                    ProfileDeletionPlan.build(userId, docs, System.currentTimeMillis()).forEach { (path, fields) ->
                        if (fields == null) transaction.delete(db.document(path))
                        else transaction.update(db.document(path), fields)
                    }
                    null
                }
            }.addOnSuccessListener {
                serverProfiles = serverProfiles.filterNot { it.deviceID == userId }
                usersByDeviceId = usersByDeviceId - userId
                if (currentDeviceID == userId) {
                    authState.value = AuthState.NotRegistered
                }
            }
    }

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
     * Gets a user's device ID.
     *
     * @param context User's current device context. Stores unique Android ID.
     * @return Returns the user's Android ID as a string.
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
            authState.value = AuthState.Error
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
        authState.value = currentUser?.let { AuthState.LoggedIn(it) } ?: AuthState.NotRegistered
    }
}
