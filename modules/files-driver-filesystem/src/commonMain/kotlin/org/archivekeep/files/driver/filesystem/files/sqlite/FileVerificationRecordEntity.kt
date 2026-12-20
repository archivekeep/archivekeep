package org.archivekeep.files.driver.filesystem.files.sqlite

import androidx.room.Entity

@Entity(primaryKeys = ["namespace", "actorType", "actorId", "path"])
data class FileVerificationRecordEntity(
    val namespace: String,
    val actorType: String,
    val actorId: String,
    val path: String,
    val outcome: String,
    val expectedChecksumSha256: String,
    val actualChecksumSha256: String?,
    val expectedSize: Long?,
    val actualSize: Long?,
    val startedAtMillis: Long,
    val durationMillis: Long,
)
