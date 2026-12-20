package org.archivekeep.files.procedures.verify

import org.archivekeep.files.api.repository.FileVerificationOutcome
import org.archivekeep.files.api.repository.FileVerificationRecord

interface VerifyProgressTracker {
    fun onFileVerified(verifiedFile: String)

    fun onFileVerificationFailed(
        failedFile: String,
        reason: String,
    )

    fun onFileVerificationResult(
        record: FileVerificationRecord,
        cachedChecksumReused: Boolean,
    ) {
        if (record.outcome == FileVerificationOutcome.VERIFIED) {
            onFileVerified(record.path)
        } else {
            onFileVerificationFailed(record.path, record.outcome.toReason(record))
        }
    }

    fun onFilePersistenceFailure(
        file: String,
        store: String,
        cause: Throwable,
    ) {}
}

private fun FileVerificationOutcome.toReason(record: FileVerificationRecord): String =
    when (this) {
        FileVerificationOutcome.VERIFIED -> "Verified"
        FileVerificationOutcome.MISSING -> "File not found"
        FileVerificationOutcome.CHECKSUM_MISMATCH -> "Checksum mismatch: expected=${record.expectedChecksumSha256}, actual=${record.actualChecksumSha256}"
        FileVerificationOutcome.SIZE_MISMATCH -> "Size mismatch: expected=${record.expectedSize}, actual=${record.actualSize}"
        FileVerificationOutcome.UNABLE_TO_VERIFY -> "Unable to verify"
    }
