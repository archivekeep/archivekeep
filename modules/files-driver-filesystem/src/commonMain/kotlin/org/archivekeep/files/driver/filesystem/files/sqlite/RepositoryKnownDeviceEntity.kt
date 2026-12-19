package org.archivekeep.files.driver.filesystem.files.sqlite

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity
data class RepositoryKnownDeviceEntity(
    @PrimaryKey
    val id: String,
    val friendlyName: String,
    val updatedAtMillis: Long,
)
