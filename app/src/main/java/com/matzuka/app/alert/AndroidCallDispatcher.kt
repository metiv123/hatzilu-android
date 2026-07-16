package com.matzuka.app.alert

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import com.matzuka.app.data.AppSettings
import com.matzuka.app.data.ResolvedContact
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

@Suppress("DEPRECATION")
class AndroidCallDispatcher(private val context: Context) : CallDispatcher {
    override suspend fun call(primary: ResolvedContact, settings: AppSettings): CallResult {
        var observer: CallStateObserver? = null
        return runCatching {
            check(context.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
                "Call permission missing"
            }
            check(context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
                "Phone state permission missing"
            }
            check(context.getSystemService(TelephonyManager::class.java).callState == TelephonyManager.CALL_STATE_IDLE) {
                "Phone is already in a call"
            }
            val stateObserver = CallStateObserver(context).also { it.register() }
            observer = stateObserver
            val extras = Bundle()
            if (settings.callAccountComponent.isNotBlank() && settings.callAccountId.isNotBlank()) {
                ComponentName.unflattenFromString(settings.callAccountComponent)?.let { component ->
                    extras.putParcelable(
                        TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE,
                        PhoneAccountHandle(component, settings.callAccountId),
                    )
                }
            }
            context.getSystemService(TelecomManager::class.java)
                .placeCall(Uri.fromParts("tel", primary.phone, null), extras)
            val started = withTimeoutOrNull(CALL_STATE_TIMEOUT_MS) {
                stateObserver.started.await()
                true
            } ?: false
            CallResult(requested = true, started = started, error = if (started) null else "call_state_not_observed")
        }.getOrElse { failure ->
            CallResult(requested = false, started = false, error = failure.javaClass.simpleName)
        }.also {
            observer?.unregister()
        }
    }

    private class CallStateObserver(private val context: Context) {
        val started = CompletableDeferred<Unit>()
        private val telephony = context.getSystemService(TelephonyManager::class.java)
        private var modern: TelephonyCallback? = null
        @Suppress("DEPRECATION") private var legacy: PhoneStateListener? = null

        fun register() {
            if (Build.VERSION.SDK_INT >= 31) {
                val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) = observe(state)
                }
                modern = callback
                telephony.registerTelephonyCallback(context.mainExecutor, callback)
            } else {
                @Suppress("DEPRECATION")
                val listener = object : PhoneStateListener() {
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) = observe(state)
                }
                legacy = listener
                @Suppress("DEPRECATION") telephony.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
            }
        }

        fun unregister() {
            if (Build.VERSION.SDK_INT >= 31) modern?.let(telephony::unregisterTelephonyCallback)
            else @Suppress("DEPRECATION") legacy?.let { telephony.listen(it, PhoneStateListener.LISTEN_NONE) }
            modern = null
            legacy = null
        }

        private fun observe(state: Int) {
            if (state == TelephonyManager.CALL_STATE_OFFHOOK && !started.isCompleted) started.complete(Unit)
        }
    }

    private companion object { const val CALL_STATE_TIMEOUT_MS = 10_000L }
}
