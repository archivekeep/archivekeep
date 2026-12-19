package org.archivekeep.files.api.repository

import kotlinx.serialization.Serializable

@Serializable
data class DeviceInformation(
    val id: String,
    val friendlyName: String,
    val updatedAtMillis: Long,
)
