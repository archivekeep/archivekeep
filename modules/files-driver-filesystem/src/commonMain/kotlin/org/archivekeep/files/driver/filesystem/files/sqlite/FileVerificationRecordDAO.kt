package org.archivekeep.files.driver.filesystem.files.sqlite

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface FileVerificationRecordDAO {
    @Query("SELECT * FROM FileVerificationRecordEntity WHERE namespace = :namespace")
    suspend fun records(namespace: String): List<FileVerificationRecordEntity>

    @Query(
        "SELECT * FROM FileVerificationRecordEntity WHERE namespace = :namespace AND actorType = :actorType AND actorId = :actorId AND path = :path",
    )
    suspend fun record(
        namespace: String,
        actorType: String,
        actorId: String,
        path: String,
    ): FileVerificationRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: FileVerificationRecordEntity)

    @Query("DELETE FROM FileVerificationRecordEntity WHERE namespace = :namespace")
    suspend fun deleteNamespace(namespace: String)

    @Query("DELETE FROM FileVerificationRecordEntity WHERE namespace = :namespace AND actorType = :actorType AND actorId = :actorId")
    suspend fun deleteActor(
        namespace: String,
        actorType: String,
        actorId: String,
    )
}
