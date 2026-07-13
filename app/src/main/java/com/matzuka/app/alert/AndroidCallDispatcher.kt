package com.matzuka.app.alert

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import com.matzuka.app.data.AppSettings
import com.matzuka.app.data.ResolvedContact

class AndroidCallDispatcher(private val context: Context) : CallDispatcher {
    override suspend fun call(primary: ResolvedContact, settings: AppSettings): CallResult = runCatching {
        check(context.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) { "Call permission missing" }
        val extras = Bundle()
        if (settings.callAccountComponent.isNotBlank() && settings.callAccountId.isNotBlank()) {
            ComponentName.unflattenFromString(settings.callAccountComponent)?.let { component ->
                extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, PhoneAccountHandle(component, settings.callAccountId))
            }
        }
        context.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", primary.phone, null), extras)
        CallResult(true)
    }.getOrElse { CallResult(false, it.javaClass.simpleName) }
}
