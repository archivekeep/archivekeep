package org.archivekeep.files.api.repository

interface RepositoryKnownDevices {
    suspend fun devices(): List<DeviceInformation>

    suspend fun upsert(
        device: DeviceInformation,
        preferOnEqualTimestamp: Boolean = false,
    )
}
