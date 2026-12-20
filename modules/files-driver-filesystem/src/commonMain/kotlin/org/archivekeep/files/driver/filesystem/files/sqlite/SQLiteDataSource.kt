package org.archivekeep.files.driver.filesystem.files.sqlite

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import kotlinx.coroutines.CancellationException
import org.archivekeep.files.api.repository.ActorReference
import org.archivekeep.files.api.repository.ActorType
import org.archivekeep.files.api.repository.DeviceInformation
import org.archivekeep.files.api.repository.FileVerificationOutcome
import org.archivekeep.files.api.repository.FileVerificationRecord
import org.archivekeep.files.driver.filesystem.shouldReplaceDeviceInformation
import java.util.Date

class SQLiteDataSource(
    private val database: ArchiveDatabase,
) {
    val files = database.fileDAO().getFiles()

    suspend fun file(path: String) = database.fileDAO().getFileByPath(path)

    suspend fun getKnownDevices(): List<DeviceInformation> =
        database
            .repositoryKnownDeviceDAO()
            .getDevices()
            .map {
                DeviceInformation(it.id, it.friendlyName, it.updatedAtMillis)
            }.sortedBy { it.id }

    suspend fun upsertKnownDevice(
        device: DeviceInformation,
        preferOnEqualTimestamp: Boolean,
    ) {
        database.useWriterConnection { transactor ->
            transactor.immediateTransaction {
                val dao = database.repositoryKnownDeviceDAO()
                val current =
                    dao.getDeviceById(device.id)?.let {
                        DeviceInformation(it.id, it.friendlyName, it.updatedAtMillis)
                    }

                if (shouldReplaceDeviceInformation(current, device, preferOnEqualTimestamp)) {
                    dao.upsert(
                        RepositoryKnownDeviceEntity(
                            id = device.id,
                            friendlyName = device.friendlyName,
                            updatedAtMillis = device.updatedAtMillis,
                        ),
                    )
                }
            }
        }
    }

    suspend fun getFileVerificationRecords(namespace: String): List<FileVerificationRecord> =
        database
            .fileVerificationRecordDAO()
            .records(namespace)
            .map {
                FileVerificationRecord(
                    actor = ActorReference(ActorType(it.actorType), it.actorId),
                    path = it.path,
                    outcome = FileVerificationOutcome.valueOf(it.outcome),
                    expectedChecksumSha256 = it.expectedChecksumSha256,
                    actualChecksumSha256 = it.actualChecksumSha256,
                    expectedSize = it.expectedSize,
                    actualSize = it.actualSize,
                    startedAtMillis = it.startedAtMillis,
                    durationMillis = it.durationMillis,
                )
            }

    suspend fun upsertFileVerificationRecord(
        namespace: String,
        record: FileVerificationRecord,
    ) {
        database.useWriterConnection { transactor ->
            transactor.immediateTransaction {
                val dao = database.fileVerificationRecordDAO()
                val current = dao.record(namespace, record.actor.type.value, record.actor.id, record.path)
                if (current == null || current.startedAtMillis <= record.startedAtMillis) {
                    dao.upsert(
                        FileVerificationRecordEntity(
                            namespace = namespace,
                            actorType = record.actor.type.value,
                            actorId = record.actor.id,
                            path = record.path,
                            outcome = record.outcome.name,
                            expectedChecksumSha256 = record.expectedChecksumSha256,
                            actualChecksumSha256 = record.actualChecksumSha256,
                            expectedSize = record.expectedSize,
                            actualSize = record.actualSize,
                            startedAtMillis = record.startedAtMillis,
                            durationMillis = record.durationMillis,
                        ),
                    )
                }
            }
        }
    }

    suspend fun deleteFileVerificationRecords(namespace: String) {
        database.fileVerificationRecordDAO().deleteNamespace(namespace)
    }

    suspend fun deleteFileVerificationRecords(
        namespace: String,
        actor: ActorReference,
    ) {
        database.fileVerificationRecordDAO().deleteActor(namespace, actor.type.value, actor.id)
    }

    suspend fun storeFile(
        path: String,
        size: Long,
        lastModified: Date,
        checksumSha256: String,
        dropIncomingFile: Boolean = false,
        reindex: Boolean = false,
    ) {
        database.useWriterConnection { transactor ->
            transactor.immediateTransaction {
                val newFileEntity =
                    FileEntity(
                        path = path,
                        size = size,
                        lastModified = lastModified,
                        checksumSha256 = checksumSha256,
                    )

                if (!reindex) {
                    database.fileDAO().addFile(newFileEntity)
                } else {
                    database.fileDAO().updateFile(newFileEntity)
                }

                if (dropIncomingFile) {
                    database.incomingFileDAO().removeIncomingFile(path)
                }
            }
        }
    }

    suspend fun remove(path: String) {
        database.fileDAO().removeFile(path)
    }

    suspend fun storeIncomingFile(
        path: String,
        tmpWritePath: String,
        size: Long,
        checksumSha256: String,
        lastAlive: Date,
    ) {
        database.incomingFileDAO().addIncomingFile(
            IncomingFileEntity(
                path = path,
                tmpWritePath = tmpWritePath,
                size = size,
                checksumSha256 = checksumSha256,
                lastAlive = lastAlive,
            ),
        )
    }

    suspend fun updateIncomingFileLastAlive(
        path: String,
        date: Date,
    ) {
        database.useWriterConnection { transactor ->
            transactor.immediateTransaction {
                database.incomingFileDAO().updateIncomingFile(
                    database.incomingFileDAO().getIncomingFileByPath(path)!!.copy(lastAlive = date),
                )
            }
        }
    }

    suspend fun removeIncomingFile(path: String) {
        database.incomingFileDAO().removeIncomingFile(path)
    }

    suspend fun getIncomingFilesAliveBefore(date: Date): List<IncomingFileEntity> = database.incomingFileDAO().getIncomingFilesAliveBefore(date)

    suspend fun getMovesAliveBefore(date: Date): List<PendingMoveEntity> = database.pendingMoveDAO().getPendingMovesAliveBefore(date)

    suspend fun beginMove(
        from: String,
        to: String,
        lastAlive: Date,
    ): PendingMove {
        val originalFile = database.fileDAO().getFileByPath(from)!!

        database.pendingMoveDAO().addPendingMove(
            PendingMoveEntity(
                from = from,
                to = to,
                checksumSha256 = originalFile.checksumSha256,
                size = originalFile.size,
                lastAlive = lastAlive,
            ),
        )

        return PendingMove(from, to, originalFile.size, originalFile.checksumSha256)
    }

    inner class PendingMove(
        val from: String,
        val to: String,
        val size: Long,
        val checksumSha256: String,
    ) {
        suspend fun updateMoveLastAlive(date: Date) {
            database.useWriterConnection { transactor ->
                transactor.immediateTransaction {
                    database.pendingMoveDAO().updatePendingMove(
                        database.pendingMoveDAO().getPendingMoveByPath(to)!!.copy(lastAlive = date),
                    )
                }
            }
        }

        suspend fun failed() {
            database.pendingMoveDAO().removePendingMove(to)
        }

        suspend fun completed(lastModified: Date) {
            database.useWriterConnection { transactor ->
                transactor.immediateTransaction {
                    database.fileDAO().removeFile(from)
                    database.pendingMoveDAO().removePendingMove(to)
                    database.fileDAO().addFile(
                        FileEntity(
                            path = to,
                            size = size,
                            checksumSha256 = checksumSha256,
                            lastModified = lastModified,
                        ),
                    )
                }
            }
        }
    }

    suspend fun removePendingMove(to: String) {
        database.pendingMoveDAO().removePendingMove(to)
    }

    fun closeSync() {
        try {
            database.close()
        } catch (e: CancellationException) {
            println("Error closing database (probably still in use): $e")
            e.printStackTrace()
        }
    }
}
