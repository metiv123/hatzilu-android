plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val releaseStoreFile = providers.environmentVariable("HATZILU_RELEASE_STORE_FILE").orNull
val releaseStorePassword = providers.environmentVariable("HATZILU_RELEASE_STORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("HATZILU_RELEASE_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("HATZILU_RELEASE_KEY_PASSWORD").orNull
val releaseSigningAvailable = listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword).all { !it.isNullOrBlank() }
val guardianBaseUrl = providers.environmentVariable("HATZILU_GUARDIAN_BASE_URL").orNull.orEmpty()
val firebaseApplicationId = providers.environmentVariable("HATZILU_FIREBASE_APPLICATION_ID").orNull.orEmpty()
val firebaseProjectId = providers.environmentVariable("HATZILU_FIREBASE_PROJECT_ID").orNull.orEmpty()
val firebaseApiKey = providers.environmentVariable("HATZILU_FIREBASE_API_KEY").orNull.orEmpty()
val firebaseSenderId = providers.environmentVariable("HATZILU_FIREBASE_SENDER_ID").orNull.orEmpty()
fun quoted(value: String): String = "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""

android {
    namespace = "com.matzuka.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.matzuka.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 307
        versionName = "3.0.7"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
        buildConfigField("String", "CLOUD_GUARDIAN_BASE_URL", quoted(guardianBaseUrl))
        buildConfigField("String", "FIREBASE_APPLICATION_ID", quoted(firebaseApplicationId))
        buildConfigField("String", "FIREBASE_PROJECT_ID", quoted(firebaseProjectId))
        buildConfigField("String", "FIREBASE_API_KEY", quoted(firebaseApiKey))
        buildConfigField("String", "FIREBASE_GCM_SENDER_ID", quoted(firebaseSenderId))
    }

    signingConfigs {
        if (releaseSigningAvailable) {
            create("production") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (releaseSigningAvailable) signingConfig = signingConfigs.getByName("production")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging.resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.litert) {
        // The model is bundled and executed locally. LiteRT's optional AI Delivery
        // dependency otherwise adds Play Core and WorkManager components that are
        // not used by this application.
        exclude(group = "com.google.android.play", module = "ai-delivery")
    }

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

val forbiddenProductionTokens = mapOf(
    "Speech recognizer" to listOf("SpeechRecognizer", "RecognizerIntent", "createSpeechRecognizer", "createOnDeviceSpeechRecognizer"),
    "Audio focus" to listOf("requestAudioFocus", "AudioFocusRequest", "AUDIOFOCUS_"),
    "Audio playback" to listOf("MediaPlayer", "ToneGenerator", "TextToSpeech", "Ringtone"),
    "Volume mutation" to listOf("setStreamVolume", "adjustStreamVolume"),
    "Audio archive" to listOf(".wav\"", "WaveWriter", "VoiceAudioArchive")
)

tasks.register("verifyProductionPolicy") {
    group = "verification"
    doLast {
        val roots = listOf(file("src/main/java"), file("src/main/AndroidManifest.xml"))
        val violations = mutableListOf<String>()
        roots.filter { it.exists() }.forEach { root ->
            val files = if (root.isFile) listOf(root) else root.walkTopDown().filter { it.isFile }.toList()
            files.forEach { source ->
                val text = source.readText()
                forbiddenProductionTokens.forEach { (rule, tokens) ->
                    tokens.filter(text::contains).forEach { token -> violations += "$rule: ${source.relativeTo(projectDir)} contains $token" }
                }
                if (text.contains("SoundPool") && source.name != "AndroidEscalationAlarmPlayer.kt") {
                    violations += "SoundPool outside escalation alarm: ${source.relativeTo(projectDir)}"
                }
            }
        }
        val manifest = file("src/main/AndroidManifest.xml").readText()
        if (!Regex("MainActivity[\\s\\S]*?android:process=\":ui\"").containsMatchIn(manifest)) {
            violations += "Process isolation: MainActivity must run in :ui"
        }
        if (!manifest.contains("${'$'}{applicationId}.protection-status")) {
            violations += "Process isolation: private protection status provider is missing"
        }
        val bootReceiver = file("src/main/java/com/matzuka/app/boot/BootStateReceiver.kt").readText()
        listOf("ListeningForegroundService", "startForegroundService", "AudioRecord").forEach { token ->
            if (bootReceiver.contains(token)) violations += "Boot policy: BootStateReceiver contains $token"
        }
        if (manifest.contains(".listening.ListeningForegroundService")) {
            violations += "Runtime ownership: legacy microphone service must not be declared"
        }
        if (!Regex("SosVoiceInteractionService[\\s\\S]*?foregroundServiceType=\"microphone\"").containsMatchIn(manifest)) {
            violations += "Runtime ownership: VoiceInteractionService must own the microphone foreground type"
        }
        val recovery = file("src/main/java/com/matzuka/app/listening/ProtectionRecovery.kt").readText()
        listOf("startForegroundService", "startService(", "AudioRecord").forEach { token ->
            if (recovery.contains(token)) violations += "Recovery policy: watchdog contains $token"
        }
        val cloudRoot = file("src/main/java/com/matzuka/app/cloud")
        file("src/main/java").walkTopDown().filter { it.isFile && it.extension == "kt" && !it.startsWith(cloudRoot) }
            .forEach { source ->
                listOf("HttpURLConnection", "FirebaseMessaging", "FirebaseApp").forEach { token ->
                    if (source.readText().contains(token)) {
                        violations += "Network isolation: ${source.relativeTo(projectDir)} contains $token outside cloud package"
                    }
                }
            }
        if (!manifest.contains("android.permission.INTERNET")) {
            violations += "Cloud Guardian: INTERNET permission is missing"
        }
        if (!manifest.contains("android:usesCleartextTraffic=\"false\"")) {
            violations += "Cloud Guardian: cleartext network traffic must be disabled"
        }
        cloudRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { source ->
            listOf("AudioRecord", "ShortArray", "ResolvedContact", "EmergencyContact", "ConsentLocationProvider").forEach { token ->
                if (source.readText().contains(token)) {
                    violations += "Cloud privacy: ${source.relativeTo(projectDir)} contains forbidden payload type $token"
                }
            }
        }
        check(violations.isEmpty()) { violations.joinToString("\n") }
    }
}

tasks.named("check").configure { dependsOn("verifyProductionPolicy") }
