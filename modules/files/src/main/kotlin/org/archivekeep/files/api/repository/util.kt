package org.archivekeep.files.api.repository

fun normalizeDeviceName(name: String): String {
    val normalized = name.trim()
    require(normalized.isNotEmpty()) { "Device name must not be empty" }
    require(normalized.codePointCount(0, normalized.length) <= 64) { "Device name must not exceed 64 characters" }
    return normalized
}

fun nextDeviceInformationTimestamp(
    currentTimeMillis: Long,
    previousTimestampMillis: Long,
    observedTimestampMillis: Long,
): Long {
    val previousFloor = Math.addExact(previousTimestampMillis, 1)
    val observedFloor = Math.addExact(observedTimestampMillis, 1)
    return maxOf(currentTimeMillis, previousFloor, observedFloor)
}

fun resolveDeviceInformation(
    copies: Iterable<DeviceInformation>,
    localProfile: DeviceInformation? = null,
): Map<String, DeviceInformation> {
    val allCopies = copies.toMutableList()
    localProfile?.let { allCopies.add(it) }

    return allCopies
        .groupBy { it.id }
        .mapValues { (id, entries) ->
            val newestTimestamp = entries.maxOf { it.updatedAtMillis }
            val newestEntries = entries.filter { it.updatedAtMillis == newestTimestamp }
            if (localProfile?.id == id && localProfile in newestEntries) {
                localProfile
            } else {
                newestEntries.minWith(compareBy<DeviceInformation> { it.friendlyName }.thenBy { it.id })
            }
        }
}

fun resolveDeviceName(
    actorReference: ActorReference,
    devices: Iterable<DeviceInformation>,
    localProfile: DeviceInformation? = null,
): String =
    if (actorReference.type == ActorType.Device) {
        resolveDeviceInformation(devices, localProfile)[actorReference.id]?.friendlyName ?: actorReference.id
    } else {
        actorReference.id
    }
