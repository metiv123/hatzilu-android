package com.matzuka.app.app

import android.app.Application
import android.app.ActivityManager
import android.os.Build
import com.matzuka.app.alert.AlertNotificationFactory
import com.matzuka.app.alert.AndroidCallDispatcher
import com.matzuka.app.alert.AndroidConsentLocationProvider
import com.matzuka.app.alert.AndroidEscalationAlarmPlayer
import com.matzuka.app.alert.AndroidSmsDispatcher
import com.matzuka.app.alert.EmergencyActionCoordinator
import com.matzuka.app.alert.IncidentRepository
import com.matzuka.app.assistant.AssistantStatusChecker
import com.matzuka.app.cloud.CloudGuardianFirebase
import com.matzuka.app.cloud.CloudGuardianManager
import com.matzuka.app.data.AppSettingsRepository
import com.matzuka.app.data.DiagnosticsRepository
import com.matzuka.app.detection.DetectionGate
import com.matzuka.app.detection.ExistingHelpWordDetector
import com.matzuka.app.health.HealthRepository
import com.matzuka.app.health.ProtectionStatusClient
import com.matzuka.app.listening.ListeningController
import com.matzuka.app.setup.SetupTestManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SosApplication : Application() {
    val processStartedAt: Long = System.currentTimeMillis()
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings by lazy { AppSettingsRepository(this, applicationScope) }
    val diagnostics by lazy { DiagnosticsRepository(this) }
    val health by lazy { protectionOnly("health"); HealthRepository() }
    val assistantStatus by lazy { AssistantStatusChecker(this) }
    val setupTests by lazy { protectionOnly("setupTests"); SetupTestManager(applicationScope) }
    val detectionGate by lazy { protectionOnly("detectionGate"); DetectionGate() }
    val detector by lazy { protectionOnly("detector"); ExistingHelpWordDetector(this) }
    val incidents by lazy { IncidentRepository(this, applicationScope) }
    val protectionStatus by lazy { ProtectionStatusClient(this, applicationScope) }
    val cloudGuardian by lazy {
        protectionOnly("cloudGuardian")
        CloudGuardianManager(this, applicationScope, settings, health, diagnostics)
    }
    val emergencyCoordinator by lazy {
        protectionOnly("emergencyCoordinator")
        EmergencyActionCoordinator(
            applicationScope, settings, incidents, AndroidSmsDispatcher(this), AndroidCallDispatcher(this),
            AndroidConsentLocationProvider(this), AndroidEscalationAlarmPlayer(this), AlertNotificationFactory(this),
            diagnostics, detectionGate, com.matzuka.app.assistant.AssistantSessionGateway,
        )
    }
    val listeningController by lazy {
        protectionOnly("listeningController")
        ListeningController(this, applicationScope, detector, detectionGate, emergencyCoordinator, setupTests, settings,
            assistantStatus, health, diagnostics)
    }

    override fun onCreate() {
        super.onCreate()
        CloudGuardianFirebase.initialize(this)
        installCrashDiagnostics()
        if (ProcessIdentity.isProtectionProcess(this)) {
            applicationScope.launch { cloudGuardian.syncFromSettings() }
        }
        applicationScope.launch {
            val previousExit = if (Build.VERSION.SDK_INT >= 30) runCatching {
                getSystemService(ActivityManager::class.java)
                    .getHistoricalProcessExitReasons(packageName, 0, 5)
                    .joinToString(";") {
                        "process=${it.processName} reason=${it.reason} status=${it.status} importance=${it.importance} " +
                            "description=${it.description.orEmpty()} ageMs=${(System.currentTimeMillis() - it.timestamp).coerceAtLeast(0L)}"
                    }.ifBlank { "none" }
            }.getOrDefault("unavailable") else "unsupported"
            diagnostics.event(
                "process",
                "started",
                "name=${ProcessIdentity.name(this@SosApplication)} pid=${android.os.Process.myPid()} previousExit=$previousExit",
            )
        }
    }

    private fun installCrashDiagnostics() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, failure ->
            runCatching { diagnostics.crashNow(thread, failure) }
            if (previous != null) previous.uncaughtException(thread, failure)
            else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    private fun protectionOnly(component: String) {
        check(ProcessIdentity.isProtectionProcess(this)) {
            "$component may only be created in the protection process; current=${ProcessIdentity.name(this)}"
        }
    }
}
