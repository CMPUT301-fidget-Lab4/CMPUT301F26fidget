/*
 * OpenAI Codex assisted with implementing Firebase session initialization,
 * repository lifecycle management, and notification delivery.
 * https://openai.com/codex/
 */

package com.example.myapplication.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.myapplication.data.firebase.BookingScheduleRepository
import com.example.myapplication.data.firebase.CampsiteRepository
import com.example.myapplication.data.firebase.FeedbackRepository
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.data.firebase.MessageRepository
import com.example.myapplication.data.firebase.NotificationRepository
import com.example.myapplication.data.firebase.ReservationRepository
import com.example.myapplication.data.firebase.UserRepository
import com.example.myapplication.features.lottery.LotteryDrawOutcome
import com.example.myapplication.features.notification.AndroidLotteryNotificationPresenter
import com.example.myapplication.features.profile.AuthState
import com.example.myapplication.frontEnd.theme.MyApplicationTheme
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull



/** Bounds retries after a failed or stale Firestore draw check. */
private const val LOTTERY_RETRY_DELAY_MS = 30_000L
/** SavedStateRegistry key for the activity-owned permission prompt state. */
private const val NOTIFICATION_PERMISSION_STATE = "lotteryNotificationPermission"
/** Boolean key shared by the saved-state provider and the legacy activity bundle. */
private const val NOTIFICATION_PERMISSION_REQUESTED = "notificationPermissionRequested"

/**
 * Prepares the Firebase session and starts activity-scoped services before showing the app.
 *
 * Construct during [MainActivity.onCreate] to register the permission launcher before the activity starts.
 *
 * @param activity Owns the Compose content, permission launcher, and coroutine lifecycle.
 * @param savedInstanceState Supplies a fallback for permission state saved in the activity bundle.
 */
