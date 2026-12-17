/*
 * Copyright 2022 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.example.exercisesamplecompose.service

import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.health.services.client.data.ExerciseState
import androidx.health.services.client.data.ExerciseUpdate.ActiveDurationCheckpoint
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.exercisesamplecompose.data.ExerciseClientManager
import com.example.exercisesamplecompose.data.hasLocationPermission
import com.example.exercisesamplecompose.data.isExerciseInProgress
import dagger.hilt.android.AndroidEntryPoint
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

@AndroidEntryPoint
class ExerciseService : LifecycleService() {
    @Inject
    lateinit var exerciseClientManager: ExerciseClientManager

    @Inject
    lateinit var exerciseNotificationManager: ExerciseNotificationManager

    @Inject
    lateinit var exerciseServiceMonitor: ExerciseServiceMonitor

    private var isBound = false

    // Set from startExercise() off the main thread and read/updated on the main thread.
    @Volatile
    private var isStarted = false
    private val localBinder = LocalBinder()

    // Set when a warm-up is requested and cleared when the exercise is started or ended. Health
    // Services reports PREPARING some time later, so onDestroy() checks this as well.
    @Volatile
    private var warmUpRequested = false

    private suspend fun isExerciseInProgress() =
        exerciseClientManager.exerciseClient.isExerciseInProgress()

    override fun onCreate() {
        super.onCreate()
        // Collect exercise state for as long as the service is bound or started.
        lifecycleScope.launch(Dispatchers.Default) {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                exerciseServiceMonitor.monitor()
            }
        }
        // Keep the ongoing notification and its stopwatch in step with the exercise, including
        // restoring the foreground service when the app reopens onto an active exercise.
        lifecycleScope.launch {
            exerciseServiceMonitor.exerciseServiceState
                .distinctUntilChangedBy { it.exerciseState to it.activeDurationCheckpoint }
                .collect { serviceState ->
                    val state = serviceState.exerciseState ?: return@collect
                    if (state.isEnded) {
                        removeOngoingActivityNotification()
                        return@collect
                    }
                    if (state != ExerciseState.ACTIVE && !state.isPaused) return@collect
                    val activeDuration =
                        serviceState.activeDurationCheckpoint?.let {
                            currentActiveDuration(it, state)
                        }
                    if (!isStarted && isBound) {
                        restoreForeground(activeDuration ?: Duration.ZERO, state.isPaused)
                    } else if (activeDuration != null) {
                        exerciseNotificationManager.updateStopwatch(activeDuration, state.isPaused)
                    }
                }
        }
    }

    /**
     * Prepare exercise in this service's coroutine context.
     */
    suspend fun prepareExercise() {
        warmUpRequested = true
        exerciseClientManager.prepareExercise()
    }

    /**
     * Start exercise in this service's coroutine context.
     *
     * @throws IllegalStateException if the system does not allow the service to start, for
     * example while the app is in the background.
     */
    suspend fun startExercise() {
        // Start ourself so that the exercise keeps running after our clients unbind.
        startService(Intent(this, this::class.java))
        isStarted = true
        try {
            postOngoingActivityNotification()
            exerciseClientManager.startExercise()
        } catch (e: Exception) {
            // The exercise did not start, so don't stay started or in the foreground.
            isStarted = false
            removeOngoingActivityNotification()
            stopSelf()
            throw e
        }
        warmUpRequested = false
    }

    /**
     * Pause exercise in this service's coroutine context.
     */
    suspend fun pauseExercise() {
        exerciseClientManager.pauseExercise()
    }

    /**
     * Resume exercise in this service's coroutine context.
     */
    suspend fun resumeExercise() {
        exerciseClientManager.resumeExercise()
    }

    /**
     * End exercise in this service's coroutine context.
     */
    suspend fun endExercise() {
        exerciseClientManager.endExercise()
        warmUpRequested = false
        removeOngoingActivityNotification()
    }

    /** Wear OS 3.0 reserves two buttons for the OS. For devices with more than 2 buttons,
     * consider implementing a "press" to mark lap feature**/
    fun markLap() {
        lifecycleScope.launch {
            exerciseClientManager.markLap()
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {
        super.onStartCommand(intent, flags, startId)

        Log.d(TAG, "onStartCommand")

        if (intent == null) {
            // Restarted by the system (START_STICKY): keep the foreground notification it
            // preserved, and stop if no exercise is running.
            isStarted = true
            if (!isBound) {
                stopSelfIfNotRunning()
            }
        }
        // If our process is stopped, we might have an active exercise. We want the system to
        // recreate our service so that we can present the ongoing notification in that case.
        return START_STICKY
    }

    private fun stopSelfIfNotRunning() {
        lifecycleScope.launch {
            // We may have been restarted by the system. Check for an ongoing exercise.
            if (!isExerciseInProgress()) {
                // We have nothing to do, so we can stop.
                stopSelf()
            }
        }
    }

    override fun onBind(intent: Intent): IBinder {
        super.onBind(intent)

        handleBind()

        return localBinder
    }

    override fun onRebind(intent: Intent?) {
        super.onRebind(intent)

        handleBind()
    }

    private fun handleBind() {
        isBound = true
    }

    override fun onUnbind(intent: Intent?): Boolean {
        isBound = false
        lifecycleScope.launch {
            // Client can unbind because it went through a configuration change, in which case it
            // will be recreated and bind again shortly. Wait a few seconds, and if still not bound,
            // manage our lifetime accordingly.
            delay(UNBIND_DELAY)
            if (!isBound) {
                stopSelfIfNotRunning()
            }
        }
        // Allow clients to re-bind. We will be informed of this in onRebind().
        return true
    }

    override fun onDestroy() {
        // Need to cancel [prepareExercise()] to prevent battery drain. Do it here, rather than
        // before stopping ourself, because we are also destroyed when our last client unbinds
        // while we are not started.
        val state = exerciseServiceMonitor.exerciseServiceState.value.exerciseState
        val warmUpPending = warmUpRequested && (state == null || state.isEnded)
        if (state == ExerciseState.PREPARING || warmUpPending) {
            Log.d(TAG, "Cancelling exercise warm-up")
            // Ignore async result
            exerciseClientManager.exerciseClient.endExerciseAsync()
        }
        super.onDestroy()
    }

    fun removeOngoingActivityNotification() {
        // Not guarded by foregroundServiceType: before API 34 it keeps its value after
        // stopForeground(), and stopForeground() is safe to call when not in the foreground.
        Log.d(TAG, "Removing ongoing activity notification")
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun restoreForeground(activeDuration: Duration, isPaused: Boolean) {
        try {
            startService(Intent(this, this::class.java))
            postOngoingActivityNotification(activeDuration, isPaused)
            isStarted = true
        } catch (e: Exception) {
            // The system may disallow starting a foreground service here (for example if the watch
            // is asleep, the app was backgrounded, or permissions were revoked).
            Log.w(TAG, "Unable to restore foreground service", e)
            removeOngoingActivityNotification()
            stopSelf()
        }
    }

    // A checkpoint holds the active duration at the time it was taken, so while the exercise is
    // active, add the time since then.
    private fun currentActiveDuration(
        checkpoint: ActiveDurationCheckpoint,
        state: ExerciseState
    ): Duration {
        if (state != ExerciseState.ACTIVE) return checkpoint.activeDuration
        val sinceCheckpoint = Duration.between(checkpoint.time, Instant.now())
        return checkpoint.activeDuration.plus(sinceCheckpoint.coerceAtLeast(Duration.ZERO))
    }

    private fun postOngoingActivityNotification(
        activeDuration: Duration = Duration.ZERO,
        isPaused: Boolean = false
    ) {
        Log.d(TAG, "Posting ongoing activity notification")

        exerciseNotificationManager.createNotificationChannel()
        ServiceCompat.startForeground(
            this,
            ExerciseNotificationManager.NOTIFICATION_ID,
            exerciseNotificationManager.buildNotification(activeDuration, isPaused),
            // Starting with Wear 5 (API 34), startForeground should be called with
            // foregroundServiceTypes
            foregroundServiceTypes()
        )
    }

    private fun foregroundServiceTypes(): Int {
        val location =
            if (hasLocationPermission()) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        val health =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
            } else {
                0
            }
        return location or health
    }

    /** Local clients will use this to access the service. */
    inner class LocalBinder : Binder() {
        fun getService() = this@ExerciseService

        val exerciseServiceState: Flow<ExerciseServiceState>
            get() = this@ExerciseService.exerciseServiceMonitor.exerciseServiceState
    }

    companion object {
        private const val TAG = "ExerciseService"
        private val UNBIND_DELAY = 3.seconds
    }
}
