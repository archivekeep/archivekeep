package org.archivekeep.files.api.repository

import kotlinx.serialization.Serializable

@Serializable
enum class FileVerificationOutcome {
    VERIFIED,
    MISSING,
    CHECKSUM_MISMATCH,
    SIZE_MISMATCH,
    UNABLE_TO_VERIFY,
}

@Serializable
data class FileVerificationRecord(
    val actor: ActorReference,
    val path: String,
    val outcome: FileVerificationOutcome,
    val expectedChecksumSha256: String,
    val actualChecksumSha256: String?,
    val expectedSize: Long?,
    val actualSize: Long?,
    val startedAtMillis: Long,
    val durationMillis: Long,
)

interface LocalFileVerificationRecords {
    suspend fun records(repositoryRegistrationKey: String): List<FileVerificationRecord>

    suspend fun upsert(
        repositoryRegistrationKey: String,
        record: FileVerificationRecord,
    )

    suspend fun deleteRepository(repositoryRegistrationKey: String)

    object Unavailable : LocalFileVerificationRecords {
        override suspend fun records(repositoryRegistrationKey: String): List<FileVerificationRecord> = emptyList()

        override suspend fun upsert(
            repositoryRegistrationKey: String,
            record: FileVerificationRecord,
        ) {
        }

        override suspend fun deleteRepository(repositoryRegistrationKey: String) {}
    }
}

interface RepositoryFileVerificationRecords {
    suspend fun records(): List<FileVerificationRecord>

    suspend fun upsert(record: FileVerificationRecord)

    suspend fun deleteActor(actor: ActorReference)
}
