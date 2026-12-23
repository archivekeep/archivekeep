package org.archivekeep.files.procedures.verify

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import org.archivekeep.files.api.repository.ActorReference
import org.archivekeep.files.api.repository.FileVerificationOutcome
import org.archivekeep.files.api.repository.FileVerificationRecord
import org.archivekeep.files.api.repository.LocalRepo
import org.archivekeep.files.api.repository.RepoIndex
import org.archivekeep.files.driver.filesystem.files.sqlite.FilesSqliteRepoFactory
import org.archivekeep.files.driver.inmemory.InMemoryLocalFileVerificationRecords
import org.archivekeep.files.testContents01
import org.archivekeep.files.utils.runBlockingTest
import org.archivekeep.files.withContentsFrom
import org.archivekeep.files.writeTextKeepTimestamp
import org.archivekeep.utils.loading.Loadable
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test

class VerifyContentsProcedureTest {
    @Test
    fun detectsCorruptedFiles(
        @TempDir archiveDir: File,
    ) = runBlockingTest {
        val repo =
            FilesSqliteRepoFactory
                .create(archiveDir.toPath(), this@runBlockingTest.backgroundScope.coroutineContext.job)
                .withContentsFrom(testContents01)

        // Corrupt some files by changing their content
        archiveDir.resolve("A/01.txt").makeWritableForTest().writeText("corrupted content")
        archiveDir.resolve("B/03.txt").makeWritableForTest().writeText("tampered data")

        val preparation =
            VerifyContentsProcedure()
                .prepare(repo)
                .filterIsInstance<Loadable.Loaded<VerifyContentsProcedure.PreparationResult>>()
                .first()

        preparation.value.filesToVerify shouldBe listOf("A/01.txt", "A/02.txt", "B/03.txt")

        val tracker = VerifyProgressTrackerInMemory()
        preparation.value.execute(repo, null, progressTrackers = arrayOf(tracker))

        tracker.verifiedFiles shouldBe setOf("A/02.txt")
        tracker.failedFiles.keys shouldBe setOf("A/01.txt", "B/03.txt")
        tracker.failedFiles["A/01.txt"] shouldContain "Checksum mismatch"
        tracker.failedFiles["B/03.txt"] shouldContain "Checksum mismatch"
    }

    @Test
    fun detectsMissingFiles(
        @TempDir archiveDir: File,
    ) = runBlockingTest {
        val repo =
            FilesSqliteRepoFactory
                .create(archiveDir.toPath(), this@runBlockingTest.backgroundScope.coroutineContext.job)
                .withContentsFrom(testContents01)

        // Delete some files
        archiveDir.resolve("A/01.txt").delete()
        archiveDir.resolve("A/02.txt").delete()

        val preparation =
            VerifyContentsProcedure()
                .prepare(repo)
                .filterIsInstance<Loadable.Loaded<VerifyContentsProcedure.PreparationResult>>()
                .first()

        preparation.value.filesToVerify shouldBe listOf("A/01.txt", "A/02.txt", "B/03.txt")

        val tracker = VerifyProgressTrackerInMemory()
        preparation.value.execute(repo, null, progressTrackers = arrayOf(tracker))

        tracker.verifiedFiles shouldBe setOf("B/03.txt")
        tracker.failedFiles.keys shouldBe setOf("A/01.txt", "A/02.txt")
        tracker.failedFiles["A/01.txt"] shouldBe "File not found"
        tracker.failedFiles["A/02.txt"] shouldBe "File not found"
    }

    @Test
    fun detectsSilentCorruptionWithSameSize(
        @TempDir archiveDir: File,
    ) = runBlockingTest {
        val repo =
            FilesSqliteRepoFactory
                .create(archiveDir.toPath(), this@runBlockingTest.backgroundScope.coroutineContext.job)
                .withContentsFrom(testContents01)

        // Simulate bit rot: change content but keep the same size and preserve timestamp
        val fileA = archiveDir.resolve("A/01.txt")

        // Original content is "A/01.txt" (8 bytes). Replace with different 8-byte content.
        fileA.makeWritableForTest()
        fileA.writeTextKeepTimestamp("CORRUPT!") // also 8 bytes

        val preparation =
            VerifyContentsProcedure()
                .prepare(repo)
                .filterIsInstance<Loadable.Loaded<VerifyContentsProcedure.PreparationResult>>()
                .first()

        val tracker = VerifyProgressTrackerInMemory()
        preparation.value.execute(repo, null, progressTrackers = arrayOf(tracker))

        // Even though size and timestamp are unchanged, checksum mismatch should be detected
        tracker.verifiedFiles shouldBe setOf("A/02.txt", "B/03.txt")
        tracker.failedFiles.keys shouldBe setOf("A/01.txt")
        tracker.failedFiles["A/01.txt"] shouldContain "Checksum mismatch"
    }

