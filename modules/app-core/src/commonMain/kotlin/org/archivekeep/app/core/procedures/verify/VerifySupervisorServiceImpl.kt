package org.archivekeep.app.core.procedures.verify

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.archivekeep.app.core.domain.CoreApplicationServiceScope
import org.archivekeep.app.core.domain.device.DeviceInformationService
import org.archivekeep.app.core.domain.repositories.RepositoryService
import org.archivekeep.app.core.procedures.utils.JobWrapper
import org.archivekeep.app.core.utils.AbstractJobGuardRunnable
import org.archivekeep.app.core.utils.UniqueJobGuard
import org.archivekeep.app.core.utils.generics.SyncFlowTextLinesWriter
import org.archivekeep.app.core.utils.generics.singleInstanceWeakValueMap
import org.archivekeep.app.core.utils.identifiers.RepositoryURI
import org.archivekeep.files.api.repository.ActorReference
import org.archivekeep.files.api.repository.LocalFileVerificationRecords
import org.archivekeep.files.api.repository.Repo
import org.archivekeep.files.performance.RepoPerformanceTracker
import org.archivekeep.files.procedures.verify.VerificationMode
import org.archivekeep.files.procedures.verify.VerifyContentsProcedure
import org.archivekeep.files.procedures.verify.VerifyStructuredProgressTracker
import org.archivekeep.files.procedures.verify.VerifyTextualProgressTracker
import org.archivekeep.utils.loading.Loadable
import org.archivekeep.utils.loading.flatMapLoadableFlow
import org.archivekeep.utils.loading.optional.OptionalLoadable
import org.archivekeep.utils.procedures.AbstractProcedureJob
import org.archivekeep.utils.procedures.ProcedureExecutionContext
import org.archivekeep.utils.procedures.ProcedureExecutionState
import java.io.PrintWriter

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(CoreApplicationServiceScope::class)
class VerifySupervisorServiceImpl(
    val scope: CoroutineScope,
    val repositoryService: RepositoryService,
    val localFileVerificationRecords: LocalFileVerificationRecords,
    val deviceInformationService: DeviceInformationService,
) : VerifySupervisorService {
    private val operations = singleInstanceWeakValueMap(::VerifySupervisorImpl)

    val jobGuards = UniqueJobGuard<RepositoryURI, JobImpl>()

    override fun getVerifyOperation(repositoryURI: RepositoryURI): VerifySupervisor = operations[repositoryURI]

    inner class VerifySupervisorImpl(
        val repositoryURI: RepositoryURI,
    ) : VerifySupervisor {
        override val currentJobFlow: StateFlow<JobImpl?> = jobGuards.stateHoldersWeakReference[repositoryURI].asStateFlow()
        private val operationMutex = Mutex()
        private val preparationGeneration = MutableStateFlow(0L)

        override fun invalidatePreparation() {
            preparationGeneration.update { it + 1 }
        }

        override suspend fun deleteVerificationCache(): VerifySupervisor.VerificationCacheDeletionResult =
            operationMutex.withLock {
                if (currentJobFlow.value != null) {
                    return@withLock VerifySupervisor.VerificationCacheDeletionResult(
                        localRecordsDeleted = false,
                        repositoryRecordsDeleted = false,
                        verificationWasRunning = true,
                    )
                }

                invalidatePreparation()

                val localDeleted =
                    try {
                        localFileVerificationRecords.deleteRepository(repositoryURI.toString())
                        true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        println("ERROR: could not delete local verification history for $repositoryURI: $e")
                        e.printStackTrace()
                        false
                    }

                val currentDevice = deviceInformationService.profile.value
                val repositoryAccess =
                    (repositoryService.getRepository(repositoryURI).optionalAccessorFlow.value as? OptionalLoadable.LoadedAvailable<*>)
                        ?.value as? Repo
                val repositoryRecords = repositoryAccess?.repositoryFileVerificationRecords
                val repositoryDeleted =
                    if (currentDevice == null || repositoryRecords == null) {
                        if (currentDevice == null) {
                            println("ERROR: could not delete shared verification history for $repositoryURI: device identity is unavailable")
                        } else if (repositoryAccess == null) {
                            println("ERROR: could not delete shared verification history for $repositoryURI: repository is unavailable")
                        }
                        null
                    } else {
                        try {
                            repositoryRecords.deleteActor(ActorReference.device(currentDevice.id))
                            true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            println("ERROR: could not delete shared verification history for $repositoryURI: $e")
                            e.printStackTrace()
                            false
                        }
                    }

                VerifySupervisor.VerificationCacheDeletionResult(localDeleted, repositoryDeleted)
            }

        @OptIn(ExperimentalCoroutinesApi::class)
        override fun prepare(): Flow<Loadable<VerifySupervisor.Preparation>> {
            val generation = preparationGeneration.value
            return repositoryService
                .getRepository(repositoryURI)
                .accessorFlow
                .flatMapLoadableFlow { repositoryAccess ->
                    flow {
                        emit(Loadable.Loading)
                        val device = deviceInformationService.profile.filterNotNull().first()
                        emitAll(
                            repositoryAccess.indexFlow
                                .flatMapLoadableFlow {
                                    VerifyContentsProcedure()
                                        .prepare(
                                            repositoryAccess,
                                            repositoryURI.toString(),
                                            ActorReference.device(device.id),
                                            localFileVerificationRecords,
                                        ).map {
                                            when (it) {
                                                is Loadable.Failed -> Loadable.Failed(it.throwable)
                                                is Loadable.Loaded ->
                                                    Loadable.Loaded(
                                                        run {
                                                            VerifySupervisor.Preparation(
                                                                it.value,
                                                                launch = { mode ->
                                                                    scope.launch {
                                                                        operationMutex.withLock {
                                                                            if (preparationGeneration.value == generation && currentJobFlow.value == null) {
                                                                                val job = JobImpl(repositoryAccess, it.value, mode)
                                                                                jobGuards.launch(scope, Dispatchers.IO, repositoryURI, job)
                                                                            }
                                                                        }
                                                                    }
                                                                },
                                                            )
                                                        },
                                                    )

                                                Loadable.Loading -> Loadable.Loading
                                            }
                                        }
                                }.flowOn(Dispatchers.IO),
                        )
                    }.flowOn(Dispatchers.IO)
                }
        }
    }

    inner class JobImpl(
        private val repositoryAccess: Repo,
        val preparationResult: VerifyContentsProcedure.PreparationResult,
        private val mode: VerificationMode,
    ) : AbstractJobGuardRunnable(),
        JobWrapper<VerifySupervisor.JobState> {
        private val executionLog = SyncFlowTextLinesWriter()
        private val writer = VerifyTextualProgressTracker(PrintWriter(executionLog.writer, true))
        private val performanceTracker = RepoPerformanceTracker.DefaultImpl()

        private val filesToVerify = preparationResult.filesToVerify.toSet()

        private val verifyProgressTracker = VerifyStructuredProgressTracker(filesToVerify, mode)

        val job =
            object : AbstractProcedureJob() {
                override suspend fun execute(context: ProcedureExecutionContext) {
                    preparationResult.execute(
                        repositoryAccess,
                        mode,
                        writer.out,
                        performanceTracker,
                        writer,
                        verifyProgressTracker,
                    )
                }
            }

        override val state: Flow<VerifySupervisor.JobState> =
            combine(
                verifyProgressTracker.verifyProgressFlow,
                job.executionState,
            ) { verifyProgress, jobState ->
                VerifySupervisor.JobState(
                    verifyProgress,
                    executionLog.lines,
                    jobState,
                    performanceTracker,
                )
            }

        override suspend fun execute() {
            try {
                job.run()
            } finally {
                val executionState = job.executionState.value
                verifyProgressTracker.finish(
                    executionSucceeded =
                        executionState is ProcedureExecutionState.Finished && executionState.success,
                )
                performanceTracker.dump(executionLog.writer)
            }
        }
    }
}
