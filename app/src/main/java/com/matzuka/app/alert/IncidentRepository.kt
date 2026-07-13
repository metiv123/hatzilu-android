package com.matzuka.app.alert

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.matzuka.app.data.multiProcessPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface IncidentStore {
    suspend fun current(): EmergencyIncident?
    suspend fun save(incident: EmergencyIncident)
    suspend fun update(transform: (EmergencyIncident) -> EmergencyIncident): EmergencyIncident?
    suspend fun clear()
}

class IncidentRepository(context: Context, scope: CoroutineScope) : IncidentStore {
    private val dataStore = multiProcessPreferences(context, "hatzilu_incident_v3", scope)
    private val key = stringPreferencesKey("current_incident")
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun current(): EmergencyIncident? = decode(dataStore.data.first()[key])
    override suspend fun save(incident: EmergencyIncident) { dataStore.edit { it[key] = json.encodeToString(incident) } }
    override suspend fun update(transform: (EmergencyIncident) -> EmergencyIncident): EmergencyIncident? {
        var updated: EmergencyIncident? = null
        dataStore.edit { preferences ->
            val current = decode(preferences[key]) ?: return@edit
            val next = transform(current)
            updated = next
            preferences[key] = json.encodeToString(next)
        }
        return updated
    }
    override suspend fun clear() { dataStore.edit { it.remove(key) } }
    private fun decode(raw: String?): EmergencyIncident? = try { raw?.let(json::decodeFromString) } catch (_: Throwable) { null }
}