    @Test
    fun detectsSilentCorruptionWithDifferentSize(
        @TempDir archiveDir: File,
    ) = runBlockingTest {
        val repo =
            FilesSqliteRepoFactory
                .create(archiveDir.toPath(), this@runBlockingTest.backgroundScope.coroutineContext.job)
                .withContentsFrom(testContents01)

        // Simulate tampering: change content with different size but preserve timestamp
        val fileB = archiveDir.resolve("B/03.txt")

        // Original content is "B/03.txt" (8 bytes). Replace with longer content.
        fileB.makeWritableForTest()
        fileB.writeTextKeepTimestamp("This file has been tampered with by an attacker")

        val preparation =
            VerifyContentsProcedure()
                .prepare(repo)
                .filterIsInstance<Loadable.Loaded<VerifyContentsProcedure.PreparationResult>>()
                .first()

        val tracker = VerifyProgressTrackerInMemory()
        preparation.value.execute(repo, null, progressTrackers = arrayOf(tracker))

        // Checksum mismatch detected regardless of size change
        tracker.verifiedFiles shouldBe setOf("A/01.txt", "A/02.txt")
        tracker.failedFiles.keys shouldBe setOf("B/03.txt")
        tracker.failedFiles["B/03.txt"] shouldContain "Checksum mismatch"
    }

    @Test
    fun allFilesVerifiedWhenUnchanged(
        @TempDir archiveDir: File,
    ) = runBlockingTest {
        val repo =
            FilesSqliteRepoFactory
                .create(archiveDir.toPath(), this@runBlockingTest.backgroundScope.coroutineContext.job)
                .withContentsFrom(testContents01)

        // Don't modify any files

        val preparation =
            VerifyContentsProcedure()
                .prepare(repo)
                .filterIsInstance<Loadable.Loaded<VerifyContentsProcedure.PreparationResult>>()
                .first()

        val tracker = VerifyProgressTrackerInMemory()
        preparation.value.execute(repo, null, progressTrackers = arrayOf(tracker))

        tracker.verifiedFiles shouldBe setOf("A/01.txt", "A/02.txt", "B/03.txt")
        tracker.failedFiles shouldBe emptyMap()
    }

    @Test
    fun continueReusesRecentLocalResultsButFullVerificationChecksEveryChecksum(
        @TempDir archiveDir: File,
    ) = runBlockingTest {
        val repo =
            FilesSqliteRepoFactory
                .create(archiveDir.toPath(), this@runBlockingTest.backgroundScope.coroutineContext.job)
                .withContentsFrom(testContents01)
        val localRecords = InMemoryLocalFileVerificationRecords()
        val actor = ActorReference.device("device-1")
        val registrationKey = "filesystem:test"

        preparation(repo, registrationKey, actor, localRecords).execute(repo)

        val continuePreparation = preparation(repo, registrationKey, actor, localRecords)
        continuePreparation.continueChecksumCount shouldBe 0

        archiveDir.resolve("A/01.txt").makeWritableForTest()
        archiveDir.resolve("A/01.txt").writeTextKeepTimestamp("CORRUPT!")
        val continueTracker = VerifyProgressTrackerInMemory()
        continuePreparation.execute(repo, VerificationMode.CONTINUE, null, progressTrackers = arrayOf(continueTracker))
        continueTracker.verifiedFiles shouldBe setOf("A/01.txt", "A/02.txt", "B/03.txt")

        val fullTracker = VerifyProgressTrackerInMemory()
        preparation(repo, registrationKey, actor, localRecords).execute(repo, VerificationMode.FULL, null, progressTrackers = arrayOf(fullTracker))
        fullTracker.failedFiles.keys shouldBe setOf("A/01.txt")
        fullTracker.failedFiles["A/01.txt"] shouldContain "Checksum mismatch"
    }

