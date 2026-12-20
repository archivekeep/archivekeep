package org.archivekeep.files.driver.filesystem.files

import org.archivekeep.files.api.repository.RepositoryFileVerificationRecords
import org.archivekeep.files.api.repository.RepositoryKnownDevices

data class DatabaseRepositoryStores(
    val index: DatabaseIndexStore,
    val repositoryKnownDevices: RepositoryKnownDevices? = null,
    val repositoryFileVerificationRecords: RepositoryFileVerificationRecords? = null,
)
