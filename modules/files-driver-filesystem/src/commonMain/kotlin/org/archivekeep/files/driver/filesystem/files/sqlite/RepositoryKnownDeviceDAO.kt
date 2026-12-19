package org.archivekeep.files.driver.filesystem.files.sqlite

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface RepositoryKnownDeviceDAO {
    @Query("SELECT * FROM RepositoryKnownDeviceEntity ORDER BY id")
    suspend fun getDevices(): List<RepositoryKnownDeviceEntity>

    @Query("SELECT * FROM RepositoryKnownDeviceEntity WHERE id = :id")
    suspend fun getDeviceById(id: String): RepositoryKnownDeviceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(device: RepositoryKnownDeviceEntity)
}
