package com.matzuka.app.app

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.matzuka.app.alert.AndroidCallDispatcher
import com.matzuka.app.alert.AndroidSmsDispatcher
import com.matzuka.app.alert.AlertActionReceiver
import com.matzuka.app.alert.IncidentStatus
import com.matzuka.app.assistant.SosVoiceInteractionService
import com.matzuka.app.cloud.CloudGuardianControlReceiver
import com.matzuka.app.cloud.CloudGuardianStatus
import com.matzuka.app.data.AppSettings
import com.matzuka.app.data.PhoneNumberValidator
import com.matzuka.app.health.ProtectionStatus
import com.matzuka.app.setup.CallAccountOption
import com.matzuka.app.setup.SmsSubscriptionOption
import com.matzuka.app.setup.TelephonyOptionsProvider
import com.matzuka.app.BuildConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val app: SosApplication get() = application as SosApplication

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { HatziluApp(app, this) } } }
    }

    override fun onStart() {
        super.onStart()
        app.protectionStatus.startPolling()
    }

    override fun onStop() {
        app.protectionStatus.stopPolling()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        app.applicationScope.launch {
            val settings = app.settings.current()
            if (settings.setupCompleted && settings.protectionEnabled && app.assistantStatus.isActive() &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                val requested = SosVoiceInteractionService.startFromVisibleUi(this@MainActivity, source = "ui_foreground")
                app.diagnostics.event("app", "foreground_listener_ensured")
                app.diagnostics.event("app", "foreground_listener_request", "requested=$requested")
            }
            app.protectionStatus.refresh()
        }
    }

    fun assistantIntent(): Intent {
        if (Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)) {
            val defaults = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
            if (defaults.resolveActivity(packageManager) != null) return defaults
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val role = getSystemService(RoleManager::class.java)
            if (role.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) return role.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT)
        }
        return Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
    }

    fun alternateAssistantIntent(): Intent {
        if (Build.VERSION.SDK_INT >= 29) {
            val role = getSystemService(RoleManager::class.java)
            if (role.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) return role.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT)
        }
        return Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
    }

    fun sendIncidentAction(action: String, incidentId: String) {
        sendBroadcast(
            Intent(this, AlertActionReceiver::class.java)
                .setAction(action)
                .putExtra(AlertActionReceiver.EXTRA_INCIDENT_ID, incidentId),
        )
    }

    fun copyDiagnostics(text: String) {
        getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("Hatzilu diagnostics", text))
    }

    fun shareDiagnostics(text: String) {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "לוגים של הצילו ${BuildConfig.VERSION_NAME}")
            putExtra(Intent.EXTRA_TEXT, text)
        }, "שיתוף לוגים"))
    }

    suspend fun diagnosticsReport(): String {
        val now = System.currentTimeMillis()
        val settings = app.settings.current()
        val health = app.protectionStatus.refresh()
        val incident = app.incidents.current()
        val permissions = requiredPermissions().joinToString(",") { permission ->
            "${permission.substringAfterLast('.')}=${checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED}"
        }
        val batteryIgnored = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        val exits = if (Build.VERSION.SDK_INT >= 30) runCatching {
            getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(packageName, 0, 5)
                .joinToString(";") { info ->
                    "process=${info.processName},reason=${info.reason},status=${info.status},importance=${info.importance}," +
                        "description=${info.description.orEmpty().replace('\n', ' ').replace('\r', ' ')}," +
                        "ageMs=${(now - info.timestamp).coerceAtLeast(0L)}"
                }
        }.getOrDefault("unavailable") else "unsupported"
        val log = app.diagnostics.read().ifBlank { "אין עדיין אירועי לוג." }
        fun age(timestamp: Long): Long = if (timestamp <= 0L) -1L else (now - timestamp).coerceAtLeast(0L)

        return buildString {
            appendLine("Hatzilu ${BuildConfig.VERSION_NAME}")
            appendLine("device=${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("androidSdk=${Build.VERSION.SDK_INT}")
            appendLine("uiProcess=${ProcessIdentity.name(this@MainActivity)} pid=${android.os.Process.myPid()}")
            appendLine("protectionProcessReachable=${health.reachable}")
            appendLine("protectionProcess=${health.processName} pid=${health.processId} ageMs=${age(health.processStartedAt)}")
            appendLine("setupCompleted=${settings.setupCompleted}")
            appendLine("protectionEnabled=${settings.protectionEnabled}")
            appendLine("assistantSelected=${app.assistantStatus.isActive()}")
            appendLine("permissions=$permissions")
            appendLine("contactsReady=${app.settings.resolveContacts(settings).isNotEmpty()} contactsCount=${settings.contacts.size}")
            appendLine("smsSubscriptionId=${settings.smsSubscriptionId}")
            appendLine("callAccountIdPresent=${settings.callAccountId.isNotBlank()}")
            appendLine("locationConsent=${settings.locationConsent}")
            appendLine("batterySetupVisited=${settings.batterySetupVisited}")
            appendLine("batteryOptimizationIgnored=$batteryIgnored")
            appendLine("xiaomiAutostartConfirmed=${settings.xiaomiAutostartConfirmed}")
            appendLine("cloudGuardianEnabled=${settings.cloudGuardianEnabled}")
            appendLine("cloudGuardianRegistered=${settings.cloudGuardianRegistered}")
            appendLine("cloudGuardianStatus=${health.cloudGuardianStatus}")
            appendLine("cloudLastHeartbeatAgeMs=${age(health.cloudLastHeartbeatAt)}")
            appendLine("cloudLastHeartbeatAcceptedAgeMs=${age(health.cloudLastHeartbeatAcceptedAt)}")
            appendLine("cloudLastRecoveryPushAgeMs=${age(health.cloudLastRecoveryPushAt)}")
            appendLine("cloudLastRecoveryAckAgeMs=${age(health.cloudLastRecoveryAckAt)}")
            appendLine("cloudConsecutiveFailures=${health.cloudConsecutiveFailures}")
            appendLine("cloudDetail=${health.cloudDetail}")
            appendLine("healthStatus=${health.status}")
            appendLine("protectionAssistantSelected=${health.assistantSelected}")
            appendLine("protectionAssistantRuntimeBound=${health.assistantRuntimeBound}")
            appendLine("protectionMicrophonePermission=${health.microphonePermission}")
            appendLine("protectionMicrophoneSilenced=${health.microphoneSilenced}")
            appendLine("emergencyRouteReady=${health.emergencyRouteReady}")
            appendLine("serviceActive=${health.serviceActive}")
            appendLine("listeningState=${health.listeningStateCode}")
            appendLine("detectorReady=${health.detectorReady}")
            appendLine("lastAudioFrameAgeMs=${age(health.lastAudioFrameAt)}")
            appendLine("lastDetectorHeartbeatAgeMs=${age(health.lastDetectorHeartbeatAt)}")
            appendLine("lastDetectionAgeMs=${age(health.lastSuccessfulDetectionAt)}")
            appendLine("restartCount=${health.restartCount}")
            appendLine("lastFailure=${health.lastFailure}")
            appendLine("setupTests=${health.setupTests.successes}/${health.setupTests.attempts} waiting=${health.setupTests.waiting}")
            appendLine("incidentId=${incident?.id.orEmpty()}")
            appendLine("incidentStatus=${incident?.status ?: "none"}")
            appendLine("incidentDeadlineDeltaMs=${incident?.let { it.deadlineAt - now } ?: 0L}")
            appendLine("incidentSmsAttempted=${incident?.smsAttempted ?: false}")
            appendLine("incidentSmsAccepted=${incident?.smsAcceptedCount ?: 0}/${incident?.smsRecipientCount ?: 0}")
            appendLine("incidentSmsSentParts=${incident?.smsSentPartCount ?: 0}/${incident?.smsPartCount ?: 0}")
            appendLine("incidentSmsDeliveredParts=${incident?.smsDeliveredPartCount ?: 0}")
            appendLine("incidentSmsFailedParts=${incident?.smsFailedPartCount ?: 0}")
            appendLine("incidentCallAttempted=${incident?.callAttempted ?: false}")
            appendLine("incidentCallRequested=${incident?.callRequested ?: false}")
            appendLine("incidentCallStarted=${incident?.callStarted ?: false}")
            appendLine("incidentAlarmCompleted=${incident?.alarmCompleted ?: false}")
            appendLine("incidentDetail=${incident?.detail.orEmpty()}")
            appendLine("recentProcessExits=$exits")
            appendLine()
            append(log)
        }
    }

    fun requiredPermissions(): Array<String> = buildList {
        add(Manifest.permission.RECORD_AUDIO); add(Manifest.permission.CALL_PHONE); add(Manifest.permission.SEND_SMS); add(Manifest.permission.READ_PHONE_STATE)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()
}

@Composable
private fun HatziluApp(app: SosApplication, activity: MainActivity) {
    val settings by app.settings.state.collectAsState()
    if (settings.setupCompleted) StatusScreen(app, activity, settings) else SetupScreen(app, activity, settings)
}

@Composable
private fun SetupScreen(app: SosApplication, activity: MainActivity, settings: AppSettings) {
    val scope = rememberCoroutineScope()
    val isXiaomi = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)
    val runtime by app.protectionStatus.state.collectAsState()
    val tests = runtime.setupTests
    var assistantActive by remember { mutableStateOf(app.assistantStatus.isActive()) }
    var permissionsGranted by remember { mutableStateOf(activity.requiredPermissions().all { activity.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) }
    var name1 by remember { mutableStateOf("") }; var phone1 by remember { mutableStateOf("") }
    var name2 by remember { mutableStateOf("") }; var phone2 by remember { mutableStateOf("") }
    var name3 by remember { mutableStateOf("") }; var phone3 by remember { mutableStateOf("") }
    var locationConsent by remember { mutableStateOf(settings.locationConsent) }
    var message by remember { mutableStateOf("") }
    var smsOptions by remember { mutableStateOf<List<SmsSubscriptionOption>>(emptyList()) }
    var callOptions by remember { mutableStateOf<List<CallAccountOption>>(emptyList()) }
    var diagnosticsText by remember { mutableStateOf<String?>(null) }
    var batteryOptimizationsIgnored by remember {
        mutableStateOf(activity.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(activity.packageName))
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        permissionsGranted = activity.requiredPermissions().all { result[it] == true || activity.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        if (permissionsGranted) {
            val provider = TelephonyOptionsProvider(activity); smsOptions = provider.smsSubscriptions(); callOptions = provider.callAccounts()
        }
    }
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        locationConsent = result.values.any { it }
        scope.launch { app.settings.update { it.copy(locationConsent = locationConsent) } }
    }
    val assistantLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        assistantActive = app.assistantStatus.isActive()
        scope.launch { app.diagnostics.event("setup", "assistant_settings_returned", "active=$assistantActive") }
    }
    val alternateAssistantLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        assistantActive = app.assistantStatus.isActive()
        scope.launch { app.diagnostics.event("setup", "assistant_alternate_returned", "active=$assistantActive") }
    }
    val settingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        scope.launch {
            app.settings.update { it.copy(batterySetupVisited = true) }
            app.diagnostics.event("setup", "battery_settings_returned")
        }
    }

    LaunchedEffect(permissionsGranted) {
        if (permissionsGranted) {
            val provider = TelephonyOptionsProvider(activity); smsOptions = provider.smsSubscriptions(); callOptions = provider.callAccounts()
            if (settings.smsSubscriptionId < 0 && smsOptions.isNotEmpty()) app.settings.update { it.copy(smsSubscriptionId = smsOptions.first().id) }
            if (settings.callAccountId.isBlank() && callOptions.isNotEmpty()) app.settings.update { it.copy(callAccountComponent = callOptions.first().component, callAccountId = callOptions.first().id) }
        }
    }
    LaunchedEffect(tests.attempts) {
        if (tests.attempts >= 5) SosVoiceInteractionService.stopListening(activity)
    }
    LaunchedEffect(Unit) {
        while (true) {
            permissionsGranted = activity.requiredPermissions().all {
                activity.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
            }
            assistantActive = app.assistantStatus.isActive()
            batteryOptimizationsIgnored = activity.getSystemService(PowerManager::class.java)
                .isIgnoringBatteryOptimizations(activity.packageName)
            if (permissionsGranted) {
                val provider = TelephonyOptionsProvider(activity)
                smsOptions = provider.smsSubscriptions()
                callOptions = provider.callAccounts()
            }
            delay(1_000L)
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("הגדרת הצילו", fontSize = 34.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        Text("האפליקציה מאזינה במכשיר למילה “הצילו”. הקול אינו נשמר ואינו נשלח. המודל טרם אומת על קולות אמת.", fontSize = 19.sp)

        StepCard("1. הרשאות") {
            Text(if (permissionsGranted) "כל הרשאות החירום אושרו" else "נדרשות הרשאות מיקרופון, התראות, SMS, שיחה ומצב טלפון")
            Button(onClick = { permissionLauncher.launch(activity.requiredPermissions()) }, modifier = Modifier.fillMaxWidth()) { Text("אישור הרשאות") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = locationConsent, onCheckedChange = { checked ->
                    if (checked) locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    else { locationConsent = false; scope.launch { app.settings.update { it.copy(locationConsent = false) } } }
                })
                Text("לצרף מיקום חד־פעמי בעת מצוקה")
            }
        }

        StepCard("2. עוזר דיגיטלי") {
            Text(if (assistantActive) "הצילו נבחר כעוזר הפעיל" else "יש לבחור את הצילו כעוזר הדיגיטלי")
            Button(onClick = {
                val intent = activity.assistantIntent()
                scope.launch { app.diagnostics.event("setup", "assistant_button_pressed", "route=${intent.action} manufacturer=${Build.MANUFACTURER} sdk=${Build.VERSION.SDK_INT}") }
                runCatching { assistantLauncher.launch(intent) }
                    .onFailure { message = "לא ניתן לפתוח את הגדרת העוזר: ${it.message}" }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (assistantActive) "העוזר נבחר ✓" else "בחירת עוזר") }
            if (!assistantActive) {
                Text("ב-Xiaomi: אפליקציות ברירת מחדל ← עוזר דיגיטלי ← הצילו.", color = Color(0xFF8B0000))
                TextButton(onClick = {
                    val intent = activity.alternateAssistantIntent()
                    scope.launch { app.diagnostics.event("setup", "assistant_alternate_pressed", "route=${intent.action}") }
                    runCatching { alternateAssistantLauncher.launch(intent) }
                        .onFailure { message = "גם מסלול העוזר החלופי לא נפתח: ${it.message}" }
                }, modifier = Modifier.fillMaxWidth()) { Text("פתיחת מסלול חלופי להגדרת העוזר") }
            }
        }

        StepCard("3. אנשי קשר") {
            ContactFields(1, name1, phone1, { name1 = it }, { phone1 = it })
            ContactFields(2, name2, phone2, { name2 = it }, { phone2 = it })
            ContactFields(3, name3, phone3, { name3 = it }, { phone3 = it })
            Text("איש הקשר הראשון הוא הראשי ויקבל גם שיחה. מוקדי חירום אינם מותרים כחיוג אוטומטי.")
            Button(onClick = {
                scope.launch {
                    runCatching { app.settings.saveContacts(listOf(name1 to phone1, name2 to phone2, name3 to phone3)) }
                        .onSuccess { message = "אנשי הקשר נשמרו בהצפנה" }.onFailure { message = "נדרש לפחות מספר תקין אחד" }
                }
            }, enabled = PhoneNumberValidator.isValid(phone1), modifier = Modifier.fillMaxWidth()) { Text("שמירת אנשי קשר") }
        }

        StepCard("4. SIM") {
            if (smsOptions.isEmpty()) Text("לא נמצא SIM פעיל. נדרשים מכשיר והרשאת מצב טלפון.")
            smsOptions.forEach { option -> TextButton(onClick = { scope.launch { app.settings.update { it.copy(smsSubscriptionId = option.id) } } }) {
                Text((if (settings.smsSubscriptionId == option.id) "✓ " else "") + "SMS: ${option.label}")
            } }
            callOptions.forEach { option -> TextButton(onClick = { scope.launch { app.settings.update { it.copy(callAccountComponent = option.component, callAccountId = option.id) } } }) {
                Text((if (settings.callAccountId == option.id) "✓ " else "") + "שיחה: ${option.label}")
            } }
            val resolved = app.settings.resolveContacts(settings)
            Button(onClick = {
                scope.launch {
                    val result = AndroidSmsDispatcher(activity).send("setup-test", resolved, "זוהי הודעת בדיקה מאפליקציית הצילו. לא זוהתה מצוקה.", settings.smsSubscriptionId)
                    message = "בקשת SMS בדיקה: ${result.accepted}/${result.attempted}"
                }
            }, enabled = permissionsGranted && resolved.isNotEmpty() && settings.smsSubscriptionId >= 0, modifier = Modifier.fillMaxWidth()) { Text("שליחת SMS בדיקה אמיתי") }
            if (resolved.isEmpty()) Text("כדי לאפשר SMS יש למלא שם ומספר וללחוץ קודם על 'שמירת אנשי קשר'.", color = Color(0xFF8B0000))
            else if (settings.smsSubscriptionId < 0) Text("כדי לאפשר SMS יש לבחור SIM פעיל.", color = Color(0xFF8B0000))
            Button(onClick = {
                scope.launch {
                    val primary = resolved.firstOrNull { it.primary } ?: resolved.firstOrNull() ?: return@launch
                    val result = AndroidCallDispatcher(activity).call(primary, settings)
                    message = if (result.requested) "שיחת הבדיקה הועברה לחייגן" else "שיחת הבדיקה נכשלה: ${result.error}"
                }
            }, enabled = permissionsGranted && resolved.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("ביצוע שיחת בדיקה אמיתית") }
            if (callOptions.isEmpty() && smsOptions.isNotEmpty()) Text("חשבון שיחה לא דווח על ידי Xiaomi; החיוג ישתמש ב-SIM ברירת המחדל של המכשיר.")
        }

        StepCard("5. סוללה") {
            Text("יש לאשר הפעלה אוטומטית ברקע וללא הגבלת סוללה.")
            if (isXiaomi) Text("ב-Xiaomi: הגדרות ← אפליקציות ← הרשאות ← הפעלה אוטומטית ברקע ← הצילו. לאחר מכן הגדירו סוללה: ללא הגבלות.")
            Button(onClick = {
                scope.launch { app.diagnostics.event("setup", "battery_button_pressed") }
                settingsLauncher.launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }, modifier = Modifier.fillMaxWidth()) { Text(if (settings.batterySetupVisited) "הגדרות סוללה נפתחו ✓" else "פתיחת הגדרות סוללה") }
            Text(if (batteryOptimizationsIgnored) "Android מדווח: אין הגבלת סוללה ✓" else "Android עדיין אינו מדווח על החרגה מאופטימיזציית סוללה.")
            if (isXiaomi) Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = settings.xiaomiAutostartConfirmed,
                    onCheckedChange = { checked -> scope.launch {
                        app.settings.update { it.copy(xiaomiAutostartConfirmed = checked) }
                        app.diagnostics.event("setup", "xiaomi_background_confirmed", "confirmed=$checked batteryIgnored=$batteryOptimizationsIgnored")
                    } },
                )
                Text("אישרתי הפעלה אוטומטית ברקע וללא הגבלות")
            }
        }

        StepCard("6. בדיקת הצילו") {
            Text("ניסיון ${tests.attempts.coerceAtMost(5)} מתוך 5 · הצלחות ${tests.successes}")
            Text(if (tests.waiting) "אמרו עכשיו: הצילו" else if (tests.passed) "הבדיקה עברה" else "לחצו והגידו הצילו בתוך 8 שניות")
            Button(onClick = {
                scope.launch { app.diagnostics.event("setup", "voice_test_pressed", "attempt=${tests.attempts + 1}") }
                SosVoiceInteractionService.startSetupTestFromVisibleUi(activity)
            }, enabled = permissionsGranted && tests.attempts < 5 && !tests.waiting, modifier = Modifier.fillMaxWidth()) { Text("התחלת ניסיון") }
            if (!permissionsGranted) Text("הבדיקה נעולה עד אישור כל ההרשאות.", color = Color(0xFF8B0000))
        }

        StepCard("7. שומר ענן") {
            Text("אם ההאזנה תיפסק, השרת ישלח לטלפון התראה עם לחצן אחד להפעלת ההגנה מחדש.")
            Text("נשלחים רק מזהה אקראי ומצב טכני. שמע, מיקום ואנשי קשר אינם נשלחים.")
            Button(onClick = {
                scope.launch {
                    val enable = !settings.cloudGuardianEnabled
                    app.settings.update { it.copy(cloudGuardianEnabled = enable) }
                    app.diagnostics.event("setup", "cloud_guardian_consent", "enabled=$enable")
                    message = if (enable) "שומר הענן יופעל בסיום ההתקנה" else "שומר הענן כבוי"
                }
            }, modifier = Modifier.fillMaxWidth()) {
                Text(if (settings.cloudGuardianEnabled) "שומר הענן מאושר ✓" else "הפעלת שומר הענן")
            }
        }

        val contactsReady = app.settings.resolveContacts(settings).isNotEmpty()
        val simsReady = settings.smsSubscriptionId >= 0
        val batteryReady = settings.batterySetupVisited && batteryOptimizationsIgnored &&
            (!isXiaomi || settings.xiaomiAutostartConfirmed)
        Button(onClick = {
            scope.launch {
                app.settings.update { it.copy(setupCompleted = true, protectionEnabled = true) }
                SosVoiceInteractionService.startFromVisibleUi(activity, source = "setup_completed")
                message = "ההגנה פעילה"
            }
        }, enabled = permissionsGranted && assistantActive && contactsReady && simsReady && batteryReady && tests.passed, modifier = Modifier.fillMaxWidth().height(64.dp)) {
            Text("סיום והפעלת ההגנה", fontSize = 21.sp)
        }
        val missing = buildList {
            if (!permissionsGranted) add("הרשאות")
            if (!assistantActive) add("בחירת עוזר דיגיטלי")
            if (!contactsReady) add("שמירת איש קשר")
            if (!simsReady) add("בחירת SIM ל-SMS")
            if (!batteryReady) add("אישור הפעלה ברקע והגדרות סוללה")
            if (!tests.passed) add("3 הצלחות מתוך 5 בבדיקת הצילו")
        }
        if (missing.isNotEmpty()) Text("כדי להפעיל את ההגנה חסר: ${missing.joinToString(", ")}", color = Color(0xFF8B0000), fontWeight = FontWeight.Bold)
        Button(onClick = { scope.launch { diagnosticsText = activity.diagnosticsReport() } }, modifier = Modifier.fillMaxWidth()) { Text("הצגת לוגים") }
        if (message.isNotBlank()) Text(message, fontWeight = FontWeight.Bold)
        Text("אין להסתמך על האפליקציה לשימוש חירום לפני בדיקות שטח במכשיר ובקולות היעד.", color = Color(0xFF8B0000))
    }

    diagnosticsText?.let { text -> DiagnosticsDialog(text, activity, onDismiss = { diagnosticsText = null }) }
}

