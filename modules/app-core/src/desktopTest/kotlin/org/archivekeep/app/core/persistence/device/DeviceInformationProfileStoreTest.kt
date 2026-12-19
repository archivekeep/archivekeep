package org.archivekeep.app.core.persistence.device

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.archivekeep.app.core.persistence.configuration.createConfigurationDataStore
import org.archivekeep.files.api.repository.DeviceInformation
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

class DeviceInformationProfileStoreTest {
    @Test
    fun `initialization preserves the installation id and updates persist in the profile flow`(
        @TempDir directory: File,
    ) = runTest {
        val configuration = createConfigurationDataStore(backgroundScope, directory.resolve("configuration.preferences_pb"))
        val store = DeviceInformationProfileStoreInDataStore(configuration)

        val initial = store.initialize("  Desktop  ")
        val initializedAgain = store.initialize("A different suggestion")
        val updated = store.update(initial.copy(friendlyName = "Workstation", updatedAtMillis = initial.updatedAtMillis + 1))

        assertNotEquals("A different suggestion", initializedAgain.friendlyName)
        assertEquals(initial.id, initializedAgain.id)
        assertEquals(DeviceInformation(initial.id, "Workstation", initial.updatedAtMillis + 1), updated)
        assertEquals(updated, store.profile.first())
    }

    @Test
    fun `device information and unrelated settings survive updates and reopening`(
        @TempDir directory: File,
    ) = runTest {
        val path = directory.resolve("configuration.preferences_pb")
        val firstScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val configuration = createConfigurationDataStore(firstScope, path)
        val store = DeviceInformationProfileStoreInDataStore(configuration)
        val settingKey = stringPreferencesKey("another_feature_setting")
        configuration.datastore.edit { it[settingKey] = "saved setting" }

        val initial = store.initialize("Desktop")
        val updated = store.update(initial.copy(friendlyName = "Workstation", updatedAtMillis = initial.updatedAtMillis + 1))
        assertEquals("saved setting", configuration.datastore.data.first()[settingKey])
        firstScope.coroutineContext[Job]!!.cancelAndJoin()

        val reopened = createConfigurationDataStore(backgroundScope, path)
        val reopenedStore = DeviceInformationProfileStoreInDataStore(reopened)
        assertEquals(updated, reopenedStore.initialize("Another suggestion"))
        assertEquals(updated, reopenedStore.profile.first())
        assertEquals("saved setting", reopened.datastore.data.first()[settingKey])
    }

    @Test
    fun `incomplete profile does not generate a replacement identity`(
        @TempDir directory: File,
    ) = runTest {
        val configuration = createConfigurationDataStore(backgroundScope, directory.resolve("configuration.preferences_pb"))
        configuration.datastore.edit { it[stringPreferencesKey("device_name")] = "Existing name" }
        val store = DeviceInformationProfileStoreInDataStore(configuration)

        assertFailsWith<IllegalStateException> { store.initialize("Desktop") }
        assertEquals("Existing name", configuration.datastore.data.first()[stringPreferencesKey("device_name")])
    }
}
