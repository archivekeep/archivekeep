package org.archivekeep.files.driver.filesystem.files

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.archivekeep.files.api.repository.DeviceInformation
import org.archivekeep.files.driver.filesystem.files.rocksdb.FilesRocksDbRepoFactory
import org.archivekeep.files.driver.filesystem.files.rocksdb.RocksDBRepositoryKnownDevices
import org.archivekeep.files.driver.filesystem.files.rocksdb.model.RepositoryKnownDeviceModel
import org.archivekeep.files.driver.filesystem.files.rocksdb.openRocksDBStore
import org.archivekeep.files.driver.filesystem.files.sqlite.FilesSqliteRepoFactory
import org.archivekeep.files.driver.filesystem.files.sqlite.SQLiteDataSource
import org.archivekeep.files.driver.filesystem.files.sqlite.SQLiteRepositoryKnownDevices
import org.archivekeep.files.driver.filesystem.files.sqlite.createIndexDatabase
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectory
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class DatabaseRepositoryKnownDevicesTest {
    @field:TempDir
    lateinit var tempPath: Path

    private val factories =
        listOf(
            "sqlite" to FilesSqliteRepoFactory,
            "rocksdb" to FilesRocksDbRepoFactory,
        )

    @Test
    fun `database repositories persist known devices independently from the file index`() =
        runTest {
            factories.forEach { (name, factory) ->
                val repositoryPath = tempPath.resolve(name).createDirectory()
                var repository = factory.create(repositoryPath)
                val knownDevices = assertNotNull(repository.repositoryKnownDevices)
                val filePath = repositoryPath.resolve("indexed.txt")
                filePath.writeText("indexed content")
                repository.add("indexed.txt")

                assertEquals(emptyList(), knownDevices.devices())
                knownDevices.upsert(DeviceInformation("device-1", "Laptop", 10))
                knownDevices.upsert(DeviceInformation("device-1", "Zebra", 10))
                knownDevices.upsert(DeviceInformation("device-1", "Ada", 10))
                knownDevices.upsert(DeviceInformation("device-1", "Current name", 10), preferOnEqualTimestamp = true)
                knownDevices.upsert(DeviceInformation("device-1", "Old name", 9), preferOnEqualTimestamp = true)

                val concurrentDevices =
                    (0 until 8).map { index ->
                        DeviceInformation("device-$index", "Device $index", index.toLong())
                    }
                concurrentDevices
                    .map { device ->
                        async(Dispatchers.IO) { knownDevices.upsert(device) }
                    }.awaitAll()

                repository.close()
                repository = factory.openOrNull(repositoryPath)!!
                val reopenedKnownDevices = assertNotNull(repository.repositoryKnownDevices)
                val reopenedDevices = reopenedKnownDevices.devices()

                assertEquals(listOf("indexed.txt"), repository.indexedFilenames())
                assertEquals(
                    concurrentDevices
                        .filter { it.id != "device-1" }
                        .sortedBy { it.id },
                    reopenedDevices.filter { it.id != "device-1" },
                )
                assertEquals(
                    DeviceInformation("device-1", "Current name", 10),
                    reopenedDevices.first { it.id == "device-1" },
                )
                repository.close()
            }
        }

    @Test
    fun `sqlite migration preserves existing indexed files`() =
        runTest {
            val databasePath = tempPath.resolve("legacy.db")
            val legacyConnection = BundledSQLiteDriver().open(databasePath.toAbsolutePath().toString())
            legacyConnection.execSQL(
                """CREATE TABLE IF NOT EXISTS `FileEntity` (`path` TEXT NOT NULL, `size` INTEGER NOT NULL, `checksumSha256` TEXT NOT NULL, `lastModified` INTEGER NOT NULL, PRIMARY KEY(`path`))""",
            )
            legacyConnection.execSQL(
                """CREATE TABLE IF NOT EXISTS `IncomingFileEntity` (`path` TEXT NOT NULL, `tmpWritePath` TEXT NOT NULL, `size` INTEGER NOT NULL, `checksumSha256` TEXT NOT NULL, `lastAlive` INTEGER NOT NULL, PRIMARY KEY(`path`))""",
            )
            legacyConnection.execSQL(
                """CREATE TABLE IF NOT EXISTS `PendingMoveEntity` (`to` TEXT NOT NULL, `from` TEXT NOT NULL, `size` INTEGER NOT NULL, `checksumSha256` TEXT NOT NULL, `lastAlive` INTEGER NOT NULL, PRIMARY KEY(`to`))""",
            )
            legacyConnection.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            legacyConnection.execSQL("INSERT INTO `FileEntity` VALUES ('existing.txt', 5, 'checksum', 1)")
            legacyConnection.execSQL("INSERT INTO room_master_table VALUES (42, 'legacy-schema')")
            legacyConnection.execSQL("PRAGMA user_version = 1")
            legacyConnection.close()

            val migratedDatabase = createIndexDatabase(databasePath)
            val migratedDataSource = SQLiteDataSource(migratedDatabase)

            assertEquals("existing.txt", migratedDataSource.file("existing.txt")?.path)
            assertEquals(emptyList(), migratedDataSource.getKnownDevices())
            migratedDatabase.close()
        }

    @Test
    fun `sqlite serializes updates across repository instances`() =
        runTest {
            val repositoryPath = tempPath.resolve("sqlite-concurrent").createDirectory()
            val archivePath = repositoryPath.resolve(".archive").createDirectory()
            val databasePath = archivePath.resolve("archivekeep.db")
            val firstDatabase = createIndexDatabase(databasePath)
            val secondDatabase = createIndexDatabase(databasePath)
            val first = SQLiteRepositoryKnownDevices(SQLiteDataSource(firstDatabase))
            val second = SQLiteRepositoryKnownDevices(SQLiteDataSource(secondDatabase))
            val devices =
                (0 until 12).map { index ->
                    DeviceInformation("device-$index", "Device $index", index.toLong())
                }

            try {
                devices
                    .mapIndexed { index, device ->
                        async(Dispatchers.IO) {
                            val store = if (index % 2 == 0) first else second
                            store.upsert(device)
                        }
                    }.awaitAll()

                assertEquals(devices.sortedBy { it.id }, first.devices())
            } finally {
                firstDatabase.close()
                secondDatabase.close()
            }
        }

    @Test
    fun `rocksdb stores and reads known devices as protobuf`() =
        runTest {
            val store = openRocksDBStore(tempPath.resolve("rocksdb-protobuf").toString())
            val knownDevices = RocksDBRepositoryKnownDevices(store)
            val device = DeviceInformation("device-π", "München 🐈", Long.MAX_VALUE - 2)

            try {
                val seededModel =
                    RepositoryKnownDeviceModel
                        .newBuilder()
                        .setId(device.id)
                        .setFriendlyName(device.friendlyName)
                        .setUpdatedAtMillis(device.updatedAtMillis)
                        .build()
                store.withDbAccess {
                    put(store.cfRepositoryKnownDevices, device.id.encodeToByteArray(), seededModel.toByteArray())
                }

                assertEquals(listOf(device), knownDevices.devices())

                val updatedDevice = device.copy(friendlyName = "名前")
                knownDevices.upsert(updatedDevice, preferOnEqualTimestamp = true)
                val storedModel =
                    store.withDbAccess {
                        RepositoryKnownDeviceModel.parseFrom(get(store.cfRepositoryKnownDevices, device.id.encodeToByteArray()))
                    }

                assertEquals(updatedDevice, knownDevices.devices().single())
                assertEquals(updatedDevice.id, storedModel.id)
                assertEquals(updatedDevice.friendlyName, storedModel.friendlyName)
                assertEquals(updatedDevice.updatedAtMillis, storedModel.updatedAtMillis)
            } finally {
                store.close()
            }
        }
}
