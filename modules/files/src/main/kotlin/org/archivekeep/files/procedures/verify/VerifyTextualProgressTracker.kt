package org.archivekeep.files.procedures.verify

import org.archivekeep.files.api.repository.FileVerificationOutcome
import org.archivekeep.files.api.repository.FileVerificationRecord
import java.io.PrintWriter
import java.nio.file.Path

class VerifyTextualProgressTracker(
    val out: PrintWriter,
    val fromArchiveToRelativePath: (path: String) -> Path = { Path.of(it) },
) : VerifyProgressTracker {
    override fun onFileVerified(verifiedFile: String) {
        out.println("deeply verified: ${fromArchiveToRelativePath(verifiedFile)}")
    }

    override fun onFileVerificationResult(
        record: FileVerificationRecord,
        cachedChecksumReused: Boolean,
    ) {
        if (record.outcome == FileVerificationOutcome.VERIFIED && cachedChecksumReused) {
            out.println("quick checked: ${fromArchiveToRelativePath(record.path)}")
        } else {
            super<VerifyProgressTracker>.onFileVerificationResult(record, cachedChecksumReused)
        }
    }

    override fun onFileVerificationFailed(
        failedFile: String,
        reason: String,
    ) {
        out.println("verification failed: ${fromArchiveToRelativePath(failedFile)} - $reason")
    }
}