    @Test
    fun continueAvailabilityRequiresLocalHistoryForRegistration(
        @TempDir archiveDir: File,
    ) = runBlockingTest {
        val repo =
            FilesSqliteRepoFactory
                .create(archiveDir.toPath(), this@runBlockingTest.backgroundScope.coroutineContext.job)
                .withContentsFrom(testContents01)
        val localRecords = InMemoryLocalFileVerificationRecords()
        val actor = ActorReference.device("device-1")
        val registrationKey = "filesystem:test"

        localRecords.upsert(
            "filesystem:other",
            verificationRecord("A/01.txt", FileVerificationOutcome.VERIFIED).copy(actor = actor),
        )
        checkNotNull(repo.repositoryFileVerificationRecords).upsert(
            verificationRecord("A/01.txt", FileVerificationOutcome.VERIFIED).copy(actor = actor),
        )
        preparation(repo, registrationKey, actor, localRecords).hasLocalHistory shouldBe false

        localRecords.upsert(
            registrationKey,
            verificationRecord("unindexed", FileVerificationOutcome.MISSING).copy(actor = actor),
        )
        val preparationWithHistory = preparation(repo, registrationKey, actor, localRecords)
        preparationWithHistory.hasLocalHistory shouldBe true
        preparationWithHistory.continueChecksumCount shouldBe preparationWithHistory.fullChecksumCount

        localRecords.deleteRepository(registrationKey)
        preparation(repo, registrationKey, actor, localRecords).hasLocalHistory shouldBe false

        localRecords.upsert(
            registrationKey,
            verificationRecord("unindexed", FileVerificationOutcome.MISSING).copy(actor = ActorReference.device("other-device")),
        )
        val preparationWithOtherLocalActor = preparation(repo, registrationKey, actor, localRecords)
        preparationWithOtherLocalActor.hasLocalHistory shouldBe true
        preparationWithOtherLocalActor.continueChecksumCount shouldBe preparationWithOtherLocalActor.fullChecksumCount

        localRecords.deleteRepository(registrationKey)
        preparation(repo, registrationKey, actor, localRecords).hasLocalHistory shouldBe false
    }

    @Test
    fun continueStillRecordsMissingCachedFiles(
        @TempDir archiveDir: File,
    ) = runBlockingTest {
        val repo =
            FilesSqliteRepoFactory
                .create(archiveDir.toPath(), this@runBlockingTest.backgroundScope.coroutineContext.job)
                .withContentsFrom(testContents01)
        val localRecords = InMemoryLocalFileVerificationRecords()
        val actor = ActorReference.device("device-1")
        val registrationKey = "filesystem:test"

        preparation(repo, registrationKey, actor, localRecords).execute(repo)
        val continuePreparation = preparation(repo, registrationKey, actor, localRecords)
        archiveDir.resolve("A/01.txt").delete()

        val tracker = VerifyProgressTrackerInMemory()
        continuePreparation.execute(repo, VerificationMode.CONTINUE, null, progressTrackers = arrayOf(tracker))

        tracker.failedFiles["A/01.txt"] shouldBe "File not found"
        localRecords.records(registrationKey).first { it.path == "A/01.txt" }.outcome shouldBe FileVerificationOutcome.MISSING
    }

    @Test
    fun reportsSizeMismatchAfterMatchingChecksum(
        @TempDir archiveDir: File,
    ) = runBlockingTest {
        val repo =
            FilesSqliteRepoFactory
                .create(archiveDir.toPath(), this@runBlockingTest.backgroundScope.coroutineContext.job)
                .withContentsFrom(testContents01)
        val index = repo.index()
        val wrongSizeIndex =
            index.copy(
                files =
                    index.files.map {
                        if (it.path == "A/01.txt") it.copy(size = it.size!! + 1) else it
                    },
            )
        val repoWithWrongSize = withIndex(repo, wrongSizeIndex)
        val localRecords = InMemoryLocalFileVerificationRecords()
        val actor = ActorReference.device("device-1")
        val registrationKey = "filesystem:test"
        val tracker = VerifyProgressTrackerInMemory()

        preparation(repoWithWrongSize, registrationKey, actor, localRecords)
            .execute(repoWithWrongSize, progressTrackers = arrayOf(tracker))

        tracker.failedFiles.keys shouldBe setOf("A/01.txt")
        localRecords.records(registrationKey).first { it.path == "A/01.txt" }.outcome shouldBe FileVerificationOutcome.SIZE_MISMATCH
    }

