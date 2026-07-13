package com.matzuka.app.assistant

import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.matzuka.app.alert.AlertNotificationFactory
import com.matzuka.app.app.SosApplication
import com.matzuka.app.listening.ListeningForegroundService
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class SosVoiceInteractionService : VoiceInteractionService() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var readyToken = 0L

    fun requestIncidentSession(args: Bundle) {
        mainHandler.post {
            runCatching { showSession(args, 0) }
                .onSuccess {
                    (application as SosApplication).applicationScope.launch {
                        (application as SosApplication).diagnostics.event("assistant", "show_session_requested")
                    }
                }
                .onFailure { failure ->
                    (application as SosApplication).applicationScope.launch {
                        (application as SosApplication).diagnostics.event("assistant", "show_session_failed", failure.javaClass.simpleName)
                    }
                }
        }
    }

    override fun onPrepareToShowSession(args: Bundle, flags: Int) {
        super.onPrepareToShowSession(args, flags)
        (application as SosApplication).applicationScope.launch {
            (application as SosApplication).diagnostics.event(
                "assistant",
                "prepare_show_session",
                "incident=${args.getString(SosVoiceInteractionSession.ARG_INCIDENT_ID).orEmpty()} flags=$flags",
            )
        }
    }

    override fun onShowSessionFailed(args: Bundle) {
        val incidentId = args.getString(SosVoiceInteractionSession.ARG_INCIDENT_ID).orEmpty()
        val notificationShown = incidentId.isNotBlank() && runCatching {
            AlertNotificationFactory(this).show(incidentId)
        }.isSuccess
        (application as SosApplication).applicationScope.launch {
            (application as SosApplication).diagnostics.event(
                "assistant",
                "show_session_callback_failed",
                "incident=$incidentId notificationShown=$notificationShown",
            )
        }
    }

    override fun onReady() {
        super.onReady()
        val app = application as SosApplication
        if (!app.assistantStatus.isActive()) {
            app.applicationScope.launch { app.diagnostics.event("assistant", "ready_ignored_not_active") }
            return
        }
        readyToken = lifecycleSequence.incrementAndGet()
        activeReadyToken.set(readyToken)
        setDisabledShowContext(
            VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT,
        )
        AssistantSessionGateway.attach(this)
        app.applicationScope.launch {
            val settings = app.settings.current()
            app.health.update { it.copy(assistantActive = true) }
            if (settings.setupCompleted && settings.protectionEnabled) {
                val requested = ListeningForegroundService.start(this@SosVoiceInteractionService, source = "assistant_ready")
                app.diagnostics.event("assistant", "listener_request", "requested=$requested")
            }
            app.emergencyCoordinator.resumePendingIncident()
            app.diagnostics.event("assistant", "ready")
        }
    }

    override fun onShutdown() {
        AssistantSessionGateway.detach(this)
        val token = readyToken
        val app = application as SosApplication
        app.applicationScope.launch {
            var active = app.assistantStatus.isActive()
            for (attempt in 0 until 6) {
                if (activeReadyToken.get() != token || !active) break
                delay(500L)
                active = app.assistantStatus.isActive()
            }
            val isLatest = activeReadyToken.get() == token
            app.diagnostics.event("assistant", "shutdown", "token=$token latest=$isLatest active=$active")
            if (isLatest && !active && activeReadyToken.compareAndSet(token, 0L)) {
                app.health.update { it.copy(assistantActive = false) }
                ListeningForegroundService.stop(this@SosVoiceInteractionService)
            } else {
                app.health.update { it.copy(assistantActive = active) }
            }
        }
        super.onShutdown()
    }

    override fun onDestroy() {
        val app = application as SosApplication
        app.applicationScope.launch { app.diagnostics.event("assistant", "destroyed", "token=$readyToken") }
        super.onDestroy()
    }

    private companion object {
        val lifecycleSequence = AtomicLong(0L)
        val activeReadyToken = AtomicLong(0L)
    }
}
