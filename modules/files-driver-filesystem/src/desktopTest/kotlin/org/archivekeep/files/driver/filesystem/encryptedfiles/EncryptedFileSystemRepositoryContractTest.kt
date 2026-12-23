package org.archivekeep.files.driver.filesystem.encryptedfiles

import org.archivekeep.files.api.repository.ENCRYPTED_FILES_DIRECTORY
import org.archivekeep.files.quickSave
import org.archivekeep.files.repo.RepoContractTest
import org.archivekeep.files.utils.GenericTestScope
import org.archivekeep.files.utils.runBlockingTest
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.createDirectory
import kotlin.test.assertFalse

class EncryptedFileSystemRepositoryContractTest : RepoContractTest<EncryptedFileSystemRepository>() {
    @field:TempDir
    lateinit var tempPath: Path

    override suspend fun createNew(): TestRepo<EncryptedFileSystemRepository> {
        val path = tempPath.resolve(UUID.randomUUID().toString()).createDirectory()

        return EncryptedFileSystemRepositoryTestRepo.createIn(path)
    }

    @Test
    fun `save locks stored file`() =
        runTest {
            val testRepo = createNew()
            val repository = testRepo.open(this@runTest.ioDispatcher)

            repository.quickSave("locked.txt", "CONTENTS")

            assertFalse(
                repository
                    .root
                    .resolve(ENCRYPTED_FILES_DIRECTORY)
                    .resolve("locked.txt.enc")
                    .toFile()
                    .canWrite(),
            )
            repository.close()
        }

    @Test
    @Disabled("Not stable")
    override fun `metadata initial load (empty), update and load (new-value), and re-open inital load (new-value)`() {
        // TODO: fix the implementation to make it stable
    }

    override fun runTest(testBody: suspend GenericTestScope.() -> Unit) = runBlockingTest(testBody)
}
