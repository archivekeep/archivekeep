package org.archivekeep.files.repo

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import org.archivekeep.files.api.repository.ArchiveFileInfo
import org.archivekeep.files.api.repository.LocalRepo
import org.archivekeep.files.api.repository.operations.StatusOperation
import org.archivekeep.files.eventuallyShouldBeLoadedAndValueShouldBe
import org.archivekeep.files.flowToInputStream
import org.archivekeep.files.quickSave
import org.archivekeep.files.testContents01
import org.archivekeep.files.testContents01InitialWorkingStatus
import org.archivekeep.files.utils.GenericTestScope
import org.archivekeep.files.utils.standardRunTest
import org.archivekeep.files.withContentsFrom
import org.archivekeep.utils.loading.Loadable
import org.archivekeep.utils.loading.stateIn
import org.junit.jupiter.api.RepeatedTest
import org.junit.jupiter.api.Test
import kotlin.test.assertFalse

@OptIn(ExperimentalStdlibApi::class)
abstract class WorkingRepoContractTest<T : LocalRepo> {
    interface TestRepo<T : LocalRepo> {
        suspend fun open(
            scope: GenericTestScope,
            testDispatcher: CoroutineDispatcher,
        ): T

        fun createUncommittedFile(
            filename: String,
            bytes: ByteArray,
        )

        fun overwriteFile(
            filename: String,
            bytes: ByteArray,
            preserveTimestamp: Boolean = false,
        )

        fun deleteFile(filename: String)

        fun setFileTimestamp(
            filename: String,
            millis: Long,
        )

        fun fileExists(filename: String): Boolean

        fun fileCanWrite(filename: String): Boolean

        fun directoryExists(dirPath: String): Boolean
    }

    abstract fun createNew(): TestRepo<T>

    // TODO: `save should not overwrite existing UNCOMMITTED file`

    // TODO: `move should not overwrite existing UNCOMMITTED file`

    @Test
    fun `add locks indexed file`() =
        runTest {
            val testRepo = createNew()
            val repoAccessor = testRepo.open(this@runTest, getDispatcher())
            testRepo.createUncommittedFile("locked.txt", "CONTENTS".toByteArray())

            repoAccessor.add("locked.txt")

            assertFalse(testRepo.fileCanWrite("locked.txt"))
            repoAccessor.close()
        }

    @Test
    fun `save locks stored file`() =
        runTest {
            val testRepo = createNew()
            val repoAccessor = testRepo.open(this@runTest, getDispatcher())

            repoAccessor.quickSave("locked.txt", "CONTENTS")

            assertFalse(testRepo.fileCanWrite("locked.txt"))
            repoAccessor.close()
        }

    @RepeatedTest(4)
    fun `local index loads and updates after save`() =
        runTest {
            val testRepo = createNew()

            val repoAccessor =
                testRepo
                    .open(this@runTest, getDispatcher())
                    .withContentsFrom(testContents01)

            val indexFlowState =
                repoAccessor
                    .localIndex
                    .stateIn(backgroundScope, SharingStarted.Eagerly)

            var allStates = listOf(indexFlowState.value)
            backgroundScope.launch {
                repoAccessor
                    .localIndex
                    .collect {
                        allStates = allStates + listOf(it)
                    }
            }

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe testContents01InitialWorkingStatus

            repoAccessor.save(
                "BIG_FILE.txt",
                ArchiveFileInfo(
                    (20 * (1024 * 128) * "12345678".length).toLong(),
                    "5f148ac95d8f76f453d151c9d6608a5922f12a4b9fe041e809342d4c4b9e4aeb",
                ),
                flow {
                    for (i in 0..<20) {
                        emit((0..<(1024 * 128)).joinToString("") { "12345678" }.toByteArray())
                    }
                }.flowToInputStream(backgroundScope),
            )

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe
                StatusOperation.Result(
                    newFiles = emptyList(),
                    indexedFiles =
                        listOf(
                            "A/01.txt",
                            "A/02.txt",
                            "B/03.txt",
                            "BIG_FILE.txt",
                        ),
                    modifiedIndexedFiles = emptyList(),
                    missingFiles = emptyList(),
                )

            val undesiredStateEmit = allStates.firstOrNull { it is Loadable.Loaded && it.value.newFiles.isNotEmpty() }
            assert(undesiredStateEmit == null) {
                "Shouldn't ever emit in-progress file as unindexed file, but got: $undesiredStateEmit"
            }
        }

