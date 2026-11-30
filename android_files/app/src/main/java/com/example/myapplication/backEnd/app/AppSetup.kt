/*
 * This file was co-created with OpenAI Codex. Codex helped implement Firebase session
 * initialization, repository lifecycle management, and notification delivery (OpenAI, n.d.).
 *
 * OpenAI. (n.d.). Codex [AI coding agent]. https://openai.com/codex/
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



private const val LOTTERY_RETRY_DELAY_MS = 30_000L
private const val NOTIFICATION_PERMISSION_STATE = "lotteryNotificationPermission"
private const val NOTIFICATION_PERMISSION_REQUESTED = "notificationPermissionRequested"

/**
 * Prepares the Firebase session and starts activity-scoped services before showing the app.
 * Create this during `onCreate` so the permission launcher is registered before the activity starts.
 */
internal class AppSetup(
    private val activity: ComponentActivity,
    savedInstanceState: Bundle?
) {
    private var notificationPermissionRequested = activity.savedStateRegistry
        .consumeRestoredStateForKey(NOTIFICATION_PERMISSION_STATE)
        ?.getBoolean(NOTIFICATION_PERMISSION_REQUESTED)
        ?: savedInstanceState?.getBoolean(NOTIFICATION_PERMISSION_REQUESTED)
        ?: false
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

    /** Resolves the profile and calls [onReady] once the repositories are available. */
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

    /** Reuses the Firebase session and resolves its provisioned legacy profile, when present. */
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

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationPermissionRequested &&
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionRequested = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

/** Connects the repositories after Firebase has resolved the signed-in profile ID. */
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

/** Retains the notification repository and its inbox across activity recreation. */
internal class LotteryNotificationViewModel(
    val repository: NotificationRepository = NotificationRepository()
) : ViewModel()

/** Runs foreground work and closes activity-owned listeners when the activity is destroyed. */
private class RepositoryLifecycle(
    private val activity: ComponentActivity,
    private val repositories: AppRepositories,
    private val notificationPermissionGrants: Flow<Int>
) {
    fun start() {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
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

    /** Processes saved draw results and keeps the current profile's inbox up to date. */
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

    /** Schedules draw checks while the activity is started. LotteryRepository commits each draw. */
    private suspend fun watchForDueLotteryDraws(): Unit = coroutineScope {
        val lotteryRepository = repositories.lotteryRepository
        val campsiteSnapshots = repositories.campsiteRepository.snapshots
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

    /** Returns true if Firestore saves a draw or repairs a stale campsite flag. */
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
