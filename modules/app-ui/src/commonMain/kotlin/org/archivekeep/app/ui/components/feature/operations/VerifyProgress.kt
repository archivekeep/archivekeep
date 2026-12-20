package org.archivekeep.app.ui.components.feature.operations

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import org.archivekeep.app.core.procedures.verify.VerifySupervisor
import org.archivekeep.app.ui.components.designsystem.dialog.LabelText
import org.archivekeep.app.ui.components.designsystem.progress.ProgressRow
import org.archivekeep.app.ui.components.designsystem.progress.ProgressRowList
import org.archivekeep.app.ui.utils.filesAutoPluralTranslated
import org.archivekeep.ui.resources.Res
import org.archivekeep.ui.resources.dialog_verify_deeply_verified
import org.archivekeep.ui.resources.dialog_verify_not_yet_checked
import org.archivekeep.ui.resources.dialog_verify_quick_checked
import org.archivekeep.ui.resources.dialog_verify_title
import org.archivekeep.ui.resources.dialog_verify_verified
import org.jetbrains.compose.resources.stringResource

@Composable
fun VerifyProgress(jobState: VerifySupervisor.JobState) {
    LabelText(stringResource(Res.string.dialog_verify_title))

    ProgressRowList {
        val progress = jobState.verifyProgress
        val filesToVerify = progress.filesToVerify
        if (filesToVerify.isNotEmpty()) {
            val totalFiles = filesAutoPluralTranslated(filesToVerify)
            val deeplyVerifiedFiles = progress.deeplyVerifiedFiles
            val quickCheckedFiles = progress.quickCheckedFiles
            val verifiedFiles = progress.verifiedFiles
            ProgressRow(
                progress = { verifiedFiles.size / filesToVerify.size.toFloat() },
                stringResource(
                    Res.string.dialog_verify_verified,
                    filesAutoPluralTranslated(verifiedFiles.size),
                    totalFiles,
                ),
                subList = {
                    ProgressRow(
                        progress = { deeplyVerifiedFiles.size / filesToVerify.size.toFloat() },
                        stringResource(
                            Res.string.dialog_verify_deeply_verified,
                            filesAutoPluralTranslated(deeplyVerifiedFiles.size),
                            totalFiles,
                        ),
                    )
                    ProgressRow(
                        progress = { quickCheckedFiles.size / filesToVerify.size.toFloat() },
                        stringResource(
                            Res.string.dialog_verify_quick_checked,
                            filesAutoPluralTranslated(quickCheckedFiles.size),
                            totalFiles,
                        ),
                    )
                },
            )
            if (progress.uncheckedFiles.isNotEmpty()) {
                Text(
                    stringResource(
                        Res.string.dialog_verify_not_yet_checked,
                        filesAutoPluralTranslated(progress.uncheckedFiles.size),
                        totalFiles,
                    ),
                )
            }
        }
    }
}
