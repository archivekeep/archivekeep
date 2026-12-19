package org.archivekeep.files.driver.filesystem.files.sqlite

import org.archivekeep.files.api.repository.DeviceInformation
import org.archivekeep.files.api.repository.RepositoryKnownDevices

class SQLiteRepositoryKnownDevices(
    private val sqliteDataSource: SQLiteDataSource,
) : RepositoryKnownDevices {
    override suspend fun devices(): List<DeviceInformation> = sqliteDataSource.getKnownDevices()

    override suspend fun upsert(
        device: DeviceInformation,
        preferOnEqualTimestamp: Boolean,
    ) {
        sqliteDataSource.upsertKnownDevice(device, preferOnEqualTimestamp)
    }
}
