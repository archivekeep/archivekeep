package org.archivekeep.app.core.persistence.configuration

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import java.io.File

class ConfigurationDataStore internal constructor(
    val datastore: DataStore<Preferences>,
)

fun createConfigurationDataStore(
    scope: CoroutineScope,
    datastoreFile: File,
): ConfigurationDataStore =
    ConfigurationDataStore(
        PreferenceDataStoreFactory.create(
            corruptionHandler = null,
            migrations = emptyList(),
            scope = scope,
            produceFile = { datastoreFile },
        ),
    )
