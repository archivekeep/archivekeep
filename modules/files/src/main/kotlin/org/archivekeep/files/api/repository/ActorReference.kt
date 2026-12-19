package org.archivekeep.files.api.repository

import kotlinx.serialization.Serializable

@Serializable
data class ActorReference(
    val type: ActorType,
    val id: String,
) {
    companion object {
        fun device(id: String) = ActorReference(ActorType.Device, id)
    }
}
