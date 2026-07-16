package com.matzuka.app.alert

import com.matzuka.app.data.AppSettings
import com.matzuka.app.data.EmergencyContact
import com.matzuka.app.data.ResolvedContact
import com.matzuka.app.detection.DetectionGate
import com.matzuka.app.detection.DetectionResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EmergencyActionCoordinatorTest {
    @Test fun `countdown escalates once through sms alarm and call`() = runTest {
        val store = MemoryIncidentStore()
        val sms = FakeSms()
        val call = FakeCall()
        val alarm = FakeAlarm()
        val coordinator = coordinator(store, sms, call, alarm)

        detectAndShow(coordinator, store)
        assertEquals(IncidentStatus.COUNTDOWN, store.value?.status)
        advanceTimeBy(30_001L)
        runCurrent()

        assertEquals(IncidentStatus.COMPLETED, store.value?.status)
        assertEquals(1, sms.calls)
        assertEquals(1, call.calls)
        assertEquals(1, alarm.calls)
        coordinator.escalate(store.value!!.id)
        assertEquals(1, call.calls)
    }

    @Test fun `cancel prevents automatic escalation`() = runTest {
        val store = MemoryIncidentStore()
        val sms = FakeSms(); val call = FakeCall(); val alarm = FakeAlarm()
        val coordinator = coordinator(store, sms, call, alarm)
        detectAndShow(coordinator, store)
        coordinator.cancel(store.value!!.id)
        advanceTimeBy(31_000L); runCurrent()
        assertEquals(IncidentStatus.CANCELLED, store.value?.status)
        assertEquals(0, sms.calls); assertEquals(0, call.calls)
    }

    @Test fun `location failure cannot stop sms and call escalation`() = runTest {
        val store = MemoryIncidentStore()
        val sms = FakeSms(); val call = FakeCall(); val alarm = FakeAlarm()
        val coordinator = coordinator(
            store,
            sms,
            call,
            alarm,
            object : ConsentLocationProvider {
                override suspend fun currentLocation(): IncidentLocation? = error("location unavailable")
            },
        )

        detectAndShow(coordinator, store)
        advanceTimeBy(30_001L)
        runCurrent()

        assertEquals(IncidentStatus.COMPLETED, store.value?.status)
        assertEquals(1, sms.calls)
        assertEquals(1, call.calls)
    }

    @Test fun `pending countdown resumes after process recreation`() = runTest {
        val store = MemoryIncidentStore().apply {
            value = EmergencyIncident(
                detectedAt = System.currentTimeMillis() - 31_000L,
                deadlineAt = System.currentTimeMillis() - 1_000L,
                status = IncidentStatus.COUNTDOWN,
            )
        }
        val sms = FakeSms(); val call = FakeCall(); val alarm = FakeAlarm()
        val coordinator = coordinator(store, sms, call, alarm)

        coordinator.resumePendingIncident()
        coordinator.resumePendingIncident()
        assertEquals(IncidentStatus.DETECTED, store.value?.status)
        coordinator.confirmSessionShown(store.value!!.id, System.currentTimeMillis() + 30_000L)
        advanceTimeBy(30_001L)
        runCurrent()

        assertEquals(IncidentStatus.COMPLETED, store.value?.status)
        assertEquals(1, sms.calls)
        assertEquals(1, call.calls)
    }

    @Test fun `sms crash still attempts primary call and records partial failure`() = runTest {
        val store = MemoryIncidentStore()
        val call = FakeCall()
        val coordinator = coordinator(
            store,
            object : SmsDispatcher {
                override suspend fun send(
                    incidentId: String,
                    recipients: List<ResolvedContact>,
                    message: String,
                    subscriptionId: Int,
                ): DispatchResult = error("modem failure")
            },
            call,
            FakeAlarm(),
        )

        detectAndShow(coordinator, store)
        advanceTimeBy(30_001L)
        runCurrent()

        assertEquals(IncidentStatus.PARTIAL_FAILURE, store.value?.status)
        assertEquals(1, call.calls)
        assertTrue(store.value!!.smsAttempted)
        assertTrue(store.value!!.callRequested)
    }

    @Test fun `notification and diagnostics failures cannot block escalation`() = runTest {
        val store = MemoryIncidentStore()
        val sms = FakeSms(); val call = FakeCall(); val alarm = FakeAlarm()
        val coordinator = coordinator(
            store,
            sms,
            call,
            alarm,
            notifier = object : AlertNotifier {
                override fun show(incidentId: String) = error("notifications unavailable")
                override fun cancel() = error("notifications unavailable")
            },
            logger = object : EventLogger {
                override suspend fun event(component: String, event: String, detail: String) = error("disk unavailable")
            },
        )

        detectAndShow(coordinator, store)
        advanceTimeBy(30_001L)
        runCurrent()

        assertEquals(IncidentStatus.COMPLETED, store.value?.status)
        assertEquals(1, sms.calls)
        assertEquals(1, call.calls)
    }

    @Test fun `alarm timeout cannot block emergency call`() = runTest {
        val store = MemoryIncidentStore()
        val sms = FakeSms(); val call = FakeCall()
        val coordinator = coordinator(
            store,
            sms,
            call,
            object : FakeAlarm() {
                override suspend fun playThreePulses() { delay(60_000L) }
            },
        )

        detectAndShow(coordinator, store)
        advanceTimeBy(33_001L)
        runCurrent()

        assertEquals(IncidentStatus.PARTIAL_FAILURE, store.value?.status)
        assertEquals(1, sms.calls)
        assertEquals(1, call.calls)
    }

    @Test fun `detection never auto escalates before visible session confirmation`() = runTest {
        val store = MemoryIncidentStore()
        val sms = FakeSms(); val call = FakeCall(); val alarm = FakeAlarm()
        val coordinator = coordinator(store, sms, call, alarm)

        coordinator.onDetection(DetectionResult(true, .99f))
        assertEquals(IncidentStatus.DETECTED, store.value?.status)
        advanceTimeBy(60_000L)
        runCurrent()

        assertEquals(0, sms.calls)
        assertEquals(0, call.calls)
        assertEquals(0, alarm.calls)
    }

    @Test fun `manual escalation from notification is allowed while awaiting session`() = runTest {
        val store = MemoryIncidentStore()
        val sms = FakeSms(); val call = FakeCall(); val alarm = FakeAlarm()
        val coordinator = coordinator(store, sms, call, alarm)

        coordinator.onDetection(DetectionResult(true, .99f))
        coordinator.escalate(store.value!!.id)
        runCurrent()

        assertEquals(IncidentStatus.COMPLETED, store.value?.status)
        assertEquals(1, sms.calls)
        assertEquals(1, call.calls)
    }

    private fun kotlinx.coroutines.test.TestScope.coordinator(
        store: MemoryIncidentStore,
        sms: SmsDispatcher,
        call: CallDispatcher,
        alarm: EscalationAlarmPlayer,
        location: ConsentLocationProvider = object : ConsentLocationProvider {
            override suspend fun currentLocation() = IncidentLocation(32.0, 34.0)
        },
        notifier: AlertNotifier = object : AlertNotifier {
            override fun show(incidentId: String) = Unit
            override fun cancel() = Unit
        },
        logger: EventLogger = object : EventLogger {
            override suspend fun event(component: String, event: String, detail: String) = Unit
        },
        sessions: EmergencySessionPresenter = object : EmergencySessionPresenter {
            override fun show(incidentId: String, deadlineAt: Long) = true
            override fun dismiss(incidentId: String) = Unit
        },
    ) = EmergencyActionCoordinator(
        this,
        object : EmergencySettingsProvider {
            override suspend fun current() = AppSettings(setupCompleted = true, protectionEnabled = true,
                locationConsent = true, contacts = listOf(EmergencyContact("1", "משפחה", "encrypted", true)), smsSubscriptionId = 1)
            override fun resolveContacts(settings: AppSettings) = listOf(ResolvedContact("1", "משפחה", "0501234567", true))
        },
        store,
        sms,
        call,
        location,
        alarm,
        notifier,
        logger,
        DetectionGate(),
        sessions,
    )

    private suspend fun detectAndShow(coordinator: EmergencyActionCoordinator, store: MemoryIncidentStore) {
        coordinator.onDetection(DetectionResult(true, .98f))
        assertEquals(IncidentStatus.DETECTED, store.value?.status)
        coordinator.confirmSessionShown(store.value!!.id, System.currentTimeMillis() + 30_000L)
    }

    private class MemoryIncidentStore : IncidentStore {
        var value: EmergencyIncident? = null
        override suspend fun current() = value
        override suspend fun save(incident: EmergencyIncident) { value = incident; yield() }
        override suspend fun update(transform: (EmergencyIncident) -> EmergencyIncident): EmergencyIncident? = value?.let(transform).also { value = it }
        override suspend fun clear() { value = null }
    }
    private class FakeSms : SmsDispatcher {
        var calls = 0
        override suspend fun send(incidentId: String, recipients: List<ResolvedContact>, message: String, subscriptionId: Int): DispatchResult {
            calls++
            assertTrue(message.contains("זוהתה קריאת מצוקה") || message.contains("מיקום"))
            return DispatchResult(
                attempted = recipients.size,
                accepted = recipients.size,
                requestedParts = recipients.size,
                confirmedSentParts = recipients.size,
            )
        }
    }
    private class FakeCall : CallDispatcher {
        var calls = 0
        override suspend fun call(primary: ResolvedContact, settings: AppSettings): CallResult {
            calls++
            return CallResult(requested = true, started = true)
        }
    }
    private open class FakeAlarm : EscalationAlarmPlayer {
        var calls = 0
        override suspend fun playThreePulses() { calls++ }
    }
}
