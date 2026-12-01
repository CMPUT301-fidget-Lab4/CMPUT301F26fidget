package com.example.myapplication.data.firebase

import com.example.myapplication.features.notification.AppNotification
import com.example.myapplication.features.notification.CO_HOST_INVITATION_NOTIFICATION_TYPE
import com.example.myapplication.features.notification.CoHostInvitation
import com.example.myapplication.features.notification.CoHostInvitationStatus
import com.example.myapplication.features.notification.LotteryNotificationInbox
import com.example.myapplication.features.notification.MAX_WAITLIST_NOTIFICATION_LENGTH
import com.example.myapplication.features.notification.MESSAGE_NOTIFICATIONS
import com.example.myapplication.features.notification.MESSAGE_NOTIFICATION_ID_PREFIX
import com.example.myapplication.features.notification.MESSAGE_NOTIFICATION_TYPE
import com.example.myapplication.features.notification.PENDING_NOTIFICATION_DRAWS
import com.example.myapplication.features.notification.SentNotificationHistory
import com.example.myapplication.features.notification.SentWaitlistNotification
import com.example.myapplication.features.notification.SYSTEM_NOTIFICATIONS
import com.example.myapplication.features.notification.WAITLIST_NOTIFICATIONS
import com.example.myapplication.features.notification.WAITLIST_NOTIFICATION_TYPE
import com.example.myapplication.features.notification.buildResultNotifications
import android.util.Log
import com.example.myapplication.features.notification.mergeNotificationLogs
import com.google.android.gms.tasks.Task
import com.google.firebase.Firebase
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import com.google.firebase.firestore.ListenerRegistration
import java.time.LocalDateTime

private const val TAG = "LotteryNotifications"
private const val RETRY_DELAY_MS = 5_000L
private const val RECIPIENTS_PER_TRANSACTION = 100
private val WAITLIST_NOTIFICATION_ID = Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")

/** Stores personalized waitlist updates and delivers notifications from the signed-in inbox.
 *
 * @property db The firestore instance to use.
 * @property inbox Latest inbox for observed profile, shared by the dashboard and notifications
 * screen.
 *
 * major role - central part
 * implements - contains logic for story
 * The user stories this file works with are:
 * US 01.03, 01.05.01 & 01.07.02 (recieving notifications) | major role
 * US 01.03.01 & 01.03.02 (win and lose notification) | implements
 * US 02.10.01 (owner sends notifcations to waitlist entrants) | implements
 * US 02.10.02 (owner sees all notifications sent) | implements
 * US 03.08.01 (admin reviews logs of all notifications) | implements
 *
 */
