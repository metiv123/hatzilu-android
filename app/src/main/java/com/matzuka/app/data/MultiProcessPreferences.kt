package com.matzuka.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.MultiProcessDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesFileSerializer
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineScope

/** Creates one coordinated DataStore instance per process for a shared file. */
internal fun multiProcessPreferences(
    context: Context,
    name: String,
    scope: CoroutineScope,
): DataStore<Preferences> = MultiProcessDataStoreFactory.create(
    serializer = PreferencesFileSerializer,
    scope = scope,
    produceFile = { context.applicationContext.preferencesDataStoreFile(name) },
)
