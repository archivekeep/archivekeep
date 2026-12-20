package org.archivekeep.files.procedures.verify

data class VerifyProgress(
    val filesToVerify: Set<String>,
    val deeplyVerifiedFiles: Set<String>,
    val quickCheckedFiles: Set<String>,
    val failedFiles: Map<String, String>,
    val finished: Boolean,
    val persistenceFailedFiles: Set<String> = emptySet(),
    val mode: VerificationMode = VerificationMode.CONTINUE,
    val executionSucceeded: Boolean = false,
) {
    val verifiedFiles: Set<String>
        get() = deeplyVerifiedFiles + quickCheckedFiles

    val uncheckedFiles: Set<String>
        get() = filesToVerify - verifiedFiles - failedFiles.keys

    val completelyVerified: Boolean
        get() =
            finished &&
                executionSucceeded &&
                mode == VerificationMode.FULL &&
                deeplyVerifiedFiles.containsAll(filesToVerify) &&
                quickCheckedFiles.isEmpty() &&
                failedFiles.isEmpty()
}
