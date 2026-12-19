package org.archivekeep.files.driver.filesystem.files.rocksdb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import maryk.rocksdb.RocksIterator
import org.archivekeep.files.api.repository.DeviceInformation
import org.archivekeep.files.api.repository.RepositoryKnownDevices
import org.archivekeep.files.driver.filesystem.files.rocksdb.model.RepositoryKnownDeviceModel
import org.archivekeep.files.driver.filesystem.shouldReplaceDeviceInformation

class RocksDBRepositoryKnownDevices(
    private val store: RocksDBStore,
) : RepositoryKnownDevices {
    private val mutex = Mutex()

    override suspend fun devices(): List<DeviceInformation> =
        withContext(Dispatchers.IO) {
            store.withDbAccess {
                val iterator: RocksIterator = newIterator(store.cfRepositoryKnownDevices)
                try {
                    iterator.seekToFirst()
                    buildList {
                        while (iterator.isValid()) {
                            add(RepositoryKnownDeviceModel.parseFrom(iterator.value()).toDeviceInformation())
                            iterator.next()
                        }
                    }.sortedBy { it.id }
                } finally {
                    iterator.close()
                }
            }
        }

    override suspend fun upsert(
        device: DeviceInformation,
        preferOnEqualTimestamp: Boolean,
    ) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                store.withDbAccess {
                    val key = device.id.encodeToByteArray()
                    val current =
                        get(store.cfRepositoryKnownDevices, key)?.let {
                            RepositoryKnownDeviceModel.parseFrom(it).toDeviceInformation()
                        }

                    if (shouldReplaceDeviceInformation(current, device, preferOnEqualTimestamp)) {
                        put(
                            store.cfRepositoryKnownDevices,
                            key,
                            device.toRepositoryKnownDeviceModel().toByteArray(),
                        )
                        store.flush()
                    }
                }
            }
        }
    }
}

private fun RepositoryKnownDeviceModel.toDeviceInformation() =
    DeviceInformation(
        id = id,
        friendlyName = friendlyName,
        updatedAtMillis = updatedAtMillis,
    )

private fun DeviceInformation.toRepositoryKnownDeviceModel() =
    RepositoryKnownDeviceModel
        .newBuilder()
        .setId(id)
        .setFriendlyName(friendlyName)
        .setUpdatedAtMillis(updatedAtMillis)
        .build()
