package com.matzuka.app.alert

import com.matzuka.app.data.AppSettings
import com.matzuka.app.data.ResolvedContact

interface EmergencySettingsProvider {
    suspend fun current(): AppSettings
    fun resolveContacts(settings: AppSettings): List<ResolvedContact>
}

interface AlertNotifier { fun show(incidentId: String); fun cancel() }
interface EventLogger { suspend fun event(component: String, event: String, detail: String = "") }
interface EmergencySessionPresenter {
    fun show(incidentId: String, deadlineAt: Long): Boolean
    fun dismiss(incidentId: String)
}

interface SmsDispatcher {
    suspend fun send(incidentId: String, recipients: List<ResolvedContact>, message: String, subscriptionId: Int): DispatchResult
}
interface CallDispatcher { suspend fun call(primary: ResolvedContact, settings: AppSettings): CallResult }
interface ConsentLocationProvider { suspend fun currentLocation(): IncidentLocation? }
interface EscalationAlarmPlayer { suspend fun playThreePulses() }
