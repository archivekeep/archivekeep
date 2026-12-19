package org.archivekeep.files.driver.filesystem

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.archivekeep.files.api.repository.DeviceInformation
import org.archivekeep.files.api.repository.RepositoryKnownDevices
import org.archivekeep.utils.safeFileRead
import org.archivekeep.utils.safeFileReadWrite
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.createParentDirectories

class FileBasedRepositoryKnownDevices(
    private val knownDevicesPath: Path,
    private val rootExists: () -> Boolean,
) : RepositoryKnownDevices {
    private val mutex = Mutex()

    override suspend fun devices(): List<DeviceInformation> = mutex.withLock { readKnownDevices() }

    override suspend fun upsert(
        device: DeviceInformation,
        preferOnEqualTimestamp: Boolean,
    ) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                if (!knownDevicesPath.toFile().exists() && !rootExists()) {
                    throw IOException("Repository is not available while writing known devices $knownDevicesPath")
                }

                knownDevicesPath.createParentDirectories()
                safeFileReadWrite(knownDevicesPath) { content ->
                    if (content == null && !rootExists()) {
                        throw IOException("Repository is not available while writing known devices $knownDevicesPath")
                    }

                    val devices =
                        content
                            ?.let { Json.decodeFromString<List<DeviceInformation>>(it) }
                            .orEmpty()
                            .associateBy { it.id }
                            .toMutableMap()
                    val current = devices[device.id]
                    if (shouldReplaceDeviceInformation(current, device, preferOnEqualTimestamp)) {
                        devices[device.id] = device
                        Json.encodeToString(devices.values.sortedBy { it.id })
                    } else {
                        content ?: Json.encodeToString(devices.values.sortedBy { it.id })
                    }
                }
            }
        }
    }

    private suspend fun readKnownDevices(): List<DeviceInformation> =
        withContext(Dispatchers.IO) {
            val content = safeFileRead(knownDevicesPath)
            if (content == null) {
                if (rootExists()) {
                    return@withContext emptyList()
                }
                throw IOException("Repository is not available while reading known devices $knownDevicesPath")
            }

            Json.decodeFromString<List<DeviceInformation>>(content)
        }
}

internal fun shouldReplaceDeviceInformation(
    current: DeviceInformation?,
    incoming: DeviceInformation,
    preferOnEqualTimestamp: Boolean,
): Boolean =
    current == null ||
        incoming.updatedAtMillis > current.updatedAtMillis ||
        (
            incoming != current &&
                incoming.updatedAtMillis == current.updatedAtMillis &&
                (preferOnEqualTimestamp || incoming.friendlyName < current.friendlyName)
        )
