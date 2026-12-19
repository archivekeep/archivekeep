package org.archivekeep.files.driver.filesystem

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import org.archivekeep.files.api.repository.DeviceInformation
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RepositoryKnownDevicesTest {
    @Test
    fun `upsert keeps the newest timestamp and resolves equal timestamps deterministically`(
        @TempDir directory: Path,
    ) = runTest {
        val knownDevices = FileBasedRepositoryKnownDevices(directory.resolve("devices.json")) { true }
        val current = DeviceInformation("device-1", "Laptop", 20)

        assertEquals(emptyList(), knownDevices.devices())
        knownDevices.upsert(current)
        knownDevices.upsert(current.copy(friendlyName = "Older", updatedAtMillis = 10))
        knownDevices.upsert(current.copy(friendlyName = "Zebra"))

        assertEquals(listOf(current), knownDevices.devices())
    }

    @Test
    fun `upsert can prefer the local copy when timestamps are equal`(
        @TempDir directory: Path,
    ) = runTest {
        val knownDevices = FileBasedRepositoryKnownDevices(directory.resolve("devices.json")) { true }
        val local = DeviceInformation("device-1", "This machine", 20)

        knownDevices.upsert(local.copy(friendlyName = "Other copy"))
        knownDevices.upsert(local, preferOnEqualTimestamp = true)

        assertEquals(listOf(local), knownDevices.devices())
    }

    @Test
    fun `upsert does not replace malformed known devices`(
        @TempDir directory: Path,
    ) = runTest {
        val knownDevicesPath = directory.resolve("devices.json")
        val knownDevices = FileBasedRepositoryKnownDevices(knownDevicesPath) { true }
        knownDevices.upsert(DeviceInformation("device-1", "Laptop", 20))
        knownDevicesPath.writeText("corrupted")

        assertFailsWith<SerializationException> {
            knownDevices.upsert(DeviceInformation("device-1", "New name", 30))
        }
        assertEquals("corrupted", knownDevicesPath.readText())
    }

    @Test
    fun `separate instances preserve concurrent updates`(
        @TempDir directory: Path,
    ) = runTest {
        val knownDevicesPath = directory.resolve("devices.json")
        val updates =
            (0 until 8).map { index ->
                DeviceInformation("device-$index", "Device $index", index.toLong())
            }

        val writers =
            updates.map { device ->
                launch(Dispatchers.IO) {
                    FileBasedRepositoryKnownDevices(knownDevicesPath) { true }.upsert(device)
                }
            }
        writers.joinAll()

        assertEquals(updates.sortedBy { it.id }, FileBasedRepositoryKnownDevices(knownDevicesPath) { true }.devices())
    }

    @Test
    fun `upsert does not create a directory when repository is unavailable`(
        @TempDir directory: Path,
    ) = runTest {
        val repositoryRoot = directory.resolve("unavailable")
        val knownDevices = FileBasedRepositoryKnownDevices(repositoryRoot.resolve("devices.json")) { false }

        assertFailsWith<IOException> {
            knownDevices.upsert(DeviceInformation("device-1", "Laptop", 20))
        }
        assertEquals(false, repositoryRoot.exists())
    }
}
