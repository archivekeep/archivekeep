package org.archivekeep.app.desktop

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import org.archivekeep.app.core.domain.CoreApplicationServiceScope
import org.archivekeep.app.core.domain.CoreApplicationServicesGraph
import org.archivekeep.app.core.domain.device.DeviceNameSuggestion
import org.archivekeep.app.core.domain.storages.StorageDriver
import org.archivekeep.app.core.persistence.configuration.ConfigurationDataStore
import org.archivekeep.app.core.persistence.configuration.createConfigurationDataStore
import org.archivekeep.app.core.persistence.credentials.CredentialsStore
import org.archivekeep.app.core.persistence.credentials.WalletPO
import org.archivekeep.app.core.persistence.device.DeviceInformationProfileStore
import org.archivekeep.app.core.persistence.device.DeviceInformationProfileStoreInDataStore
import org.archivekeep.app.core.persistence.drivers.filesystem.DesktopFileStores
import org.archivekeep.app.core.persistence.drivers.filesystem.FileStores
import org.archivekeep.app.core.persistence.drivers.filesystem.FileSystemStorageDriver
import org.archivekeep.app.core.persistence.drivers.googledrive.DesktopGoogleDriveAuthProvider
import org.archivekeep.app.core.persistence.drivers.googledrive.GoogleDriveAuthProvider
import org.archivekeep.app.core.persistence.drivers.googledrive.GoogleDriveOAuthConfig
import org.archivekeep.app.core.persistence.registry.PreferenceDataStoreRegistryData
import org.archivekeep.app.core.persistence.registry.RegistryDataStore
import org.archivekeep.app.core.persistence.repository.MemorizedRepositoryIndexRepository
import org.archivekeep.app.core.persistence.repository.MemorizedRepositoryIndexRepositoryInDataStore
import org.archivekeep.app.core.persistence.repository.MemorizedRepositoryMetadataRepository
import org.archivekeep.app.core.persistence.repository.MemorizedRepositoryMetadataRepositoryInDataStore
import org.archivekeep.app.ui.domain.services.DesktopRepositoryOpenService
import org.archivekeep.app.ui.domain.services.RepositoryOpenService
import org.archivekeep.app.ui.domain.wiring.ApplicationServices
import org.archivekeep.app.ui.utils.ApplicationMetadata
import org.archivekeep.app.ui.utils.PropertiesApplicationMetadata
import org.archivekeep.files.api.repository.LocalFileVerificationRecords
import org.archivekeep.files.driver.filesystem.files.sqlite.createLocalFileVerificationRecords
import org.archivekeep.utils.datastore.passwordprotected.PasswordProtectedJoseStorageInFile
import org.archivekeep.utils.datastore.passwordprotected.ProtectedDataStore

@DependencyGraph(AppScope::class, additionalScopes = [CoreApplicationServiceScope::class])
interface DesktopApplicationServices :
    CoreApplicationServicesGraph,
    ApplicationServices {
    @Provides
    @SingleIn(AppScope::class)
    fun registry(scope: CoroutineScope): RegistryDataStore =
        PreferenceDataStoreRegistryData(
            scope,
            getRegistryDatastorePath().toFile(),
        )

    @Provides
    @SingleIn(AppScope::class)
    fun walletDataStore(scope: CoroutineScope): ProtectedDataStore<WalletPO> =
        PasswordProtectedJoseStorageInFile(
            getWalletDatastorePath(),
            Json.serializersModule.serializer(),
            defaultValueProducer = { WalletPO(emptySet()) },
        )

    @Binds
    val DesktopFileStores.bind: FileStores

    @Provides
    @SingleIn(AppScope::class)
    fun repositoryOpenService(fileSystemStorageDriver: FileSystemStorageDriver): RepositoryOpenService = DesktopRepositoryOpenService(fileSystemStorageDriver)

    @Binds
    val PropertiesApplicationMetadata.bind: ApplicationMetadata

    @Provides
    @SingleIn(AppScope::class)
    fun repositoryIndexMemory(scope: CoroutineScope): MemorizedRepositoryIndexRepository =
        MemorizedRepositoryIndexRepositoryInDataStore(scope, getRepositoryIndexMemoryDatastorePath().toFile())

    @Provides
    @SingleIn(AppScope::class)
    fun repositoryMetadataMemory(scope: CoroutineScope): MemorizedRepositoryMetadataRepository =
        MemorizedRepositoryMetadataRepositoryInDataStore(scope, getRepositoryMetadataMemoryDatastorePath().toFile())

    @Provides
    @SingleIn(AppScope::class)
    fun configurationDataStore(scope: CoroutineScope): ConfigurationDataStore = createConfigurationDataStore(scope, getConfigurationDatastorePath().toFile())

    @Provides
    @SingleIn(AppScope::class)
    fun localFileVerificationRecords(): LocalFileVerificationRecords = createLocalFileVerificationRecords(getVerificationHistoryDatabasePath())

    @Provides
    @SingleIn(AppScope::class)
    fun deviceInformationProfileStore(configurationDataStore: ConfigurationDataStore): DeviceInformationProfileStore =
        DeviceInformationProfileStoreInDataStore(configurationDataStore)

    @Provides
    fun deviceNameSuggestion(): DeviceNameSuggestion =
        DeviceNameSuggestion {
            System.getenv("HOSTNAME") ?: System.getenv("COMPUTERNAME") ?: System.getProperty("user.name") ?: "ArchiveKeep device"
        }

    @Provides
    @SingleIn(AppScope::class)
    fun filesystemStorageDriver(
        scope: CoroutineScope,
        fileStores: FileStores,
        credentialsStore: CredentialsStore,
    ): FileSystemStorageDriver = FileSystemStorageDriver(scope, fileStores, credentialsStore)

    @Binds
    @IntoSet
    val FileSystemStorageDriver.bind: StorageDriver

    @Provides
    @SingleIn(AppScope::class)
    fun googleDriveAuthProvider(): GoogleDriveAuthProvider {
        val clientId = "367084333033-4aa5vsts90m4mskc771mmdni028s6eb5.apps.googleusercontent.com"
        val clientSecret =
            checkNotNull(DesktopApplicationServices::class.java.getResourceAsStream("/google-drive-client-secret.txt")) {
                "Google Drive client secret resource is missing"
            }.bufferedReader().use { it.readText().trim() }
        val config = GoogleDriveOAuthConfig(clientId, clientSecret)
        return DesktopGoogleDriveAuthProvider(config)
    }

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(
            @Provides scope: CoroutineScope,
            @Provides serviceWorkDispatcher: CoroutineDispatcher,
        ): DesktopApplicationServices
    }
}
