package org.archivekeep.app.core.persistence.device

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.archivekeep.app.core.persistence.configuration.ConfigurationDataStore
import org.archivekeep.files.api.repository.DeviceInformation
import org.archivekeep.files.api.repository.normalizeDeviceName
import java.util.UUID

private val DEVICE_ID_KEY = stringPreferencesKey("device_id")
private val DEVICE_NAME_KEY = stringPreferencesKey("device_name")
private val DEVICE_UPDATED_AT_KEY = longPreferencesKey("device_updated_at_millis")

class DeviceInformationProfileStoreInDataStore(
    configurationDataStore: ConfigurationDataStore,
) : DeviceInformationProfileStore {
    private val datastore = configurationDataStore.datastore

    override val profile: Flow<DeviceInformation?> =
        datastore.data.map { preferences ->
            val id = preferences[DEVICE_ID_KEY]
            val name = preferences[DEVICE_NAME_KEY]
            val updatedAtMillis = preferences[DEVICE_UPDATED_AT_KEY]
            if (id != null && name != null && updatedAtMillis != null) {
                DeviceInformation(id, name, updatedAtMillis)
            } else {
                null
            }
        }

    override suspend fun initialize(suggestedName: String): DeviceInformation {
        val normalizedSuggestion =
            runCatching { normalizeDeviceName(suggestedName) }
                .getOrElse { "ArchiveKeep device" }

        val preferences =
            datastore.edit { current ->
                val hasAnyProfileValue =
                    current[DEVICE_ID_KEY] != null ||
                        current[DEVICE_NAME_KEY] != null ||
                        current[DEVICE_UPDATED_AT_KEY] != null
                if (!hasAnyProfileValue) {
                    current[DEVICE_ID_KEY] = UUID.randomUUID().toString()
                    current[DEVICE_NAME_KEY] = normalizedSuggestion
                    current[DEVICE_UPDATED_AT_KEY] = System.currentTimeMillis()
                }
            }

        return checkNotNull(toProfile(preferences)) { "Device profile is incomplete" }
    }

    override suspend fun update(profile: DeviceInformation): DeviceInformation {
        val normalizedName = normalizeDeviceName(profile.friendlyName)
        val updated = profile.copy(friendlyName = normalizedName)
        datastore.edit { current ->
            val storedId = current[DEVICE_ID_KEY]
            require(storedId == updated.id) { "Cannot change the local device ID" }
            current[DEVICE_NAME_KEY] = updated.friendlyName
            current[DEVICE_UPDATED_AT_KEY] = updated.updatedAtMillis
        }
        return updated
    }

    private fun toProfile(preferences: Preferences): DeviceInformation? {
        val id = preferences[DEVICE_ID_KEY] ?: return null
        val name = preferences[DEVICE_NAME_KEY] ?: return null
        val updatedAtMillis = preferences[DEVICE_UPDATED_AT_KEY] ?: return null
        return DeviceInformation(id, name, updatedAtMillis)
    }
}
