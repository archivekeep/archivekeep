package org.archivekeep.app.core.domain.device

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.archivekeep.app.core.domain.repositories.RepositoryAccessService
import org.archivekeep.app.core.persistence.device.DeviceInformationProfileStore
import org.archivekeep.app.core.persistence.registry.RegistryDataStore
import org.archivekeep.app.core.utils.identifiers.RepositoryURI
import org.archivekeep.files.api.repository.DeviceInformation
import org.archivekeep.files.api.repository.RepositoryKnownDevices
import org.archivekeep.files.api.repository.nextDeviceInformationTimestamp
import org.archivekeep.files.api.repository.normalizeDeviceName
import org.archivekeep.utils.loading.optional.OptionalLoadable

@Inject
@SingleIn(AppScope::class)
class DeviceInformationService(
    private val scope: CoroutineScope,
    private val profileStore: DeviceInformationProfileStore,
    private val repositoryAccessService: RepositoryAccessService,
    private val registry: RegistryDataStore,
    private val nameSuggestion: DeviceNameSuggestion,
) {
    private val mutex = Mutex()
    private val knownDevicesByRepository = MutableStateFlow<Map<RepositoryURI, RepositoryKnownDevices>>(emptyMap())
    private val mutableProfile = MutableStateFlow<DeviceInformation?>(null)

    val profile: StateFlow<DeviceInformation?> = mutableProfile

    init {
        scope.launch {
            try {
                mutableProfile.value = profileStore.initialize(nameSuggestion.suggestedName())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                println("Failed to initialize local device profile: ${e.message}")
            }
        }

        scope.launch {
            profileStore.profile.collectLatest { newProfile ->
                if (newProfile != null) {
                    mutableProfile.value = newProfile
                    publishToAvailableRepositoryKnownDevices()
                }
            }
        }

        scope.launch {
            registry.registeredRepositories.collectLatest { registeredRepositories ->
                knownDevicesByRepository.value = emptyMap()
                supervisorScope {
                    registeredRepositories.forEach { registeredRepository ->
                        launch {
                            observeRepository(registeredRepository.uri)
                        }
                    }
                }
            }
        }
    }

    suspend fun updateName(name: String): DeviceInformation {
        val normalizedName = normalizeDeviceName(name)
        return mutex.withLock {
            val current = mutableProfile.value ?: profileStore.initialize(nameSuggestion.suggestedName())
            if (normalizedName == current.friendlyName) {
                return@withLock current
            }
            val observedTimestamp =
                knownDevicesByRepository.value.values
                    .mapNotNull { knownDevices ->
                        try {
                            knownDevices.devices().firstOrNull { it.id == current.id }?.updatedAtMillis
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            println("Failed to read repository known devices during profile update: ${e.message}")
                            null
                        }
                    }.maxOrNull() ?: current.updatedAtMillis
            val updated =
                current.copy(
                    friendlyName = normalizedName,
                    updatedAtMillis =
                        nextDeviceInformationTimestamp(
                            System.currentTimeMillis(),
                            current.updatedAtMillis,
                            observedTimestamp,
                        ),
                )
            val saved = profileStore.update(updated)
            mutableProfile.value = saved
            publishToAvailableRepositoryKnownDevicesLocked()
            saved
        }
    }

    private suspend fun observeRepository(uri: RepositoryURI) {
        try {
            repositoryAccessService.autoUnlockRepositoryAccessor[uri].collectLatest { repositoryState ->
                val repo = (repositoryState as? OptionalLoadable.LoadedAvailable)?.value
                val knownDevices = repo?.repositoryKnownDevices
                if (knownDevices == null) {
                    knownDevicesByRepository.update { it - uri }
                } else {
                    knownDevicesByRepository.update { it + (uri to knownDevices) }
                    publishToRepositoryKnownDevices(uri, knownDevices)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            println("Failed to observe known devices for repository $uri: ${e.message}")
            knownDevicesByRepository.update { it - uri }
        }
    }

    private suspend fun publishToAvailableRepositoryKnownDevices() {
        mutex.withLock { publishToAvailableRepositoryKnownDevicesLocked() }
    }

    private suspend fun publishToAvailableRepositoryKnownDevicesLocked() {
        knownDevicesByRepository.value.toList().forEach { (uri, knownDevices) ->
            publishToRepositoryKnownDevicesLocked(uri, knownDevices)
        }
    }

    private suspend fun publishToRepositoryKnownDevices(
        uri: RepositoryURI,
        knownDevices: RepositoryKnownDevices,
    ) {
        mutex.withLock {
            publishToRepositoryKnownDevicesLocked(uri, knownDevices)
        }
    }

    private suspend fun publishToRepositoryKnownDevicesLocked(
        uri: RepositoryURI,
        knownDevices: RepositoryKnownDevices,
    ) {
        try {
            var current = mutableProfile.value ?: profileStore.initialize(nameSuggestion.suggestedName())
            val existing = knownDevices.devices().firstOrNull { it.id == current.id }
            if (existing != null && existing.updatedAtMillis > current.updatedAtMillis) {
                current =
                    profileStore.update(
                        current.copy(
                            updatedAtMillis =
                                nextDeviceInformationTimestamp(
                                    System.currentTimeMillis(),
                                    current.updatedAtMillis,
                                    existing.updatedAtMillis,
                                ),
                        ),
                    )
                mutableProfile.value = current
            }
            knownDevices.upsert(current, preferOnEqualTimestamp = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            println("Failed to publish local device information to repository $uri: ${e.message}")
        }
    }
}
