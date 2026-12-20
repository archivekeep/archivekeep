package org.archivekeep.files.driver.filesystem.files.rocksdb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import maryk.rocksdb.RocksIterator
import org.archivekeep.files.api.repository.ActorReference
import org.archivekeep.files.api.repository.ActorType
import org.archivekeep.files.api.repository.FileVerificationOutcome
import org.archivekeep.files.api.repository.FileVerificationRecord
import org.archivekeep.files.api.repository.RepositoryFileVerificationRecords
import org.archivekeep.files.driver.filesystem.files.rocksdb.model.FileVerificationRecordKeyModel
import org.archivekeep.files.driver.filesystem.files.rocksdb.model.FileVerificationRecordModel

class RocksDBRepositoryFileVerificationRecords(
    private val store: RocksDBStore,
) : RepositoryFileVerificationRecords {
    private val mutex = Mutex()

    override suspend fun records(): List<FileVerificationRecord> =
        withContext(Dispatchers.IO) {
            store.withDbAccess {
                val iterator: RocksIterator = newIterator(store.cfFileVerificationRecords)
                try {
                    iterator.seekToFirst()
                    buildList {
                        while (iterator.isValid()) {
                            add(FileVerificationRecordModel.parseFrom(iterator.value()).toFileVerificationRecord())
                            iterator.next()
                        }
                    }.sortedWith(compareBy<FileVerificationRecord> { it.path }.thenBy { it.actor.type.value }.thenBy { it.actor.id })
                } finally {
                    iterator.close()
                }
            }
        }

    override suspend fun upsert(record: FileVerificationRecord) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                store.withDbAccess {
                    val key = record.toKeyModel().toByteArray()
                    val current =
                        get(store.cfFileVerificationRecords, key)?.let {
                            FileVerificationRecordModel.parseFrom(it).toFileVerificationRecord()
                        }

                    if (current == null || current.startedAtMillis <= record.startedAtMillis) {
                        put(store.cfFileVerificationRecords, key, record.toModel().toByteArray())
                        store.flush()
                    }
                }
            }
        }
    }

    override suspend fun deleteActor(actor: ActorReference) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                store.withDbAccess {
                    val keysToDelete = mutableListOf<ByteArray>()
                    val iterator: RocksIterator = newIterator(store.cfFileVerificationRecords)
                    try {
                        iterator.seekToFirst()
                        while (iterator.isValid()) {
                            val record = FileVerificationRecordModel.parseFrom(iterator.value()).toFileVerificationRecord()
                            if (record.actor == actor) {
                                keysToDelete += iterator.key().copyOf()
                            }
                            iterator.next()
                        }
                    } finally {
                        iterator.close()
                    }
                    keysToDelete.forEach { delete(store.cfFileVerificationRecords, it) }
                    store.flush()
                }
            }
        }
    }
}

private fun FileVerificationRecord.toKeyModel() =
    FileVerificationRecordKeyModel
        .newBuilder()
        .setActorType(actor.type.value)
        .setActorId(actor.id)
        .setPath(path)
        .build()

private fun FileVerificationRecord.toModel() =
    FileVerificationRecordModel
        .newBuilder()
        .setActorType(actor.type.value)
        .setActorId(actor.id)
        .setPath(path)
        .setOutcome(outcome.name)
        .setExpectedChecksumSha256(expectedChecksumSha256)
        .setStartedAtMillis(startedAtMillis)
        .setDurationMillis(durationMillis)
        .apply {
            this@toModel.actualChecksumSha256?.let { setActualChecksumSha256(it) }
            this@toModel.expectedSize?.let { setExpectedSize(it) }
            this@toModel.actualSize?.let { setActualSize(it) }
        }.build()

private fun FileVerificationRecordModel.toFileVerificationRecord() =
    FileVerificationRecord(
        actor = ActorReference(ActorType(actorType), actorId),
        path = path,
        outcome = FileVerificationOutcome.valueOf(outcome),
        expectedChecksumSha256 = expectedChecksumSha256,
        actualChecksumSha256 = if (hasActualChecksumSha256()) actualChecksumSha256 else null,
        expectedSize = if (hasExpectedSize()) expectedSize else null,
        actualSize = if (hasActualSize()) actualSize else null,
        startedAtMillis = startedAtMillis,
        durationMillis = durationMillis,
    )
