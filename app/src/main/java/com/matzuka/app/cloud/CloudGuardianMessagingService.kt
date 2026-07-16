package com.matzuka.app.cloud

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.matzuka.app.app.SosApplication
import com.matzuka.app.listening.ProtectionHealthNotification
import kotlinx.coroutines.launch

class CloudGuardianMessagingService : FirebaseMessagingService() {
    private val app: SosApplication get() = application as SosApplication

    override fun onRegistered(installationId: String) {
        super.onRegistered(installationId)
        app.applicationScope.launch {
            app.diagnostics.event("cloud_guardian", "fcm_installation_registered")
            app.cloudGuardian.onFcmRegistered(installationId)
        }
    }

    override fun onUnregistered(installationId: String) {
        super.onUnregistered(installationId)
        app.applicationScope.launch { app.diagnostics.event("cloud_guardian", "fcm_installation_unregistered") }
    }

    @Deprecated("Firebase token callbacks were replaced by Firebase Installation ID registration")
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        app.applicationScope.launch {
            app.diagnostics.event("cloud_guardian", "legacy_fcm_token_ignored")
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        if (message.data[KEY_TYPE] != TYPE_RECOVERY) {
            app.applicationScope.launch { app.diagnostics.event("cloud_guardian", "push_ignored", "type=unknown") }
            return
        }
        // High-priority FCM must immediately result in user-visible content.
        // This notification remains the safe one-tap fallback if Android rejects automatic microphone recovery.
        ProtectionHealthNotification.show(this)
        val messageId = message.messageId.orEmpty().ifBlank { "missing" }
        val highPriority = message.priority == RemoteMessage.PRIORITY_HIGH
        app.applicationScope.launch { app.cloudGuardian.onRecoveryPush(messageId, highPriority) }
    }

    override fun onDeletedMessages() {
        super.onDeletedMessages()
        app.applicationScope.launch { app.diagnostics.event("cloud_guardian", "fcm_messages_deleted") }
    }

    private companion object {
        const val KEY_TYPE = "type"
        const val TYPE_RECOVERY = "protection_recovery"
    }
}