internal class AppSetup(
    private val activity: ComponentActivity,
    savedInstanceState: Bundle?
) {
    /** Records the prompt attempt for the current activity and its saved state. */
    private var notificationPermissionRequested = activity.savedStateRegistry
        .consumeRestoredStateForKey(NOTIFICATION_PERMISSION_STATE)
        ?.getBoolean(NOTIFICATION_PERMISSION_REQUESTED)
        ?: savedInstanceState?.getBoolean(NOTIFICATION_PERMISSION_REQUESTED)
        ?: false
    /** Emits a new generation on permission grants so inbox delivery can retry. */
    private val notificationPermissionGrants = MutableStateFlow(0)
    private val notificationPermissionLauncher =
        activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) notificationPermissionGrants.value++
        }

    init {
        activity.savedStateRegistry.registerSavedStateProvider(NOTIFICATION_PERMISSION_STATE) {
            Bundle().apply { putBoolean(NOTIFICATION_PERMISSION_REQUESTED, notificationPermissionRequested) }
        }
    }

    /**
     * Shows startup progress, resolves the session profile, and starts [RepositoryLifecycle].
     *
     * The activity coroutine presents a retry action if profile resolution fails. Once the app is
     * ready, it waits for a signed-in profile while resumed before requesting notification permission.
     *
     * @param onReady Installs the application UI with the initialized repositories.
     */
    fun start(onReady: (AppRepositories) -> Unit) {
        val retry = { start(onReady) }
        showSessionStatus(retry = retry)
        activity.lifecycleScope.launch {
            val profileId = try {
                resolveProfileId()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("ProfileSession", "Could not resolve the Firebase profile", error)
                showSessionStatus(failed = true, retry = retry)
                return@launch
            }
            val repositories = setupRepositories(activity, profileId)
            RepositoryLifecycle(activity, repositories, notificationPermissionGrants).start()
            onReady(repositories)
            activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                // Device permission also covers messages and is independent of lottery preferences.
                repositories.userRepository.authState.filterIsInstance<AuthState.LoggedIn>().first()
                requestNotificationPermissionIfNeeded()
            }
        }
    }

    /**
     * Resolves the application profile ID for the Firebase session using a server lookup.
     *
     * An anonymous sign-in supplies a UID when Firebase has no current session. An existing profile
     * binding associates the UID with a provisioned legacy profile ID.
     *
     * @return The provisioned profile ID, or the Firebase UID when no binding exists.
     * @throws IllegalStateException If sign-in has no user or the binding has a missing or invalid ID.
     */
    private suspend fun resolveProfileId(): String {
        val auth = FirebaseAuth.getInstance()
        val uid = auth.currentUser?.uid ?: checkNotNull(auth.signInAnonymously().await().user).uid
        val binding = FirebaseFirestore.getInstance().collection("profileAuth").document(uid)
            .get(Source.SERVER).await()
        if (!binding.exists()) return uid
        val profileId = checkNotNull(binding.getString("profileId"))
        check(profileId.isNotBlank() && '/' !in profileId) { "Invalid profile binding" }
        return profileId
    }

    /**
     * Replaces the activity content with startup progress or a retryable connection error.
     *
     * @param retry Restarts setup when the error screen's button is pressed.
     */
    private fun showSessionStatus(failed: Boolean = false, retry: () -> Unit) {
        activity.setContent {
            MyApplicationTheme {
                Column(
                    modifier = Modifier.fillMaxSize().safeDrawingPadding(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (failed) {
                        Text("Unable to connect to your account.")
                        Button(onClick = retry) { Text("Try again") }
                    } else {
                        CircularProgressIndicator()
                    }
                }
            }
        }
    }

    /**
     * Prompts on Android 13 or later when permission is missing and this activity has not asked.
     *
     * The saved-state flag persists the attempt across activity recreation.
     */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationPermissionRequested &&
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionRequested = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

/**
 * Connects the repositories after Firebase resolves the session profile.
 *
 * The campsite catalog and lottery repository share the same lottery instance. The lottery
 * uses the live campsite and user lookups, and ownership snapshots update the profile cache.
 *
 * @param activity Owns the [LotteryNotificationViewModel] whose repository is reused on recreation.
 * @param profileId Application profile ID resolved for the Firebase session.
 * @return Dependencies for [MainActivity] and the activity's foreground work.
 */
private fun setupRepositories(activity: ComponentActivity, profileId: String): AppRepositories {
    val scheduleRepository = BookingScheduleRepository()
    val reservationRepository = ReservationRepository(scheduleRepository, sessionProfileId = profileId)
    val userRepository = UserRepository(profileId)
    val notificationViewModel = ViewModelProvider(activity)[LotteryNotificationViewModel::class.java]
    val messageRepository = MessageRepository()
    val feedbackRepository = FeedbackRepository()

    // The lottery looks up campsites when it reads data. Both repositories are available by then.
    lateinit var campsiteRepository: CampsiteRepository
    val lotteryRepository = LotteryRepository(
        campsiteLookup = { campsiteId -> campsiteRepository.findCampsite(campsiteId) },
        userLookup = userRepository::findUser,
        sessionProfileId = profileId
    )
    campsiteRepository = CampsiteRepository(
        sharedLotteryRepository = lotteryRepository,
        onOwnershipSnapshot = userRepository::updateCampsiteOwnership
    )

    return AppRepositories(
        profileId = profileId,
        scheduleRepository = scheduleRepository,
        reservationRepository = reservationRepository,
        userRepository = userRepository,
        notificationRepository = notificationViewModel.repository,
        messageRepository = messageRepository,
        feedbackRepository = feedbackRepository,
        lotteryRepository = lotteryRepository,
        campsiteRepository = campsiteRepository
    )
}

/**
 * Groups the initialized repositories passed to the navigation host and foreground services.
 *
 * @property profileId Active session's application profile ID, which may differ from the Firebase UID.
 * @property notificationRepository Activity ViewModel's retained notification repository.
 */
internal class AppRepositories(
    val profileId: String,
    val scheduleRepository: BookingScheduleRepository,
    val reservationRepository: ReservationRepository,
    val userRepository: UserRepository,
    val notificationRepository: NotificationRepository,
    val messageRepository: MessageRepository,
    val feedbackRepository: FeedbackRepository,
    val lotteryRepository: LotteryRepository,
    val campsiteRepository: CampsiteRepository
)

/**
 * Retains the notification repository and its inbox across activity recreation.
 *
 * @property repository Source of the inbox and operations for notification delivery.
 */
internal class LotteryNotificationViewModel(
    val repository: NotificationRepository = NotificationRepository()
) : ViewModel()

/** Runs foreground work and closes activity-owned listeners when the activity is destroyed. */
private class RepositoryLifecycle(
    private val activity: ComponentActivity,
    private val repositories: AppRepositories,
    private val notificationPermissionGrants: Flow<Int>
) {
    /**
     * Runs inbox delivery and draw checks while the activity is started.
     *
     * Closes the campsite and user repositories when the activity is destroyed.
     */
    fun start() {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            /** Detaches the Firestore listeners owned by this activity. */
            override fun onDestroy(owner: LifecycleOwner) {
                repositories.campsiteRepository.close()
                repositories.userRepository.close()
            }
        })
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { deliverLotteryNotifications() }
                launch { watchForDueLotteryDraws() }
            }
        }
    }

    /**
     * Processes persisted lottery results and rebinds the inbox when the profile or permission changes.
     *
     * Posts lottery alerts for profiles that enable them. Message alerts use the separate message
     * presenter. A newly granted Android permission lets unread notifications be retried.
     */
    private suspend fun deliverLotteryNotifications(): Unit = coroutineScope {
        val notificationRepository = repositories.notificationRepository
        val messagePresenter by lazy {
            AndroidLotteryNotificationPresenter.createForMessages(activity.applicationContext)
        }
        launch { notificationRepository.deliverLotteryResults() }

        val profileAlerts = repositories.userRepository.userSnapshots.map { snapshot ->
            snapshot.currentUser?.let { it.deviceID to it.lotteryAlertsEnabled }
        }.distinctUntilChanged()
        // An Android permission grant lets the inbox observer retry unread alerts.
        profileAlerts.combine(notificationPermissionGrants) { profile, _ -> profile }
            .collectLatest { profile ->
                val userId = profile?.first
                val alertsEnabled = profile?.second == true
                val lotteryPresenter = if (alertsEnabled) {
                    AndroidLotteryNotificationPresenter.create(activity.applicationContext)
                } else null
                notificationRepository.observeInbox(userId, lotteryPresenter?.let { it::post }) { id, notification ->
                    messagePresenter?.post(id, notification) == true
                }
            }
    }

    /**
     * Schedules foreground draw checks and refreshes lottery references when user snapshots change.
     *
     * Campsite and lottery updates wake an idle check. The next draw time and listener retry
     * interval also bound the wait. The repository commits the draw or repairs a stale campsite
     * flag, and unsuccessful attempts pause to avoid repeatedly checking the same snapshot.
     */
    private suspend fun watchForDueLotteryDraws(): Unit = coroutineScope {
        val lotteryRepository = repositories.lotteryRepository
        val campsiteSnapshots = repositories.campsiteRepository.snapshots
        /** Selects campsite IDs whose persisted lottery flag calls for a draw or flag-repair check. */
        fun activeCampsiteIds(snapshot: CampsiteRepository.Snapshot): Set<String> =
            snapshot.campsitesMap.filterValues { it.inLottery }.keys
        launch {
            repositories.userRepository.userSnapshots.collect {
                lotteryRepository.refreshReferences()
            }
        }

        // One pending wake-up is enough because each check reads the latest data.
        val drawScheduleChanges = Channel<Unit>(Channel.CONFLATED)
        val drawObserver = launch {
            campsiteSnapshots.map(::activeCampsiteIds).distinctUntilChanged()
                .combine(lotteryRepository.snapshots) { _, _ -> Unit }
                .collect { drawScheduleChanges.trySend(Unit) }
        }

        try {
            while (isActive) {
                // Reuses the Firestore listener or restarts it if an error closed it.
                lotteryRepository.startListening()
                val activeCampsites = activeCampsiteIds(campsiteSnapshots.value)
                val delayUntilDraw = lotteryRepository.timeUntilNextDrawMillis(activeCampsites)

                // Zero means a draw or campsite flag repair is due now.
                if (delayUntilDraw != 0L) {
                    val delayUntilListenerRetry = LOTTERY_RETRY_DELAY_MS.takeIf {
                        lotteryRepository.listenerError != null
                    }
                    val delayUntilNextCheck = listOfNotNull(delayUntilDraw, delayUntilListenerRetry).minOrNull()
                    if (delayUntilNextCheck == null) {
                        drawScheduleChanges.receive()
                    } else {
                        withTimeoutOrNull(delayUntilNextCheck) { drawScheduleChanges.receive() }
                    }
                    continue
                }

                // Discard the wake-up for data already checked and wait for fresh changes after the draw.
                drawScheduleChanges.tryReceive()
                val savedDrawOrRepair = attemptDueLotteryDraws(activeCampsites)
                if (savedDrawOrRepair) {
                    // A Firestore update can wake the next check early.
                    withTimeoutOrNull(LOTTERY_RETRY_DELAY_MS) { drawScheduleChanges.receive() }
                } else {
                    // A failed or skipped attempt can still look due locally. Pause before retrying.
                    delay(LOTTERY_RETRY_DELAY_MS)
                }
            }
        } finally {
            drawObserver.cancel()
            drawScheduleChanges.close()
        }
    }

    /**
     * Checks the flagged campsites through [LotteryRepository.drawClosedLotteries].
     *
     * Logs committed draws and failures. Cancellation still stops the foreground coroutine.
     *
     * @return Whether this check committed a draw or repaired a stale campsite flag.
     */
    private suspend fun attemptDueLotteryDraws(activeCampsiteIds: Set<String>): Boolean {
        return try {
            val outcomes = repositories.lotteryRepository.drawClosedLotteries(activeCampsiteIds).await()
            outcomes.forEach { outcome ->
                when (outcome) {
                    is LotteryDrawOutcome.Committed ->
                        Log.i("LotteryAutoDraw", "Drew lottery ${outcome.lotteryId}")
                    is LotteryDrawOutcome.Failed ->
                        Log.e("LotteryAutoDraw", "Could not draw lottery ${outcome.lotteryId}", outcome.error)
                    is LotteryDrawOutcome.Repaired, is LotteryDrawOutcome.Skipped -> Unit
                }
            }
            outcomes.any { it is LotteryDrawOutcome.Committed || it is LotteryDrawOutcome.Repaired }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e("LotteryAutoDraw", "Could not check closed lotteries", error)
            false
        }
    }
}
