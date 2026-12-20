package org.archivekeep.app.core.procedures.verify

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import org.archivekeep.app.core.procedures.utils.BaseJobState
import org.archivekeep.app.core.procedures.utils.JobWrapper
import org.archivekeep.files.performance.RepoPerformanceTracker
import org.archivekeep.files.procedures.verify.VerificationMode
import org.archivekeep.files.procedures.verify.VerifyContentsProcedure
import org.archivekeep.files.procedures.verify.VerifyProgress
import org.archivekeep.utils.loading.Loadable
import org.archivekeep.utils.procedures.ProcedureExecutionState

interface VerifySupervisor {
    val currentJobFlow: StateFlow<JobWrapper<JobState>?>

    fun prepare(): Flow<Loadable<Preparation>>

    fun invalidatePreparation()

    suspend fun deleteVerificationCache(): VerificationCacheDeletionResult

    sealed interface State

    data class JobState(
        val verifyProgress: VerifyProgress,
        override val progressLog: StateFlow<List<String>>,
        override val executionState: ProcedureExecutionState,
        override val performanceTracker: RepoPerformanceTracker,
    ) : State,
        BaseJobState

    data class Preparation(
        val result: VerifyContentsProcedure.PreparationResult,
        val launch: (VerificationMode) -> Unit,
    ) : State

    data class VerificationCacheDeletionResult(
        val localRecordsDeleted: Boolean,
        val repositoryRecordsDeleted: Boolean?,
        val verificationWasRunning: Boolean = false,
    )
}