    @RepeatedTest(4)
    fun `local uncommitted file create`() =
        runTest {
            val testRepo = createNew()

            val repoAccessor =
                testRepo
                    .open(this@runTest, getDispatcher())
                    .withContentsFrom(testContents01)

            val indexFlowState =
                repoAccessor
                    .localIndex
                    .stateIn(backgroundScope, SharingStarted.Eagerly)

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe testContents01InitialWorkingStatus

            testRepo.createUncommittedFile(
                "BIG_FILE.txt",
                (0..1000000).joinToString(separator = "") { "123456" }.toByteArray(),
            )

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe
                StatusOperation.Result(
                    newFiles =
                        listOf(
                            "BIG_FILE.txt",
                        ),
                    indexedFiles =
                        listOf(
                            "A/01.txt",
                            "A/02.txt",
                            "B/03.txt",
                        ),
                    modifiedIndexedFiles = emptyList(),
                    missingFiles = emptyList(),
                )
        }

    @RepeatedTest(4)
    fun shouldDetectDeleteAndSupportRemove() =
        runTest {
            val testRepo = createNew()

            val repoAccessor =
                testRepo
                    .open(this@runTest, getDispatcher())
                    .withContentsFrom(testContents01)

            val indexFlowState =
                repoAccessor
                    .localIndex
                    .stateIn(backgroundScope, SharingStarted.Eagerly)

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe testContents01InitialWorkingStatus

            testRepo.deleteFile("A/02.txt")

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe
                StatusOperation.Result(
                    newFiles = emptyList(),
                    indexedFiles =
                        listOf(
                            "A/01.txt",
                            "B/03.txt",
                        ),
                    modifiedIndexedFiles = emptyList(),
                    missingFiles = listOf("A/02.txt"),
                )

            repoAccessor.remove("A/02.txt")

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe
                StatusOperation.Result(
                    newFiles = emptyList(),
                    indexedFiles =
                        listOf(
                            "A/01.txt",
                            "B/03.txt",
                        ),
                    modifiedIndexedFiles = emptyList(),
                    missingFiles = emptyList(),
                )
        }

    @RepeatedTest(4)
    open fun shouldDetectTimestampModificationOfIndexedFileAndSupportReAdd() =
        runTest {
            val testRepo = createNew()

            val repoAccessor =
                testRepo
                    .open(this@runTest, getDispatcher())
                    .withContentsFrom(testContents01)

            val indexFlowState =
                repoAccessor
                    .localIndex
                    .stateIn(backgroundScope, SharingStarted.Eagerly)

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe testContents01InitialWorkingStatus

            testRepo.overwriteFile("A/02.txt", "A/99.txt".toByteArray())

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe
                StatusOperation.Result(
                    newFiles = emptyList(),
                    indexedFiles =
                        listOf(
                            "A/01.txt",
                            "A/02.txt",
                            "B/03.txt",
                        ),
                    modifiedIndexedFiles =
                        listOf(
                            "A/02.txt",
                        ),
                    missingFiles = emptyList(),
                )

            repoAccessor.add("A/02.txt", reindex = true)

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe
                StatusOperation.Result(
                    newFiles = emptyList(),
                    indexedFiles =
                        listOf(
                            "A/01.txt",
                            "A/02.txt",
                            "B/03.txt",
                        ),
                    modifiedIndexedFiles = emptyList(),
                    missingFiles = emptyList(),
                )
        }

