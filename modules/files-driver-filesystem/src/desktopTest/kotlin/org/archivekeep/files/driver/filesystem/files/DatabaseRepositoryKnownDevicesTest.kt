package org.archivekeep.files.driver.filesystem.files

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.archivekeep.files.api.repository.ActorReference
import org.archivekeep.files.api.repository.ActorType
import org.archivekeep.files.api.repository.DeviceInformation
import org.archivekeep.files.api.repository.FileVerificationOutcome
import org.archivekeep.files.api.repository.FileVerificationRecord
import org.archivekeep.files.driver.filesystem.files.rocksdb.FilesRocksDbRepoFactory
import org.archivekeep.files.driver.filesystem.files.rocksdb.RocksDBRepositoryFileVerificationRecords
import org.archivekeep.files.driver.filesystem.files.rocksdb.RocksDBRepositoryKnownDevices
import org.archivekeep.files.driver.filesystem.files.rocksdb.model.FileVerificationRecordKeyModel
import org.archivekeep.files.driver.filesystem.files.rocksdb.model.FileVerificationRecordModel
import org.archivekeep.files.driver.filesystem.files.rocksdb.model.RepositoryKnownDeviceModel
import org.archivekeep.files.driver.filesystem.files.rocksdb.openRocksDBStore
import org.archivekeep.files.driver.filesystem.files.sqlite.FilesSqliteRepoFactory
import org.archivekeep.files.driver.filesystem.files.sqlite.SQLiteDataSource
import org.archivekeep.files.driver.filesystem.files.sqlite.SQLiteLocalFileVerificationRecords
import org.archivekeep.files.driver.filesystem.files.sqlite.SQLiteRepositoryKnownDevices
import org.archivekeep.files.driver.filesystem.files.sqlite.createIndexDatabase
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectory
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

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
                val verificationRecords = assertNotNull(repository.repositoryFileVerificationRecords)
                val verificationRecord =
                    FileVerificationRecord(
                        actor = ActorReference.device("device-verify"),
                        path = "indexed.txt",
                        outcome = FileVerificationOutcome.VERIFIED,
                        expectedChecksumSha256 = "sha256-value",
                        actualChecksumSha256 = "sha256-value",
                        expectedSize = 15,
                        actualSize = 15,
                        startedAtMillis = 1234,
                        durationMillis = 15,
                    )
                val filePath = repositoryPath.resolve("indexed.txt")
                filePath.writeText("indexed content")
                repository.add("indexed.txt")

                assertEquals(emptyList(), knownDevices.devices())
                verificationRecords.upsert(verificationRecord)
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
                val reopenedVerificationRecords = assertNotNull(repository.repositoryFileVerificationRecords)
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
                assertEquals(listOf(verificationRecord), reopenedVerificationRecords.records())
                repository.close()
            }
        }

    @Test
    fun `database repositories delete verification history for only one device`() =
        runTest {
            factories.forEach { (name, factory) ->
                val repositoryPath = tempPath.resolve("delete-verification-$name").createDirectory()
                val repository = factory.create(repositoryPath)
                try {
                    val records = assertNotNull(repository.repositoryFileVerificationRecords)
                    val deletedActorRecord =
                        FileVerificationRecord(
                            actor = ActorReference.device("device-to-delete"),
                            path = "first.txt",
                            outcome = FileVerificationOutcome.VERIFIED,
                            expectedChecksumSha256 = "checksum",
                            actualChecksumSha256 = "checksum",
                            expectedSize = 8,
                            actualSize = 8,
                            startedAtMillis = 100,
                            durationMillis = 5,
                        )
                    val retainedActorRecord = deletedActorRecord.copy(actor = ActorReference.device("other-device"), path = "second.txt")
                    val secondDeletedActorRecord = deletedActorRecord.copy(path = "third.txt")
                    records.upsert(deletedActorRecord)
                    records.upsert(retainedActorRecord)
                    records.upsert(secondDeletedActorRecord)

                    records.deleteActor(deletedActorRecord.actor)

                    assertEquals(listOf(retainedActorRecord), records.records())
                } finally {
                    repository.close()
                }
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

    @Test
    fun `rocksdb stores and reads verification history as protobuf`() =
        runTest {
            val store = openRocksDBStore(tempPath.resolve("rocksdb-verification-protobuf").toString())
            val records = RocksDBRepositoryFileVerificationRecords(store)
            val record =
                FileVerificationRecord(
                    actor = ActorReference.device("device-π"),
                    path = "folder/猫.txt",
                    outcome = FileVerificationOutcome.UNABLE_TO_VERIFY,
                    expectedChecksumSha256 = "checksum",
                    actualChecksumSha256 = null,
                    expectedSize = null,
                    actualSize = null,
                    startedAtMillis = 100,
                    durationMillis = 5,
                )
            val key =
                FileVerificationRecordKeyModel
                    .newBuilder()
                    .setActorType(record.actor.type.value)
                    .setActorId(record.actor.id)
                    .setPath(record.path)
                    .build()
            val seededModel =
                FileVerificationRecordModel
                    .newBuilder()
                    .setActorType(record.actor.type.value)
                    .setActorId(record.actor.id)
                    .setPath(record.path)
                    .setOutcome(record.outcome.name)
                    .setExpectedChecksumSha256(record.expectedChecksumSha256)
                    .setStartedAtMillis(record.startedAtMillis)
                    .setDurationMillis(record.durationMillis)
                    .build()

            try {
                store.withDbAccess {
                    put(store.cfFileVerificationRecords, key.toByteArray(), seededModel.toByteArray())
                }
                assertEquals(listOf(record), records.records())

                val updated =
                    record.copy(
                        outcome = FileVerificationOutcome.VERIFIED,
                        actualChecksumSha256 = "",
                        expectedSize = 0,
                        actualSize = 0,
                        startedAtMillis = 101,
                    )
                records.upsert(updated)
                records.upsert(record)
                assertEquals(listOf(updated), records.records())

                val storedModel =
                    store.withDbAccess {
                        FileVerificationRecordModel.parseFrom(get(store.cfFileVerificationRecords, key.toByteArray()))
                    }
                assertEquals(updated.actor.type.value, storedModel.actorType)
                assertEquals(updated.actor.id, storedModel.actorId)
                assertEquals(updated.path, storedModel.path)
                assertEquals(updated.outcome.name, storedModel.outcome)
                assertEquals(updated.expectedChecksumSha256, storedModel.expectedChecksumSha256)
                assertEquals(updated.startedAtMillis, storedModel.startedAtMillis)
                assertEquals(updated.durationMillis, storedModel.durationMillis)
                assertTrue(storedModel.hasActualChecksumSha256())
                assertEquals("", storedModel.actualChecksumSha256)
                assertTrue(storedModel.hasExpectedSize())
                assertEquals(0L, storedModel.expectedSize)
                assertTrue(storedModel.hasActualSize())
                assertEquals(0L, storedModel.actualSize)

                records.upsert(record.copy(startedAtMillis = 101))
                val clearedModel =
                    store.withDbAccess {
                        FileVerificationRecordModel.parseFrom(get(store.cfFileVerificationRecords, key.toByteArray()))
                    }
                assertFalse(clearedModel.hasActualChecksumSha256())
                assertFalse(clearedModel.hasExpectedSize())
                assertFalse(clearedModel.hasActualSize())
                assertEquals(listOf(record.copy(startedAtMillis = 101)), records.records())

                val otherActor = record.copy(actor = ActorReference(ActorType("other"), record.actor.id))
                records.upsert(otherActor)
                records.deleteActor(record.actor)
                assertEquals(listOf(otherActor), records.records())
            } finally {
                store.close()
            }
        }

    @Test
    fun `sqlite local verification history is persistent and scoped by repository key`() =
        runTest {
            val databasePath = tempPath.resolve("verification-history.db")
            val record =
                FileVerificationRecord(
                    actor = ActorReference.device("device-1"),
                    path = "folder/file.txt",
                    outcome = FileVerificationOutcome.VERIFIED,
                    expectedChecksumSha256 = "checksum",
                    actualChecksumSha256 = "checksum",
                    expectedSize = 8,
                    actualSize = 8,
                    startedAtMillis = 100,
                    durationMillis = 5,
                )

            val firstDatabase = createIndexDatabase(databasePath)
            val firstStore = SQLiteLocalFileVerificationRecords(SQLiteDataSource(firstDatabase))
            firstStore.upsert("repository-1", record)
            firstStore.upsert("repository-2", record.copy(path = "another.txt"))
            firstDatabase.close()

            val reopenedDatabase = createIndexDatabase(databasePath)
            val reopenedStore = SQLiteLocalFileVerificationRecords(SQLiteDataSource(reopenedDatabase))
            assertEquals(listOf(record), reopenedStore.records("repository-1"))
            assertEquals(listOf(record.copy(path = "another.txt")), reopenedStore.records("repository-2"))
            reopenedStore.deleteRepository("repository-1")
            assertEquals(emptyList(), reopenedStore.records("repository-1"))
            assertEquals(listOf(record.copy(path = "another.txt")), reopenedStore.records("repository-2"))
            reopenedDatabase.close()
        }
}
