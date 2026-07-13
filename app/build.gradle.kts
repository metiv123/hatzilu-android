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

android {
    namespace = "com.matzuka.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.matzuka.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 305
        versionName = "3.0.5"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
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
    "Audio archive" to listOf(".wav\"", "WaveWriter", "VoiceAudioArchive"),
    "Network permission" to listOf("android.permission.INTERNET")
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
        check(violations.isEmpty()) { violations.joinToString("\n") }
    }
}

tasks.named("check").configure { dependsOn("verifyProductionPolicy") }