@Composable
private fun StatusScreen(app: SosApplication, activity: MainActivity, settings: AppSettings) {
    val scope = rememberCoroutineScope()
    val isXiaomi = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)
    val health by app.protectionStatus.state.collectAsState()
    var protectionToggleInProgress by remember { mutableStateOf(false) }
    var batteryOptimizationsIgnored by remember {
        mutableStateOf(activity.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(activity.packageName))
    }
    val batterySettingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        batteryOptimizationsIgnored = activity.getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(activity.packageName)
        scope.launch {
            app.settings.update { it.copy(batterySetupVisited = true) }
            app.diagnostics.event("status", "battery_settings_returned", "ignored=$batteryOptimizationsIgnored")
        }
    }
    val incident by produceState<com.matzuka.app.alert.EmergencyIncident?>(initialValue = null) {
        while (true) {
            value = app.incidents.current()
            delay(500L)
        }
    }
    val now by produceState(initialValue = System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(250L)
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            batteryOptimizationsIgnored = activity.getSystemService(PowerManager::class.java)
                .isIgnoringBatteryOptimizations(activity.packageName)
            delay(5_000L)
        }
    }
    val color = when (health.status) { ProtectionStatus.ACTIVE -> Color(0xFF167A3E); ProtectionStatus.RECOVERING -> Color(0xFFB26A00); ProtectionStatus.INACTIVE -> Color(0xFFB3261E) }
    var diagnosticsText by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("הצילו", fontSize = 38.sp, fontWeight = FontWeight.Bold)
        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(when (health.status) { ProtectionStatus.ACTIVE -> "ההגנה פעילה"; ProtectionStatus.RECOVERING -> "ההגנה מתאוששת"; ProtectionStatus.INACTIVE -> "ההגנה אינה פעילה" }, color = color, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text(
                when (health.status) {
                    ProtectionStatus.ACTIVE -> "הטלפון מאזין כעת למילה הצילו"
                    ProtectionStatus.RECOVERING -> "הטלפון מנסה לחדש את ההאזנה"
                    ProtectionStatus.INACTIVE -> "יש להפעיל מחדש את ההגנה"
                },
                textAlign = TextAlign.Center,
            )
            if (health.lastFailure.isNotBlank()) Text("פרטי התקלה זמינים בדוח הלוגים")
            if (!health.reachable) Text("שירות ההגנה אינו זמין כרגע", color = Color(0xFFB3261E))
        } }
        if (settings.protectionEnabled && health.status != ProtectionStatus.ACTIVE) {
            Button(
                onClick = { SosVoiceInteractionService.resumeFromVisibleUi(activity) },
                modifier = Modifier.fillMaxWidth().height(64.dp),
            ) { Text("הפעלת ההגנה מחדש", fontSize = 22.sp) }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val cloudHealthy = settings.cloudGuardianEnabled && health.cloudGuardianStatus == CloudGuardianStatus.CONNECTED
                val cloudProblem = settings.cloudGuardianEnabled && health.cloudGuardianStatus in setOf(
                    CloudGuardianStatus.DEGRADED,
                    CloudGuardianStatus.ERROR,
                    CloudGuardianStatus.NOT_CONFIGURED,
                )
                val cloudTitle = when {
                    !settings.cloudGuardianEnabled -> "שומר הענן כבוי"
                    cloudHealthy -> "שומר הענן מחובר"
                    health.cloudGuardianStatus == CloudGuardianStatus.RECOVERY_PUSH_RECEIVED -> "התקבלה התרעת התאוששות"
                    health.cloudGuardianStatus == CloudGuardianStatus.RECOVERING -> "שומר הענן מחדש את ההגנה"
                    cloudProblem -> "שומר הענן דורש בדיקה"
                    else -> "שומר הענן מתחבר"
                }
                Text(
                    cloudTitle,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = when { cloudHealthy -> Color(0xFF167A3E); cloudProblem -> Color(0xFFB3261E); settings.cloudGuardianEnabled -> Color(0xFFB26A00); else -> Color.Unspecified },
                )
                Text(
                    if (settings.cloudGuardianEnabled) {
                        "אם ההאזנה תיפסק, תישלח לטלפון התראה עם לחצן אחד לחידוש ההגנה."
                    } else {
                        "שומר הענן מאפשר לטלפון לקבל התרעת התאוששות גם לאחר סגירת האפליקציה."
                    },
                )
                Text("לא נשלחים שמע, מיקום או אנשי קשר.")
                Button(onClick = {
                    scope.launch {
                        if (settings.cloudGuardianEnabled) {
                            app.settings.update { it.copy(cloudGuardianEnabled = false) }
                            CloudGuardianControlReceiver.requestDisable(activity)
                            app.diagnostics.event("status", "cloud_guardian_toggled", "enabled=false")
                        } else {
                            app.settings.update { it.copy(cloudGuardianEnabled = true) }
                            CloudGuardianControlReceiver.requestSync(activity)
                            app.diagnostics.event("status", "cloud_guardian_toggled", "enabled=true")
                        }
                    }
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (settings.cloudGuardianEnabled) "כיבוי שומר הענן" else "הפעלת שומר הענן", fontSize = 20.sp)
                }
                if (cloudProblem && health.cloudGuardianStatus != CloudGuardianStatus.NOT_CONFIGURED) {
                    Button(
                        onClick = { CloudGuardianControlReceiver.requestSync(activity) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("בדיקת חיבור מחדש", fontSize = 20.sp) }
                }
                if (settings.cloudGuardianEnabled && health.cloudGuardianStatus == CloudGuardianStatus.NOT_CONFIGURED) {
                    Text("שירות הענן עדיין אינו מוגדר בגרסה זו.", color = Color(0xFF8B0000))
                }
            }
        }
        if (incident?.status == IncidentStatus.DETECTED) {
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("זוהתה קריאת מצוקה", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text("מסך החירום עדיין לא אושר כמוצג. לא תתבצע הסלמה אוטומטית במצב זה.")
                Button(onClick = { activity.sendIncidentAction(AlertActionReceiver.ACTION_CANCEL, incident!!.id) }, modifier = Modifier.fillMaxWidth()) { Text("אני בסדר — ביטול") }
                Button(onClick = { activity.sendIncidentAction(AlertActionReceiver.ACTION_ESCALATE, incident!!.id) }, modifier = Modifier.fillMaxWidth()) { Text("הזעק עזרה עכשיו") }
            } }
        }
        if (incident?.status == IncidentStatus.COUNTDOWN) {
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("אירוע מצוקה פעיל", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                val remaining = ((incident!!.deadlineAt - now + 999L) / 1_000L).coerceAtLeast(0L)
                Text("הסלמה אוטומטית בעוד $remaining שניות", fontSize = 20.sp)
                Button(onClick = { activity.sendIncidentAction(AlertActionReceiver.ACTION_CANCEL, incident!!.id) }, modifier = Modifier.fillMaxWidth()) { Text("אני בסדר — ביטול") }
                Button(onClick = { activity.sendIncidentAction(AlertActionReceiver.ACTION_ESCALATE, incident!!.id) }, modifier = Modifier.fillMaxWidth()) { Text("הזעק עזרה עכשיו") }
            } }
        }
        if (isXiaomi && (!settings.xiaomiAutostartConfirmed || !batteryOptimizationsIgnored)) {
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("נדרשת הגדרת שרידות ברקע", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color(0xFF8B0000))
                Text("ב-Xiaomi: אשרו הפעלה אוטומטית ברקע, בחרו סוללה ללא הגבלות, ונעלו את הצילו במסך האפליקציות האחרונות אם מופיע סמל מנעול.")
                Button(onClick = {
                    batterySettingsLauncher.launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }, modifier = Modifier.fillMaxWidth()) { Text("פתיחת הגדרות סוללה") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = settings.xiaomiAutostartConfirmed,
                        onCheckedChange = { checked -> scope.launch {
                            app.settings.update { it.copy(xiaomiAutostartConfirmed = checked) }
                            app.diagnostics.event("status", "xiaomi_background_confirmed", "confirmed=$checked batteryIgnored=$batteryOptimizationsIgnored")
                        } },
                    )
                    Text("אישרתי הפעלה אוטומטית ברקע וללא הגבלות")
                }
            } }
        }
        Button(onClick = { scope.launch {
            protectionToggleInProgress = true
            try {
                val current = app.settings.current()
                val enable = !current.protectionEnabled
                app.settings.update { it.copy(protectionEnabled = enable) }
                app.diagnostics.event("status", "protection_toggled", "enabled=$enable")
                if (enable) SosVoiceInteractionService.startFromVisibleUi(activity, source = "protection_toggle")
                else SosVoiceInteractionService.stopListening(activity)
            } finally {
                protectionToggleInProgress = false
            }
        } }, enabled = !protectionToggleInProgress, modifier = Modifier.fillMaxWidth()) {
            Text(if (settings.protectionEnabled) "כיבוי ההגנה" else "הפעלת ההגנה")
        }
        Button(
            onClick = { CloudGuardianControlReceiver.requestDisableAndClear(activity) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("מחיקת אנשי קשר ואיפוס") }
        Button(onClick = { scope.launch { app.diagnostics.clear() } }, modifier = Modifier.fillMaxWidth()) { Text("מחיקת דיאגנוסטיקה") }
        Button(onClick = { scope.launch { diagnosticsText = activity.diagnosticsReport() } }, modifier = Modifier.fillMaxWidth()) { Text("הצגת ושיתוף לוגים") }
        Text("בהסרה מרשימת האפליקציות המסך אינו אמור להיפתח מחדש. ההגנה צריכה להמשיך דרך התראת השירות; Force Stop מחייב פתיחה ידנית.", textAlign = TextAlign.Center)
        Text("השמע אינו נשמר ואינו נשלח. נקודת הפרטיות של Android והתראת השירות נשארות גלויות.", textAlign = TextAlign.Center)
    }
    diagnosticsText?.let { text -> DiagnosticsDialog(text, activity, onDismiss = { diagnosticsText = null }) }
}

@Composable
private fun DiagnosticsDialog(text: String, activity: MainActivity, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("לוגים — ללא שמע וללא מספרים מלאים") },
        text = { Text(text.takeLast(12_000), modifier = Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = { activity.shareDiagnostics(text) }) { Text("שיתוף") } },
        dismissButton = { Row {
            TextButton(onClick = { activity.copyDiagnostics(text) }) { Text("העתקה") }
            TextButton(onClick = onDismiss) { Text("סגירה") }
        } },
    )
}

@Composable private fun StepCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { Text(title, fontSize = 23.sp, fontWeight = FontWeight.Bold); content() } }
}

@Composable private fun ContactFields(index: Int, name: String, phone: String, onName: (String) -> Unit, onPhone: (String) -> Unit) {
    Text(if (index == 1) "איש קשר ראשי" else "איש קשר $index", fontWeight = FontWeight.Bold)
    OutlinedTextField(name, onName, label = { Text("שם") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
    OutlinedTextField(phone, onPhone, label = { Text("מספר טלפון") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
}
