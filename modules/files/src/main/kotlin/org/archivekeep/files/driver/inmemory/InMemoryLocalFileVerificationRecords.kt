package org.archivekeep.files.driver.inmemory

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.archivekeep.files.api.repository.FileVerificationRecord
import org.archivekeep.files.api.repository.LocalFileVerificationRecords

class InMemoryLocalFileVerificationRecords : LocalFileVerificationRecords {
    private val mutex = Mutex()
    private val recordsByNamespace = mutableMapOf<String, MutableMap<RecordKey, FileVerificationRecord>>()

    override suspend fun records(repositoryRegistrationKey: String): List<FileVerificationRecord> =
        mutex.withLock {
            recordsByNamespace[repositoryRegistrationKey]?.values?.toList().orEmpty()
        }

    override suspend fun upsert(
        repositoryRegistrationKey: String,
        record: FileVerificationRecord,
    ) {
        mutex.withLock {
            val namespace = recordsByNamespace.getOrPut(repositoryRegistrationKey) { mutableMapOf() }
            val key = RecordKey(record.actor.type.value, record.actor.id, record.path)
            val current = namespace[key]
            if (current == null || current.startedAtMillis <= record.startedAtMillis) {
                namespace[key] = record
            }
        }
    }

    override suspend fun deleteRepository(repositoryRegistrationKey: String) {
        mutex.withLock {
            recordsByNamespace.remove(repositoryRegistrationKey)
        }
    }

    private data class RecordKey(
        val actorType: String,
        val actorId: String,
        val path: String,
    )
}