    @RepeatedTest(4)
    open fun shouldDetectSizeModificationOfIndexedFileAndSupportReAdd() =
        runTest {
            val testRepo = createNew()

            val repoAccessor =
                testRepo
                    .open(this@runTest, getDispatcher())
                    .withContentsFrom(testContents01)

            val indexFlowState =
                repoAccessor
                    .localIndex
                    .stateIn(backgroundScope, SharingStarted.Eagerly)

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe testContents01InitialWorkingStatus

            testRepo.overwriteFile(
                "A/02.txt",
                (0..1000000).joinToString(separator = "") { "123456" }.toByteArray(),
                preserveTimestamp = true,
            )

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe
                StatusOperation.Result(
                    newFiles = emptyList(),
                    indexedFiles =
                        listOf(
                            "A/01.txt",
                            "A/02.txt",
                            "B/03.txt",
                        ),
                    modifiedIndexedFiles = listOf("A/02.txt"),
                    missingFiles = emptyList(),
                )

            repoAccessor.add("A/02.txt", reindex = true)

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe
                StatusOperation.Result(
                    newFiles = emptyList(),
                    indexedFiles =
                        listOf(
                            "A/01.txt",
                            "A/02.txt",
                            "B/03.txt",
                        ),
                    modifiedIndexedFiles = emptyList(),
                    missingFiles = emptyList(),
                )
        }

    @RepeatedTest(4)
    open fun `prepareAdd with file modified between prepare and add should detect modification`() =
        runTest {
            val testRepo = createNew()

            val repoAccessor =
                testRepo
                    .open(this@runTest, getDispatcher())
                    .withContentsFrom(testContents01)

            val indexFlowState =
                repoAccessor
                    .localIndex
                    .stateIn(backgroundScope, SharingStarted.Eagerly)

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe testContents01InitialWorkingStatus

            val preparedAdd = repoAccessor.prepareAdd("A/02.txt")

            testRepo.setFileTimestamp(
                "A/02.txt",
                System.currentTimeMillis() + 2000,
            )

            preparedAdd.add(reindex = true)

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe
                StatusOperation.Result(
                    newFiles = emptyList(),
                    indexedFiles =
                        listOf(
                            "A/01.txt",
                            "A/02.txt",
                            "B/03.txt",
                        ),
                    modifiedIndexedFiles =
                        listOf(
                            "A/02.txt",
                        ),
                    missingFiles = emptyList(),
                )

            repoAccessor.add("A/02.txt", reindex = true)

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe
                StatusOperation.Result(
                    newFiles = emptyList(),
                    indexedFiles =
                        listOf(
                            "A/01.txt",
                            "A/02.txt",
                            "B/03.txt",
                        ),
                    modifiedIndexedFiles = emptyList(),
                    missingFiles = emptyList(),
                )
        }

    @RepeatedTest(4)
    open fun `move should remove empty parent directories`() =
        runTest {
            val testRepo = createNew()

            val repoAccessor =
                testRepo
                    .open(this@runTest, getDispatcher())
                    .withContentsFrom(testContents01)

            val indexFlowState =
                repoAccessor
                    .localIndex
                    .stateIn(backgroundScope, SharingStarted.Eagerly)

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe testContents01InitialWorkingStatus

            // Move A/01.txt out of directory A, leaving A/02.txt behind
            repoAccessor.move("A/01.txt", "C/A/01.txt")

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe
                StatusOperation.Result(
                    newFiles = emptyList(),
                    indexedFiles =
                        listOf(
                            "A/02.txt",
                            "B/03.txt",
                            "C/A/01.txt",
                        ),
                    modifiedIndexedFiles = emptyList(),
                    missingFiles = emptyList(),
                )

            assert(testRepo.fileExists("C/A/01.txt")) { "C/A/01.txt should exist after move" }
            assert(testRepo.directoryExists("C/A")) { "C/A directory should exist after move" }

            // Now move the last file out of A, so A should be removed
            repoAccessor.move("A/02.txt", "C/A/02.txt")

            indexFlowState eventuallyShouldBeLoadedAndValueShouldBe
                StatusOperation.Result(
                    newFiles = emptyList(),
                    indexedFiles =
                        listOf(
                            "B/03.txt",
                            "C/A/01.txt",
                            "C/A/02.txt",
                        ),
                    modifiedIndexedFiles = emptyList(),
                    missingFiles = emptyList(),
                )

            assert(!testRepo.directoryExists("A")) { "Directory A should be removed after last file is moved out" }
        }

    private fun GenericTestScope.getDispatcher() = coroutineContext[CoroutineDispatcher] ?: throw IllegalStateException("Dispatcher expected")

    open fun runTest(testBody: suspend GenericTestScope.() -> Unit) = standardRunTest(testBody)
}
