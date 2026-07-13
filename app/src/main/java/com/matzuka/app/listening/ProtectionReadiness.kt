package com.matzuka.app.listening

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.matzuka.app.data.AppSettings
import com.matzuka.app.data.AppSettingsRepository

object ProtectionReadiness {
    fun microphoneGranted(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun emergencyRouteReady(
        context: Context,
        repository: AppSettingsRepository,
        settings: AppSettings,
    ): Boolean {
        val permissions = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.CALL_PHONE)
            add(Manifest.permission.SEND_SMS)
            add(Manifest.permission.READ_PHONE_STATE)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return permissions.all {
            context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        } && settings.smsSubscriptionId >= 0 && repository.resolveContacts(settings).isNotEmpty()
    }
}
