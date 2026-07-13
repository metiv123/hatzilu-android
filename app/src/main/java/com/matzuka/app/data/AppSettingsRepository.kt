package com.matzuka.app.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class AppSettingsRepository(
    private val context: Context,
    scope: CoroutineScope,
    private val crypto: PhoneCrypto = PhoneCrypto(),
) : com.matzuka.app.alert.EmergencySettingsProvider {
    private val dataStore = multiProcessPreferences(context, "hatzilu_settings_v3", scope)
    private val json = Json { ignoreUnknownKeys = true }
    private val key = stringPreferencesKey("settings_json")

    val state: StateFlow<AppSettings> = dataStore.data
        .map { preferences -> decode(preferences[key]) }
        .catch { emit(AppSettings()) }
        .stateIn(scope, SharingStarted.Eagerly, AppSettings())

    override suspend fun current(): AppSettings = decode(dataStore.data.first()[key])

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        dataStore.edit { preferences ->
            preferences[key] = json.encodeToString(transform(decode(preferences[key])))
        }
    }

    suspend fun saveContacts(raw: List<Pair<String, String>>) {
        val valid = raw.filter { (name, phone) -> name.isNotBlank() && PhoneNumberValidator.isValid(phone) }.take(3)
        require(valid.isNotEmpty()) { "At least one valid contact is required" }
        val contacts = valid.mapIndexed { index, (name, phone) ->
            EmergencyContact(UUID.randomUUID().toString(), name.trim(), crypto.encrypt(PhoneNumberValidator.normalize(phone)), index == 0)
        }
        update { it.copy(contacts = contacts, setupCompleted = false) }
    }

    override fun resolveContacts(settings: AppSettings): List<ResolvedContact> = try {
        settings.contacts.map { ResolvedContact(it.id, it.name, crypto.decrypt(it.encryptedPhone), it.primary) }
    } catch (_: Throwable) {
        emptyList()
    }

    fun resolveContacts(): List<ResolvedContact> = resolveContacts(state.value)

    suspend fun resetAfterCryptoFailure() {
        update { it.copy(setupCompleted = false, protectionEnabled = false, contacts = emptyList()) }
    }

    suspend fun clearSensitiveData() {
        update { AppSettings(lastBootAt = it.lastBootAt) }
    }

    private fun decode(raw: String?): AppSettings = try {
        if (raw.isNullOrBlank()) AppSettings() else json.decodeFromString<AppSettings>(raw)
    } catch (_: Throwable) {
        AppSettings()
    }
}
