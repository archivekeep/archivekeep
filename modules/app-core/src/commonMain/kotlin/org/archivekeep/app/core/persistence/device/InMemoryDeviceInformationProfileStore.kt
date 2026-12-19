package org.archivekeep.app.core.persistence.device

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.archivekeep.files.api.repository.DeviceInformation
import org.archivekeep.files.api.repository.normalizeDeviceName
import java.util.UUID

class InMemoryDeviceInformationProfileStore : DeviceInformationProfileStore {
    private val mutex = Mutex()
    private val mutableProfile = MutableStateFlow<DeviceInformation?>(null)

    override val profile: Flow<DeviceInformation?> = mutableProfile.asStateFlow()

    override suspend fun initialize(suggestedName: String): DeviceInformation =
        mutex.withLock {
            mutableProfile.value ?: DeviceInformation(
                id = UUID.randomUUID().toString(),
                friendlyName = runCatching { normalizeDeviceName(suggestedName) }.getOrElse { "ArchiveKeep device" },
                updatedAtMillis = System.currentTimeMillis(),
            ).also { mutableProfile.value = it }
        }

    override suspend fun update(profile: DeviceInformation): DeviceInformation =
        mutex.withLock {
            val current = checkNotNull(mutableProfile.value) { "Device profile is not initialized" }
            require(current.id == profile.id) { "Cannot change the local device ID" }
            profile.copy(friendlyName = normalizeDeviceName(profile.friendlyName)).also { mutableProfile.value = it }
        }
}
