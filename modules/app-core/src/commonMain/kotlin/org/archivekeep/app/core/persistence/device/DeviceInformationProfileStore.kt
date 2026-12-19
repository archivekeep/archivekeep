package org.archivekeep.app.core.persistence.device

import kotlinx.coroutines.flow.Flow
import org.archivekeep.files.api.repository.DeviceInformation

interface DeviceInformationProfileStore {
    val profile: Flow<DeviceInformation?>

    suspend fun initialize(suggestedName: String): DeviceInformation

    suspend fun update(profile: DeviceInformation): DeviceInformation
}
