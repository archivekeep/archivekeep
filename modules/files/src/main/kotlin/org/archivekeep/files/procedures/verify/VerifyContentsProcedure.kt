package org.archivekeep.files.procedures.verify

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import org.archivekeep.files.api.repository.ActorReference
import org.archivekeep.files.api.repository.FileVerificationOutcome
import org.archivekeep.files.api.repository.FileVerificationRecord
import org.archivekeep.files.api.repository.LocalFileVerificationRecords
import org.archivekeep.files.api.repository.LocalRepo
import org.archivekeep.files.api.repository.Repo
import org.archivekeep.files.api.repository.RepoIndex
import org.archivekeep.files.performance.RepoPerformanceTracker
import org.archivekeep.utils.loading.Loadable
import org.archivekeep.utils.loading.firstLoadedOrFailure
import java.io.PrintWriter

enum class VerificationMode {
    CONTINUE,
    FULL,
}

class VerifyContentsProcedure {
    fun prepare(repo: Repo): Flow<Loadable<PreparationResult>> =
        prepare(
            repo,
            "",
            ActorReference.device("unknown"),
            LocalFileVerificationRecords.Unavailable,
        )

    fun prepare(
        repo: Repo,
        repositoryRegistrationKey: String,
        actor: ActorReference,
        localRecords: LocalFileVerificationRecords,
    ): Flow<Loadable<PreparationResult>> =
        flow {
            emit(Loadable.Loading)

            val localRepo = repo as? LocalRepo ?: throw RuntimeException("not local repo")
            val indexedFiles = localRepo.indexFlow.firstLoadedOrFailure().files
            val warnings = mutableListOf<String>()
            val localHistory =
                try {
                    localRecords.records(repositoryRegistrationKey)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    warnings += "Could not read local verification history: ${e.message}"
                    println("ERROR: could not read local verification history: $e")
                    e.printStackTrace()
                    emptyList()
                }
            val sharedHistory =
                try {
                    repo.repositoryFileVerificationRecords?.records().orEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    warnings += "Could not read repository verification history: ${e.message}"
                    println("ERROR: could not read repository verification history: $e")
                    e.printStackTrace()
                    emptyList()
                }
            val now = System.currentTimeMillis()
            val hasLocalHistory = localHistory.isNotEmpty()
            val localByPath = localHistory.filter { it.actor == actor }.associateBy { it.path }
            val cachedPaths =
                indexedFiles
                    .filter { indexedFile ->
                        val record = localByPath[indexedFile.path] ?: return@filter false
                        indexedFile.size != null &&
                            record.outcome == FileVerificationOutcome.VERIFIED &&
                            record.expectedChecksumSha256 == indexedFile.checksumSha256 &&
                            record.actualChecksumSha256 == indexedFile.checksumSha256 &&
                            record.expectedSize == indexedFile.size &&
                            record.actualSize == indexedFile.size &&
                            record.startedAtMillis in (now - cacheLifetimeMillis)..now
                    }.map { it.path }
                    .toSet()

            val priorityComparator = historyComparator(actor, localHistory, sharedHistory)
            val fullOrderedFiles = indexedFiles.sortedWith(priorityComparator)
            val continueOrderedFiles =
                fullOrderedFiles.filterNot { it.path in cachedPaths } +
                    indexedFiles.filter { it.path in cachedPaths }

            emit(
                Loadable.Loaded(
                    PreparationResult(
                        continueOrderedFiles,
                        fullOrderedFiles,
                        cachedPaths,
                        hasLocalHistory,
                        actor,
                        repositoryRegistrationKey,
                        localRecords,
                        warnings,
                    ),
                ),
            )
        }.catch { e -> emit(Loadable.Failed(e)) }

