package org.archivekeep.files.driver.filesystem.files.sqlite

import org.archivekeep.files.api.repository.ActorReference
import org.archivekeep.files.api.repository.FileVerificationRecord
import org.archivekeep.files.api.repository.LocalFileVerificationRecords
import org.archivekeep.files.api.repository.RepositoryFileVerificationRecords
import java.nio.file.Path
import kotlin.io.path.createParentDirectories

private const val repositoryRecordsNamespace = "repository"

class SQLiteRepositoryFileVerificationRecords(
    private val dataSource: SQLiteDataSource,
) : RepositoryFileVerificationRecords {
    override suspend fun records(): List<FileVerificationRecord> = dataSource.getFileVerificationRecords(repositoryRecordsNamespace)

    override suspend fun upsert(record: FileVerificationRecord) {
        dataSource.upsertFileVerificationRecord(repositoryRecordsNamespace, record)
    }

    override suspend fun deleteActor(actor: ActorReference) {
        dataSource.deleteFileVerificationRecords(repositoryRecordsNamespace, actor)
    }
}

class SQLiteLocalFileVerificationRecords(
    private val dataSource: SQLiteDataSource,
) : LocalFileVerificationRecords {
    override suspend fun records(repositoryRegistrationKey: String): List<FileVerificationRecord> =
        dataSource.getFileVerificationRecords(repositoryRegistrationKey)

    override suspend fun upsert(
        repositoryRegistrationKey: String,
        record: FileVerificationRecord,
    ) {
        dataSource.upsertFileVerificationRecord(repositoryRegistrationKey, record)
    }

    override suspend fun deleteRepository(repositoryRegistrationKey: String) {
        dataSource.deleteFileVerificationRecords(repositoryRegistrationKey)
    }
}

fun createLocalFileVerificationRecords(path: Path): SQLiteLocalFileVerificationRecords {
    path.createParentDirectories()
    return SQLiteLocalFileVerificationRecords(SQLiteDataSource(createIndexDatabase(path)))
}