    @Test
    fun unknownIndexedSizePreventsCacheReuse(
        @TempDir archiveDir: File,
    ) = runBlockingTest {
        val repo =
            FilesSqliteRepoFactory
                .create(archiveDir.toPath(), this@runBlockingTest.backgroundScope.coroutineContext.job)
                .withContentsFrom(testContents01)
        val localRecords = InMemoryLocalFileVerificationRecords()
        val actor = ActorReference.device("device-1")
        val registrationKey = "filesystem:test"
        preparation(repo, registrationKey, actor, localRecords).execute(repo)

        val index = repo.index()
        val unknownSizeIndex =
            index.copy(
                files =
                    index.files.map {
                        if (it.path == "A/01.txt") it.copy(size = null) else it
                    },
            )
        val unknownSizeRepo = withIndex(repo, unknownSizeIndex)
        val continuePreparation = preparation(unknownSizeRepo, registrationKey, actor, localRecords)

        continuePreparation.continueChecksumCount shouldBe 1
    }

    @Test
    fun continueProgressSeparatesDeepVerificationFromQuickChecks(
        @TempDir archiveDir: File,
    ) = runBlockingTest {
        val repo =
            FilesSqliteRepoFactory
                .create(archiveDir.toPath(), this@runBlockingTest.backgroundScope.coroutineContext.job)
                .withContentsFrom(testContents01)
        val localRecords = InMemoryLocalFileVerificationRecords()
        val actor = ActorReference.device("device-1")
        val registrationKey = "filesystem:test"

        archiveDir.resolve("A/01.txt").makeWritableForTest()
        archiveDir.resolve("A/01.txt").writeText("CORRUPT!")
        preparation(repo, registrationKey, actor, localRecords)
            .execute(repo, VerificationMode.CONTINUE)

        archiveDir.resolve("A/01.txt").makeWritableForTest()
        archiveDir.resolve("A/01.txt").writeText("A/01.txt")
        val continuePreparation = preparation(repo, registrationKey, actor, localRecords)
        val tracker =
            VerifyStructuredProgressTracker(
                continuePreparation.filesToVerify.toSet(),
                VerificationMode.CONTINUE,
            )
        continuePreparation.execute(
            repo,
            VerificationMode.CONTINUE,
            progressTrackers = arrayOf(tracker),
        )

        val progress = tracker.verifyProgressFlow.value
        progress.deeplyVerifiedFiles shouldBe setOf("A/01.txt")
        progress.quickCheckedFiles shouldBe setOf("A/02.txt", "B/03.txt")
        progress.failedFiles shouldBe emptyMap()
        progress.uncheckedFiles shouldBe emptySet()
    }

    @Test
    fun unfinishedFilesAndPersistenceWarningsDoNotBecomeVerificationSuccesses() {
        val tracker = VerifyStructuredProgressTracker(setOf("deep", "failed", "unchecked"), VerificationMode.FULL)
        tracker.onFileVerificationResult(
            verificationRecord("deep", FileVerificationOutcome.VERIFIED),
            cachedChecksumReused = false,
        )
        tracker.onFileVerificationResult(
            verificationRecord("failed", FileVerificationOutcome.MISSING),
            cachedChecksumReused = false,
        )
        tracker.onFilePersistenceFailure("deep", "local", IllegalStateException("storage unavailable"))
        tracker.finish(executionSucceeded = false)

        val progress = tracker.verifyProgressFlow.value
        progress.deeplyVerifiedFiles shouldBe setOf("deep")
        progress.quickCheckedFiles shouldBe emptySet()
        progress.failedFiles.keys shouldBe setOf("failed")
        progress.uncheckedFiles shouldBe setOf("unchecked")
        progress.persistenceFailedFiles shouldBe setOf("deep")
        progress.completelyVerified shouldBe false
    }