    class PreparationResult internal constructor(
        private val continueOrderedFiles: List<RepoIndex.File>,
        private val fullOrderedFiles: List<RepoIndex.File>,
        private val cachedPaths: Set<String>,
        val hasLocalHistory: Boolean,
        private val actor: ActorReference,
        private val repositoryRegistrationKey: String,
        private val localRecords: LocalFileVerificationRecords,
        val warnings: List<String>,
    ) {
        val filesToVerify: List<String> = continueOrderedFiles.map { it.path }
        val continueChecksumCount: Int = continueOrderedFiles.count { it.path !in cachedPaths }
        val fullChecksumCount: Int = fullOrderedFiles.size

        suspend fun execute(
            repo: Repo,
            out: PrintWriter? = null,
            performanceTracker: RepoPerformanceTracker = RepoPerformanceTracker.DefaultImpl(),
            vararg progressTrackers: VerifyProgressTracker,
        ) = execute(repo, VerificationMode.CONTINUE, out, performanceTracker, *progressTrackers)

        suspend fun execute(
            repo: Repo,
            mode: VerificationMode,
            out: PrintWriter? = null,
            performanceTracker: RepoPerformanceTracker = RepoPerformanceTracker.DefaultImpl(),
            vararg progressTrackers: VerifyProgressTracker,
        ) {
            val localRepo = repo as? LocalRepo ?: throw RuntimeException("not local repo")
            val filesToExecute = if (mode == VerificationMode.FULL) fullOrderedFiles else continueOrderedFiles

            try {
                filesToExecute.forEach { indexedFile ->
                    val file = indexedFile.path
                    val cached = mode == VerificationMode.CONTINUE && file in cachedPaths
                    val startedAtMillis = System.currentTimeMillis()
                    val startNanos = System.nanoTime()
                    var actualChecksum: String? = null
                    var actualSize: Long? = null
                    var cachedChecksumReused = false
                    var outcome: FileVerificationOutcome

                    try {
                        val exists = localRepo.verifyFileExists(file)
                        if (!exists) {
                            outcome = FileVerificationOutcome.MISSING
                        } else {
                            if (cached) {
                                actualSize =
                                    try {
                                        localRepo.getFileSize(file)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Throwable) {
                                        null
                                    }
                                if (actualSize == indexedFile.size) {
                                    cachedChecksumReused = true
                                    outcome = FileVerificationOutcome.VERIFIED
                                } else {
                                    actualChecksum = localRepo.computeFileChecksum(file, performanceTracker)
                                    outcome = determineOutcome(indexedFile, actualChecksum, actualSize)
                                }
                            } else {
                                actualChecksum = localRepo.computeFileChecksum(file, performanceTracker)
                                actualSize =
                                    try {
                                        localRepo.getFileSize(file)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Throwable) {
                                        null
                                    }
                                outcome = determineOutcome(indexedFile, actualChecksum, actualSize)
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        out?.println("unable to verify $file: ${e.message}")
                        println("ERROR: unable to verify $file: $e")
                        e.printStackTrace()
                        outcome = FileVerificationOutcome.UNABLE_TO_VERIFY
                    }

                    val record =
                        FileVerificationRecord(
                            actor = actor,
                            path = file,
                            outcome = outcome,
                            expectedChecksumSha256 = indexedFile.checksumSha256,
                            actualChecksumSha256 = actualChecksum,
                            expectedSize = indexedFile.size,
                            actualSize = actualSize,
                            startedAtMillis = startedAtMillis,
                            durationMillis = (System.nanoTime() - startNanos) / 1_000_000,
                        )

                    if (!cachedChecksumReused) {
                        persistResult(repo, record, out, progressTrackers)
                    }
                    progressTrackers.forEach {
                        it.onFileVerificationResult(record, cachedChecksumReused)
                    }
                }
            } finally {
                performanceTracker.dump(out)
            }
        }

        private suspend fun persistResult(
            repo: Repo,
            record: FileVerificationRecord,
            out: PrintWriter?,
            progressTrackers: Array<out VerifyProgressTracker>,
        ) {
            try {
                localRecords.upsert(repositoryRegistrationKey, record)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                out?.println("failed to preserve local verification result for ${record.path}: ${e.message}")
                println("ERROR: failed to preserve local verification result for ${record.path}: $e")
                e.printStackTrace()
                progressTrackers.forEach { it.onFilePersistenceFailure(record.path, "local", e) }
            }

            try {
                repo.repositoryFileVerificationRecords?.upsert(record)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                out?.println("failed to preserve repository verification result for ${record.path}: ${e.message}")
                println("ERROR: failed to preserve repository verification result for ${record.path}: $e")
                e.printStackTrace()
                progressTrackers.forEach { it.onFilePersistenceFailure(record.path, "repository", e) }
            }
        }
    }

    private companion object {
        const val cacheLifetimeMillis = 24 * 60 * 60 * 1000L
    }
}

private fun determineOutcome(
    indexedFile: RepoIndex.File,
    actualChecksum: String,
    actualSize: Long?,
): FileVerificationOutcome =
    when {
        actualChecksum != indexedFile.checksumSha256 -> FileVerificationOutcome.CHECKSUM_MISMATCH
        indexedFile.size != null && actualSize == null -> FileVerificationOutcome.UNABLE_TO_VERIFY
        indexedFile.size != null && actualSize != indexedFile.size -> FileVerificationOutcome.SIZE_MISMATCH
        else -> FileVerificationOutcome.VERIFIED
    }

private fun historyComparator(
    actor: ActorReference,
    localHistory: List<FileVerificationRecord>,
    sharedHistory: List<FileVerificationRecord>,
): Comparator<RepoIndex.File> {
    val localTimes = localHistory.groupBy { it.path }.mapValues { (_, records) -> records.maxOfOrNull { it.startedAtMillis } }
    val sharedTimes =
        sharedHistory.groupBy { it.path }.mapValues { (_, records) ->
            records.filter { it.actor != actor }.maxOfOrNull { it.startedAtMillis }
        }

    fun priority(path: String): Long? {
        val local = localTimes[path]
        val shared = sharedTimes[path]
        return when {
            local != null && shared != null -> ((local.toDouble() + shared.toDouble()) / 2).toLong()
            local != null -> local
            else -> shared
        }
    }

    return compareBy<RepoIndex.File> { priority(it.path) != null }
        .thenBy { priority(it.path) ?: Long.MIN_VALUE }
        .thenBy { it.path }
}
