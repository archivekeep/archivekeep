package org.archivekeep.files.api.repository

import kotlinx.serialization.Serializable

@Serializable
@JvmInline
value class ActorType(
    val value: String,
) {
    companion object {
        val Device = ActorType("device")
    }
}
