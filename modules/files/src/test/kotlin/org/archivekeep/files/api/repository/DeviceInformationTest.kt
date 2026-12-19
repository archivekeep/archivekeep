package org.archivekeep.files.api.repository

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DeviceInformationTest {
    @Test
    fun `device name is trimmed and limited by Unicode characters`() {
        assertEquals("Work laptop", normalizeDeviceName("  Work laptop  "))
        assertEquals("🙂".repeat(64), normalizeDeviceName("🙂".repeat(64)))
        assertFailsWith<IllegalArgumentException> { normalizeDeviceName("  ") }
        assertFailsWith<IllegalArgumentException> { normalizeDeviceName("a".repeat(65)) }
    }

    @Test
    fun `timestamp advances past the local and observed copies`() {
        assertEquals(701, nextDeviceInformationTimestamp(500, 600, 700))
        assertEquals(1_000, nextDeviceInformationTimestamp(1_000, 600, 700))
    }

    @Test
    fun `resolution selects newest copy and prefers local profile on equal timestamp`() {
        val local = DeviceInformation("device-1", "This machine", 20)
        val copies =
            listOf(
                DeviceInformation("device-1", "Older name", 10),
                DeviceInformation("device-1", "Other equal copy", 20),
                DeviceInformation("device-2", "Zebra", 30),
                DeviceInformation("device-2", "Alpha", 30),
            )

        assertEquals("This machine", resolveDeviceInformation(copies, local)["device-1"]?.friendlyName)
        assertEquals("Alpha", resolveDeviceInformation(copies)["device-2"]?.friendlyName)
        assertEquals("This machine", resolveDeviceName(ActorReference.device("device-1"), copies, local))
        assertEquals("device-missing", resolveDeviceName(ActorReference.device("device-missing"), copies))
    }
}