    @Test
    fun successfulFullRunIsCompleteOnlyWhenEveryFileWasDeeplyVerified() {
        val tracker = VerifyStructuredProgressTracker(setOf("first", "second"), VerificationMode.FULL)
        tracker.onFileVerificationResult(
            verificationRecord("first", FileVerificationOutcome.VERIFIED),
            cachedChecksumReused = false,
        )
        tracker.onFileVerificationResult(
            verificationRecord("second", FileVerificationOutcome.VERIFIED),
            cachedChecksumReused = false,
        )
        tracker.finish(executionSucceeded = true)

        tracker.verifyProgressFlow.value.completelyVerified shouldBe true
    }

    @Test
    fun localResultStoreFailureDoesNotFailVerificationOrStopRun(
        @TempDir archiveDir: File,
    ) = runBlockingTest {
        val repo =
            FilesSqliteRepoFactory
                .create(archiveDir.toPath(), this@runBlockingTest.backgroundScope.coroutineContext.job)
                .withContentsFrom(testContents01)
        val failingStore =
            object : org.archivekeep.files.api.repository.LocalFileVerificationRecords {
                override suspend fun records(repositoryRegistrationKey: String) = emptyList<org.archivekeep.files.api.repository.FileVerificationRecord>()

                override suspend fun upsert(
                    repositoryRegistrationKey: String,
                    record: org.archivekeep.files.api.repository.FileVerificationRecord,
                ): Unit = throw IllegalStateException("test storage failure")

                override suspend fun deleteRepository(repositoryRegistrationKey: String) {}
            }
        val tracker = VerifyProgressTrackerInMemory()

        preparation(repo, "filesystem:test", ActorReference.device("device-1"), failingStore)
            .execute(repo, progressTrackers = arrayOf(tracker))

        tracker.verifiedFiles shouldBe setOf("A/01.txt", "A/02.txt", "B/03.txt")
        tracker.failedFiles shouldBe emptyMap()
        tracker.persistenceFailedFiles shouldBe setOf("A/01.txt", "A/02.txt", "B/03.txt")
    }

    private suspend fun preparation(
        repo: org.archivekeep.files.api.repository.Repo,
        registrationKey: String,
        actor: ActorReference,
        localRecords: org.archivekeep.files.api.repository.LocalFileVerificationRecords,
    ): VerifyContentsProcedure.PreparationResult =
        VerifyContentsProcedure()
            .prepare(repo, registrationKey, actor, localRecords)
            .filterIsInstance<Loadable.Loaded<VerifyContentsProcedure.PreparationResult>>()
            .first()
            .value

    private fun File.makeWritableForTest(): File {
        check(setWritable(true)) { "Could not make $this writable for test modification" }
        return this
    }

    private fun withIndex(
        repo: LocalRepo,
        index: RepoIndex,
    ): LocalRepo =
        object : LocalRepo by repo {
            override val indexFlow = MutableStateFlow<Loadable<RepoIndex>>(Loadable.Loaded(index))
        }

    private fun verificationRecord(
        path: String,
        outcome: FileVerificationOutcome,
    ) = FileVerificationRecord(
        actor = ActorReference.device("device-1"),
        path = path,
        outcome = outcome,
        expectedChecksumSha256 = "checksum",
        actualChecksumSha256 = if (outcome == FileVerificationOutcome.VERIFIED) "checksum" else null,
        expectedSize = 1,
        actualSize = if (outcome == FileVerificationOutcome.VERIFIED) 1 else null,
        startedAtMillis = 0,
        durationMillis = 0,
    )
}

class VerifyProgressTrackerInMemory : VerifyProgressTracker {
    val verifiedFiles = mutableSetOf<String>()
    val failedFiles = mutableMapOf<String, String>()
    val persistenceFailedFiles = mutableSetOf<String>()

    override fun onFileVerified(verifiedFile: String) {
        verifiedFiles.add(verifiedFile)
    }

    override fun onFileVerificationFailed(
        failedFile: String,
        reason: String,
    ) {
        failedFiles[failedFile] = reason
    }

    override fun onFilePersistenceFailure(
        file: String,
        store: String,
        cause: Throwable,
    ) {
        persistenceFailedFiles.add(file)
    }
}
