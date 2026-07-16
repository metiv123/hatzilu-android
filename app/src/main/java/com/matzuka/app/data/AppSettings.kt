package com.matzuka.app.data

import kotlinx.serialization.Serializable

@Serializable
data class EmergencyContact(
    val id: String,
    val name: String,
    val encryptedPhone: String,
    val primary: Boolean = false,
)

data class ResolvedContact(
    val id: String,
    val name: String,
    val phone: String,
    val primary: Boolean,
)

@Serializable
data class AppSettings(
    val setupCompleted: Boolean = false,
    val protectionEnabled: Boolean = false,
    val locationConsent: Boolean = false,
    val contacts: List<EmergencyContact> = emptyList(),
    val smsSubscriptionId: Int = -1,
    val callAccountComponent: String = "",
    val callAccountId: String = "",
    val batterySetupVisited: Boolean = false,
    val xiaomiAutostartConfirmed: Boolean = false,
    val lastBootAt: Long = 0L,
    val cloudGuardianEnabled: Boolean = false,
    val cloudGuardianDeviceId: String = "",
    val cloudGuardianEncryptedSecret: String = "",
    val cloudGuardianRegistered: Boolean = false,
    val cloudGuardianFcmInstallationId: String = "",
)
