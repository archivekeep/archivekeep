package org.archivekeep.app.android

import android.content.Context
import android.os.Build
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
import org.archivekeep.app.core.persistence.drivers.filesystem.AndroidFileStores
import org.archivekeep.app.core.persistence.drivers.filesystem.FileStores
import org.archivekeep.app.core.persistence.drivers.filesystem.FileSystemStorageDriver
import org.archivekeep.app.core.persistence.drivers.googledrive.AndroidGoogleDriveAuthProvider
import org.archivekeep.app.core.persistence.drivers.googledrive.GoogleDriveAuthProvider
import org.archivekeep.app.core.persistence.registry.PreferenceDataStoreRegistryData
import org.archivekeep.app.core.persistence.registry.RegistryDataStore
import org.archivekeep.app.core.persistence.repository.MemorizedRepositoryIndexRepository
import org.archivekeep.app.core.persistence.repository.MemorizedRepositoryIndexRepositoryInDataStore
import org.archivekeep.app.core.persistence.repository.MemorizedRepositoryMetadataRepository
import org.archivekeep.app.core.persistence.repository.MemorizedRepositoryMetadataRepositoryInDataStore
import org.archivekeep.app.ui.domain.services.AndroidRepositoryOpenService
import org.archivekeep.app.ui.domain.services.RepositoryOpenService
import org.archivekeep.app.ui.domain.wiring.ApplicationServices
import org.archivekeep.app.ui.utils.ApplicationMetadata
import org.archivekeep.files.api.repository.LocalFileVerificationRecords
import org.archivekeep.files.driver.filesystem.files.sqlite.createLocalFileVerificationRecords
import org.archivekeep.utils.datastore.passwordprotected.ProtectedDataStore
import java.util.concurrent.Executor

@DependencyGraph(AppScope::class, additionalScopes = [CoreApplicationServiceScope::class])
interface AndroidApplicationServices :
    CoreApplicationServicesGraph,
    ApplicationServices {
    @Binds
    val AndroidFileStores.bind: FileStores

    @Binds
    val AndroidApplicationMetadata.bind: ApplicationMetadata

    @Binds
    val AndroidRepositoryOpenService.bind: RepositoryOpenService

    @Provides
    @SingleIn(AppScope::class)
    fun registry(
        scope: CoroutineScope,
        paths: AndroidEnvironmentPaths,
    ): RegistryDataStore = PreferenceDataStoreRegistryData(scope, paths.getRegistryDatastoreFile())

    @Provides
    @SingleIn(AppScope::class)
    fun walletDataStore(
        scope: CoroutineScope,
        paths: AndroidEnvironmentPaths,
    ): ProtectedDataStore<WalletPO> =
        SecretKeyProtectedDataStore(
            paths.getWalletDatastoreFile().toPath(),
            Json.serializersModule.serializer(),
            keyAlias = "Credentials Wallet Key",
            defaultValueProducer = { WalletPO(emptySet()) },
        )

    @Provides
    @SingleIn(AppScope::class)
    fun repositoryIndexMemory(
        scope: CoroutineScope,
        paths: AndroidEnvironmentPaths,
    ): MemorizedRepositoryIndexRepository = MemorizedRepositoryIndexRepositoryInDataStore(scope, paths.getRepositoryIndexMemoryDatastoreFile())

    @Provides
    @SingleIn(AppScope::class)
    fun repositoryMetadataMemory(
        scope: CoroutineScope,
        paths: AndroidEnvironmentPaths,
    ): MemorizedRepositoryMetadataRepository = MemorizedRepositoryMetadataRepositoryInDataStore(scope, paths.getRepositoryMetadataMemoryDatastoreFile())

    @Provides
    @SingleIn(AppScope::class)
    fun configurationDataStore(
        scope: CoroutineScope,
        paths: AndroidEnvironmentPaths,
    ): ConfigurationDataStore = createConfigurationDataStore(scope, paths.getConfigurationDatastoreFile())

    @Provides
    @SingleIn(AppScope::class)
    fun localFileVerificationRecords(paths: AndroidEnvironmentPaths): LocalFileVerificationRecords =
        createLocalFileVerificationRecords(paths.getVerificationHistoryDatabaseFile().toPath())

    @Provides
    @SingleIn(AppScope::class)
    fun deviceInformationProfileStore(configurationDataStore: ConfigurationDataStore): DeviceInformationProfileStore =
        DeviceInformationProfileStoreInDataStore(configurationDataStore)

    @Provides
    fun deviceNameSuggestion(): DeviceNameSuggestion = DeviceNameSuggestion { Build.MODEL ?: "Android device" }

    @Provides
    @SingleIn(AppScope::class)
    @IntoSet
    fun filesystemStorageDriver(
        scope: CoroutineScope,
        fileStores: FileStores,
        credentialsStore: CredentialsStore,
    ): StorageDriver = FileSystemStorageDriver(scope, fileStores, credentialsStore)

    @Provides
    @SingleIn(AppScope::class)
    fun googleDriveAuthProvider(): GoogleDriveAuthProvider = AndroidGoogleDriveAuthProvider(BuildConfig.GOOGLE_DRIVE_CLIENT_ID)

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(
            @Provides context: Context,
            @Provides executor: Executor,
            @Provides serviceWorkDispatcher: CoroutineDispatcher,
            @Provides scope: CoroutineScope,
            @Provides paths: AndroidEnvironmentPaths,
        ): AndroidApplicationServices
    }
}
