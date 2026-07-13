package com.matzuka.app.setup

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.telecom.TelecomManager
import android.telephony.SubscriptionManager

data class SmsSubscriptionOption(val id: Int, val label: String)
data class CallAccountOption(val component: String, val id: String, val label: String)

class TelephonyOptionsProvider(private val context: Context) {
    @SuppressLint("MissingPermission")
    fun smsSubscriptions(): List<SmsSubscriptionOption> {
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return emptyList()
        return runCatching {
            @Suppress("DEPRECATION") SubscriptionManager.from(context).activeSubscriptionInfoList.orEmpty().map {
                SmsSubscriptionOption(it.subscriptionId, it.displayName?.toString().orEmpty().ifBlank { "SIM ${it.simSlotIndex + 1}" })
            }
        }.getOrDefault(emptyList())
    }

    @SuppressLint("MissingPermission")
    fun callAccounts(): List<CallAccountOption> {
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val manager = context.getSystemService(TelecomManager::class.java)
        return runCatching {
            manager.callCapablePhoneAccounts.map { handle ->
                CallAccountOption(handle.componentName.flattenToString(), handle.id, manager.getPhoneAccount(handle)?.label?.toString().orEmpty().ifBlank { handle.id })
            }
        }.getOrDefault(emptyList())
    }
}
