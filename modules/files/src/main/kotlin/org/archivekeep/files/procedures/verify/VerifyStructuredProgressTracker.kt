package org.archivekeep.files.procedures.verify

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.archivekeep.files.api.repository.FileVerificationOutcome
import org.archivekeep.files.api.repository.FileVerificationRecord

class VerifyStructuredProgressTracker(
    filesToVerify: Set<String>,
    private val mode: VerificationMode = VerificationMode.CONTINUE,
) : VerifyProgressTracker {
    private val verifyProgressMutableFlow =
        MutableStateFlow(
            VerifyProgress(
                filesToVerify = filesToVerify,
                deeplyVerifiedFiles = emptySet(),
                quickCheckedFiles = emptySet(),
                failedFiles = emptyMap(),
                finished = false,
                mode = mode,
            ),
        )

    val verifyProgressFlow = verifyProgressMutableFlow.asStateFlow()

    override fun onFileVerified(verifiedFile: String) {
        verifyProgressMutableFlow.update {
            it.copy(
                deeplyVerifiedFiles = it.deeplyVerifiedFiles + verifiedFile,
                quickCheckedFiles = it.quickCheckedFiles - verifiedFile,
                failedFiles = it.failedFiles - verifiedFile,
            )
        }
    }

    override fun onFileVerificationResult(
        record: FileVerificationRecord,
        cachedChecksumReused: Boolean,
    ) {
        if (record.outcome != FileVerificationOutcome.VERIFIED) {
            super<VerifyProgressTracker>.onFileVerificationResult(record, cachedChecksumReused)
            return
        }

        verifyProgressMutableFlow.update {
            if (cachedChecksumReused) {
                it.copy(
                    deeplyVerifiedFiles = it.deeplyVerifiedFiles - record.path,
                    quickCheckedFiles = it.quickCheckedFiles + record.path,
                    failedFiles = it.failedFiles - record.path,
                )
            } else {
                it.copy(
                    deeplyVerifiedFiles = it.deeplyVerifiedFiles + record.path,
                    quickCheckedFiles = it.quickCheckedFiles - record.path,
                    failedFiles = it.failedFiles - record.path,
                )
            }
        }
    }

    override fun onFileVerificationFailed(
        failedFile: String,
        reason: String,
    ) {
        verifyProgressMutableFlow.update {
            it.copy(
                deeplyVerifiedFiles = it.deeplyVerifiedFiles - failedFile,
                quickCheckedFiles = it.quickCheckedFiles - failedFile,
                failedFiles = it.failedFiles + mapOf(failedFile to reason),
            )
        }
    }

    fun finish(executionSucceeded: Boolean) {
        verifyProgressMutableFlow.update {
            it.copy(finished = true, executionSucceeded = executionSucceeded)
        }
    }

    override fun onFilePersistenceFailure(
        file: String,
        store: String,
        cause: Throwable,
    ) {
        verifyProgressMutableFlow.update {
            it.copy(persistenceFailedFiles = it.persistenceFailedFiles + file)
        }
    }
}