class NotificationRepository(
    private val db: FirebaseFirestore = Firebase.firestore
) {
    private val notifications = db.collection(SYSTEM_NOTIFICATIONS)
    private val pendingDraws = db.collection(PENDING_NOTIFICATION_DRAWS)
    private val users = db.collection("users")
    private val currentInbox = MutableStateFlow(LotteryNotificationInbox())
    /** Latest inbox for the observed profile, shared by the dashboard and notifications screen. */
    val inbox = currentInbox.asStateFlow()

    private val postedUnreadByInbox = mutableMapOf<Pair<String, String>, MutableSet<String>>()

    /**
     * Submits one message to an entrant. Firestore checks the sender's authority and the recipient's
     * waitlist membership before committing. Reusing [submissionId] for an unchanged
     * draft lets a confirmed retry succeed while preserving the original sent time, recipient name,
     * and read status.
     */
    internal suspend fun sendWaitlistNotification(
        senderId: String,
        recipientId: String,
        campsiteId: String,
        lotteryId: String,
        message: String,
        submissionId: String
    ) {
        val trimmed = message.trim()
        require(trimmed.isNotEmpty()) { "Enter a notification message." }
        require(trimmed.length <= MAX_WAITLIST_NOTIFICATION_LENGTH) { "The notification message is too long." }
        require(listOf(senderId, recipientId, campsiteId, lotteryId).all { it.isNotBlank() && '/' !in it }) {
            "The notification has an invalid profile, campsite, or lottery."
        }
        require(senderId != recipientId) { "Choose another profile." }
        require(WAITLIST_NOTIFICATION_ID.matches(submissionId)) { "Invalid notification ID." }

        val fields = mapOf(
            "id" to submissionId,
            "userId" to recipientId,
            "senderId" to senderId,
            "campsiteId" to campsiteId,
            "lotteryId" to lotteryId,
            "type" to WAITLIST_NOTIFICATION_TYPE,
            "message" to trimmed
        )
        val reference = db.collection(WAITLIST_NOTIFICATIONS).document(submissionId)
        try {
            db.runTransaction { transaction ->
                val recipientName = transaction.get(users.document(recipientId)).get("name") as? String
                val sentFields = fields + mapOf("read" to false, "sentAt" to FieldValue.serverTimestamp())
                val namedFields = recipientName?.takeIf { it.isNotBlank() }
                    ?.let { sentFields + ("recipientName" to it) } ?: sentFields
                transaction.set(reference, namedFields)
                Unit
            }.await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            try {
                // A connection failure can leave the original commit unconfirmed. The rules allow
                // this update only when the sender already committed this exact draft.
                db.runTransaction { transaction ->
                    transaction.update(reference, fields)
                    Unit
                }.await()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (retryError: Exception) {
                if (retryError !== error) error.addSuppressed(retryError)
                throw error
            }
        }
    }

    /**
     * Observes the current sender's complete history. The server must first confirm query access
     * before cached records can be shown. Cancelling collection removes the Firestore listener.
     */
    internal fun observeSentNotifications(senderId: String): Flow<SentNotificationHistory> = flow {
        emit(SentNotificationHistory())
        val query = db.collection(WAITLIST_NOTIFICATIONS).whereEqualTo("senderId", senderId)
        var confirmedAccess = false
        observeQuerySnapshots(query, showCachedSnapshots = true).collect { snapshot ->
            val fromCache = snapshot.metadata.isFromCache
            if (!fromCache) confirmedAccess = true
            if (!confirmedAccess) return@collect

            val committed = snapshot.documents.filterNot { it.metadata.hasPendingWrites() }
            val notifications = committed.mapNotNull { document ->
                try {
                    document.sentWaitlistNotification(senderId)
                } catch (_: RuntimeException) {
                    null
                }
            }
            emit(
                SentNotificationHistory(
                    notifications = notifications.sortedWith(
                        compareByDescending<SentWaitlistNotification> { it.sentAt }.thenBy { it.id }
                    ),
                    loading = false,
                    loadFailed = notifications.size != committed.size,
                    fromCache = fromCache
                )
            )
        }
    }.catch { failure ->
        if (failure !is Exception || failure is CancellationException) throw failure
        emit(SentNotificationHistory(loading = false, loadFailed = true))
    }

    /** Interprets a sent record without requiring the optional name on older documents. */
    private fun DocumentSnapshot.sentWaitlistNotification(senderId: String): SentWaitlistNotification? {
        if (getString("senderId") != senderId || getString("type") != WAITLIST_NOTIFICATION_TYPE) return null
        return SentWaitlistNotification(
            id = id,
            recipientId = getString("userId") ?: return null,
            recipientName = get("recipientName") as? String,
            campsiteId = getString("campsiteId") ?: return null,
            message = getString("message") ?: return null,
            sentAt = getTimestamp("sentAt")?.toDate()?.time ?: return null
        )
    }

    private data class InboxPage(
        val notifications: List<AppNotification> = emptyList(),
        val loading: Boolean = true,
        val loadFailed: Boolean = false,
        val fromCache: Boolean = false
    )

    /** Call once in the foreground lifecycle. Cancelling the coroutine removes the listener. */
    suspend fun deliverLotteryResults() {
        observeAndDeliver(pendingDraws, "Could not deliver lottery results") { snapshot ->
            deliverEach(snapshot.documents) { document ->
                do {
                    currentCoroutineContext().ensureActive()
                    val hasMore = deliverLotteryResultChunk(document.reference).await()
                } while (hasMore)
            }
        }
    }

    /**
     * Processes a bounded group from the current pending result. Firestore retries competing
     * clients against the latest pending document. Each committed group advances the result
     * together with its notification writes, so failures and restarts can resume safely.
     */
    internal fun deliverLotteryResultChunk(result: DocumentReference): Task<Boolean> =
        db.runTransaction { transaction ->
            val snapshot = transaction.get(result)
            if (!snapshot.exists()) return@runTransaction false

            val remaining = snapshot.recipientIds("remainingEntrantIds")
            val currentRecipients = remaining.take(RECIPIENTS_PER_TRANSACTION)
            val remainingAfterCommit = remaining.drop(currentRecipients.size)
            val winners = snapshot.recipientIds("winnerIds").toSet()
            if (currentRecipients.isNotEmpty()) {
                val campsiteName = checkNotNull(snapshot.getString("campsiteName"))
                val resultNotifications = buildResultNotifications(
                    result.id,
                    campsiteName,
                    currentRecipients,
                    currentRecipients.filter { it in winners }
                )
                val newNotifications = resultNotifications.mapNotNull { notification ->
                    val userExists = transaction.get(users.document(notification.userId)).exists()
                    val notificationRef = notifications.document(notification.id)
                    if (userExists && !transaction.get(notificationRef).exists()) {
                        notificationRef to notification
                    } else {
                        null
                    }
                }
                // Firestore requires every transaction read to precede the first write.
                newNotifications.forEach { (ref, notification) -> transaction.set(ref, notification) }
            }

            if (remainingAfterCommit.isEmpty()) {
                transaction.delete(result)
            } else {
                transaction.update(result, mapOf(
                    "remainingEntrantIds" to remainingAfterCommit,
                    "winnerIds" to remainingAfterCommit.filter { it in winners }
                ))
            }
            remainingAfterCommit.isNotEmpty()
        }

    /** Saves one notification under a new id. */
    fun send(notification: AppNotification, onResult: (Boolean) -> Unit = {}) {
        val doc = notifications.document()
        doc.set(notification.copy(id = doc.id))
            .addOnSuccessListener { onResult(true) }
            .addOnFailureListener { onResult(false) }
    }

    /**
     * The 200 most recent notifications for the admin log, newest first: system notifications
     * plus waitlist messages from owners. Private conversation messages are not included.
     * Firestore rules must let admins read both collections.
     */
    fun listenForLogs(
        onError: (Exception) -> Unit,
        onChange: (List<AppNotification>) -> Unit
    ): ListenerRegistration {
        var system = emptyList<AppNotification>()
        var waitlist = emptyList<AppNotification>()
        fun publish() = onChange(mergeNotificationLogs(system, waitlist))

        val systemRegistration = notifications
            .orderBy("createdAt", Query.Direction.DESCENDING).limit(200)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    onError(error)
                    return@addSnapshotListener
                }
                system = snapshot?.documents.orEmpty().mapNotNull { document ->
                    try {
                        document.systemNotification()?.copy(id = document.id)
                    } catch (_: RuntimeException) {
                        null
                    }
                }
                publish()
            }

        val waitlistRegistration = db.collection(WAITLIST_NOTIFICATIONS)
            .orderBy("sentAt", Query.Direction.DESCENDING).limit(200)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    onError(error)
                    return@addSnapshotListener
                }
                waitlist = snapshot?.documents.orEmpty().mapNotNull { document ->
                    try {
                        document.waitlistNotification()?.copy(id = "waitlist_${document.id}")
                    } catch (_: RuntimeException) {
                        null
                    }
                }
                publish()
            }

        return ListenerRegistration {
            systemRegistration.remove()
            waitlistRegistration.remove()
        }
    }
    /**
     * One lifecycle-bound subscription feeds received notifications and optional device alerts.
     * A disabled presenter leaves the persisted results available in the inbox.
     */
    internal suspend fun observeInbox(
        userId: String?,
        post: ((String, AppNotification) -> Boolean)?,
        postMessage: ((String, AppNotification) -> Boolean)? = post
    ) {
        if (currentInbox.value.userId != userId) {
            currentInbox.value = LotteryNotificationInbox(userId = userId, loading = userId != null)
        }
        if (userId == null) return

        val pages = listOf(SYSTEM_NOTIFICATIONS, WAITLIST_NOTIFICATIONS, MESSAGE_NOTIFICATIONS)
            .associateWith { InboxPage() }.toMutableMap()
        fun updatePage(collection: String, change: (InboxPage) -> InboxPage) {
            synchronized(pages) {
                pages[collection] = change(pages.getValue(collection))
                currentInbox.update { inbox ->
                    if (inbox.userId != userId) return@update inbox
                    inbox.copy(
                        notifications = pages.values.flatMap { it.notifications }.sortedByDescending { it.createdAt },
                        loading = pages.values.any { it.loading },
                        loadFailed = pages.values.any { it.loadFailed },
                        fromCache = pages.values.any { it.fromCache }
                    )
                }
            }
        }

        coroutineScope {
            for (collection in pages.keys.toList()) launch {
                observeAndDeliver(
                    db.collection(collection).whereEqualTo("userId", userId),
                    "Could not refresh notifications from $collection",
                    showCachedSnapshots = true,
                    onListenError = { updatePage(collection) { it.copy(loading = false, loadFailed = true) } }
                ) { snapshot ->
                    // Older records may address a notification to the same profile that sent it.
                    val receivedDocuments = snapshot.documents.filterNot { it.get("senderId") == userId }
                    val results = receivedDocuments.mapNotNull { document ->
                        val result = try {
                            when (collection) {
                                WAITLIST_NOTIFICATIONS -> document.waitlistNotification()
                                MESSAGE_NOTIFICATIONS -> document.messageNotification()
                                else -> document.systemNotification()?.takeUnless {
                                    it.type == WAITLIST_NOTIFICATION_TYPE || it.type == MESSAGE_NOTIFICATION_TYPE
                                }
                            }
                        } catch (_: RuntimeException) {
                            null
                        }
                        result?.takeIf { it.userId == userId }?.let {
                            val id = if (collection == MESSAGE_NOTIFICATIONS) {
                                "$MESSAGE_NOTIFICATION_ID_PREFIX${document.id}"
                            } else document.id
                            document to it.copy(id = id)
                        }
                    }
                    updatePage(collection) {
                        InboxPage(
                            notifications = results.map { it.second },
                            loading = false,
                            loadFailed = results.size != receivedDocuments.size,
                            fromCache = snapshot.metadata.isFromCache
                        )
                    }

                    // Cached or locally changed records may be shown, but cannot trigger an OS post.
                    if (!snapshot.isCommitted()) return@observeAndDeliver
                    val unread = results.filterNot { it.second.read }.toMap()
                    val postAlert = if (collection == MESSAGE_NOTIFICATIONS) postMessage else post
                    if (postAlert == null) {
                        postedUnreadByInbox[userId to collection]?.retainAll(unread.keys.map { it.id }.toSet())
                    } else {
                        postAndAcknowledgeUnread(userId, unread.keys.toList(), collection) { document ->
                            val notification = unread.getValue(document)
                            postAlert(notification.id, notification)
                        }
                    }
                }
            }
        }
    }

    /** Decodes the invitation's wire fields and keeps non-invitation records compatible. */
    private fun DocumentSnapshot.systemNotification(): AppNotification? {
        if (getString("type") != CO_HOST_INVITATION_NOTIFICATION_TYPE) {
            return toObject(AppNotification::class.java)
        }
        val savedStatus = getString("inviteStatus") ?: return null
        val status = CoHostInvitationStatus.entries.find { it.name == savedStatus } ?: return null
        val campsiteId = getString("campsiteId") ?: return null
        val primaryCampsiteId = getString("primaryCampsiteId") ?: return null
        val lotteryId = getString("lotteryId") ?: return null
        if (listOf(campsiteId, primaryCampsiteId, lotteryId).any { it.isBlank() || '/' in it } ||
            campsiteId == primaryCampsiteId
        ) return null
        val bookingStart = getString("bookingStart")?.let(LocalDateTime::parse) ?: return null
        val bookingEnd = getString("bookingEnd")?.let(LocalDateTime::parse) ?: return null
        if (!bookingStart.isBefore(bookingEnd)) return null
        val registrationStart = getString("registrationStart")?.let(LocalDateTime::parse)
        val registrationEnd = getString("registrationEnd")?.let(LocalDateTime::parse)
        if (registrationStart != null && registrationEnd != null && !registrationStart.isBefore(registrationEnd)) {
            return null
        }
        return AppNotification(
            id = id,
            userId = getString("userId") ?: return null,
            lotteryId = lotteryId,
            type = CO_HOST_INVITATION_NOTIFICATION_TYPE,
            message = getString("message") ?: return null,
            read = getBoolean("read") ?: return null,
            createdAt = getLong("createdAt") ?: return null,
            coHostInvitation = CoHostInvitation(
                campsiteId, primaryCampsiteId, bookingStart, bookingEnd, status,
                registrationStart, registrationEnd, getBoolean("allowsCustomCoHostPeriods") == true
            )
        )
    }

    /** Converts the committed Firestore timestamp to the inbox's existing sort key. */
    private fun DocumentSnapshot.waitlistNotification(): AppNotification? {
        if (getString("type") != WAITLIST_NOTIFICATION_TYPE) return null
        return AppNotification(
            userId = getString("userId") ?: return null,
            lotteryId = getString("lotteryId") ?: return null,
            type = WAITLIST_NOTIFICATION_TYPE,
            message = getString("message") ?: return null,
            read = getBoolean("read") ?: return null,
            createdAt = getTimestamp("sentAt")?.toDate()?.time ?: return null,
            campsiteName = (get("campsiteId") as? String)?.takeIf(String::isNotBlank)
        )
    }

    /** Uses fixed copy so the inbox and tray contain no text from the private conversation. */
    private fun DocumentSnapshot.messageNotification(): AppNotification? {
        val reservationId = getString("reservationId")?.takeIf { it.isNotBlank() && '/' !in it } ?: return null
        return AppNotification(
            userId = getString("userId") ?: return null,
            type = MESSAGE_NOTIFICATION_TYPE,
            message = "You received a reservation message.",
            read = getBoolean("read") ?: return null,
            createdAt = getTimestamp("sentAt")?.toDate()?.time ?: return null,
            reservationId = reservationId
        )
    }

    /** The stored read flag acknowledges an OS post. Opening the inbox does not change it. */
    internal suspend fun postAndAcknowledgeUnread(
        userId: String,
        documents: List<DocumentSnapshot>,
        collection: String = SYSTEM_NOTIFICATIONS,
        post: (DocumentSnapshot) -> Boolean
    ) {
        val posted = postedUnreadByInbox.getOrPut(userId to collection) { mutableSetOf() }
        posted.retainAll(documents.map { it.id }.toSet())
        deliverEach(documents) { document ->
            if (document.id !in posted) {
                if (!post(document)) return@deliverEach
                posted.add(document.id)
            }
            document.reference.update("read", true).await()
        }
    }

    /**
     * Delivers query snapshots until cancellation and retries after listener or delivery failures.
     * For the inbox, newer snapshots can interrupt earlier deliveries so fresh results become visible.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun observeAndDeliver(
        query: Query,
        failureMessage: String,
        showCachedSnapshots: Boolean = false,
        onListenError: (Exception) -> Unit = {},
        deliver: suspend (QuerySnapshot) -> Unit
    ) {
        observeQuerySnapshots(query, showCachedSnapshots, onListenError).conflate().let { snapshots ->
            // An inbox update should remain visible even when an earlier alert acknowledgment
            // waits for connectivity. A submitted Firestore write can finish after cancellation.
            if (showCachedSnapshots) snapshots.mapLatest(deliver) else snapshots.map(deliver)
        }.retryWhen { error, _ ->
            if (error !is Exception || error is CancellationException) return@retryWhen false
            Log.w(TAG, failureMessage, error)
            delay(RETRY_DELAY_MS)
            true
        }.collect {}
    }

    /** Listens to query as a flow. Skips cached or locally changed snapshots unless
     * [showCachedSnapshots] is true.
     */
    private fun observeQuerySnapshots(
        query: Query,
        showCachedSnapshots: Boolean,
        onListenError: (Exception) -> Unit = {}
    ): Flow<QuerySnapshot> = callbackFlow {
        val registration = query.addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
            if (error != null) {
                onListenError(error)
                close(error)
            } else if (snapshot != null && (showCachedSnapshots || snapshot.isCommitted())) {
                trySend(snapshot)
            }
        }
        awaitClose { registration.remove() }
    }

    /** Checks that the snapshot came from the server and contains no pending local writes. */
    private fun QuerySnapshot.isCommitted(): Boolean =
        !metadata.isFromCache && !metadata.hasPendingWrites()

    /** Finish independent deliveries from this snapshot before asking the listener to retry. */
    private suspend fun deliverEach(
        documents: List<DocumentSnapshot>,
        deliver: suspend (DocumentSnapshot) -> Unit
    ) {
        var failure: Exception? = null
        for (document in documents) {
            currentCoroutineContext().ensureActive()
            try {
                deliver(document)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (failure == null) failure = error
            }
        }
        failure?.let { throw it }
    }

    /** Reads distinct valid recipient IDs from a pending draw result. A missing or malformed list fails delivery. */
    private fun DocumentSnapshot.recipientIds(field: String): List<String> {
        val ids = checkNotNull(get(field) as? List<*>) { "Missing or invalid $field in result $id" }
        return ids.filterIsInstance<String>().filter { it.isNotBlank() && '/' !in it }.distinct()
    }
}
