package org.archivekeep.app.ui.dialogs.repository.procedures.verify

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.archivekeep.app.core.domain.repositories.Repository
import org.archivekeep.app.core.domain.repositories.RepositoryInformation
import org.archivekeep.app.core.procedures.verify.VerifySupervisor
import org.archivekeep.app.core.procedures.verify.VerifySupervisorService
import org.archivekeep.files.procedures.verify.VerificationMode
import org.archivekeep.app.core.utils.identifiers.RepositoryURI
import org.archivekeep.app.ui.components.designsystem.dialog.DialogSecondaryButton
import org.archivekeep.app.ui.components.designsystem.dialog.fullWidthDialogWidthModifier
import org.archivekeep.app.ui.components.designsystem.elements.ErrorAlert
import org.archivekeep.app.ui.components.designsystem.elements.InfoAlert
import org.archivekeep.app.ui.components.designsystem.input.RadioWithText
import org.archivekeep.app.ui.components.feature.dialogs.operations.DialogOperationControlButtons
import org.archivekeep.app.ui.components.feature.dialogs.operations.DialogOperationControlState
import org.archivekeep.app.ui.components.feature.dialogs.operations.toDialogOperationControlState
import org.archivekeep.app.ui.components.feature.operations.OperationProgressTabs
import org.archivekeep.app.ui.components.feature.operations.VerifyProgress
import org.archivekeep.app.ui.dialogs.repository.AbstractRepositoryDialog
import org.archivekeep.app.ui.domain.wiring.LocalApplicationServices
import org.archivekeep.app.ui.utils.appendBoldSpan
import org.archivekeep.app.ui.utils.collectAsLoadable
import org.archivekeep.app.ui.utils.filesAutoPluralTranslated
import org.archivekeep.app.ui.utils.stickToFirstNotNull
import org.archivekeep.ui.resources.Res
import org.archivekeep.ui.resources.common_cancel
import org.archivekeep.ui.resources.common_delete
import org.archivekeep.ui.resources.dialog_verify_completely_verified
import org.archivekeep.ui.resources.dialog_verify_delete_cache
import org.archivekeep.ui.resources.dialog_verify_delete_cache_blocked
import org.archivekeep.ui.resources.dialog_verify_delete_cache_cleared
import org.archivekeep.ui.resources.dialog_verify_delete_cache_confirmation
import org.archivekeep.ui.resources.dialog_verify_delete_cache_deleting
import org.archivekeep.ui.resources.dialog_verify_delete_cache_failed
import org.archivekeep.ui.resources.dialog_verify_delete_cache_result
import org.archivekeep.ui.resources.dialog_verify_delete_cache_title
import org.archivekeep.ui.resources.dialog_verify_delete_cache_unavailable
import org.archivekeep.ui.resources.dialog_verify_estimated_checksum_reads
import org.archivekeep.ui.resources.dialog_verify_failed
import org.archivekeep.ui.resources.dialog_verify_mode_continue
import org.archivekeep.ui.resources.dialog_verify_mode_continue_unavailable
import org.archivekeep.ui.resources.dialog_verify_mode_full
import org.archivekeep.ui.resources.dialog_verify_mode_limitations
import org.archivekeep.ui.resources.dialog_verify_preservation_warning
import org.archivekeep.ui.resources.dialog_verify_title
import org.archivekeep.ui.resources.procedure_execute_verify
import org.archivekeep.utils.loading.Loadable
import org.archivekeep.utils.loading.mapToLoadable
import org.archivekeep.utils.loading.waitLoadedValue
import org.jetbrains.compose.resources.stringResource

class VerifyContentsDialog(
    repositoryURI: RepositoryURI,
) : AbstractRepositoryDialog<VerifyContentsDialog.State, VerifyContentsDialog.VM>(repositoryURI) {
    data class State(
        val archiveName: String,
        val operationState: VerifySupervisor.State,
        val selectedMode: VerificationMode,
        val showCacheDeleteConfirmation: Boolean,
        val cacheDeletionInProgress: Boolean,
        val cacheDeletionResult: VerifySupervisor.VerificationCacheDeletionResult?,
        val onModeSelected: (VerificationMode) -> Unit,
        val onRequestCacheDelete: () -> Unit,
        val onConfirmCacheDelete: () -> Unit,
        val onCancelCacheDelete: () -> Unit,
        val onCancel: () -> Unit,
        val onClose: () -> Unit,
    ) {
        val controlState: DialogOperationControlState =
            when (val opState = operationState) {
                is VerifySupervisor.JobState -> {
                    opState.executionState.toDialogOperationControlState(
                        onCancel = onCancel,
                        onHide = onClose,
                        onClose = onClose,
                    )
                }

                is VerifySupervisor.Preparation -> {
                    DialogOperationControlState.NotRunning(
                        onLaunch = {
                            opState.launch(
                                if (opState.result.hasLocalHistory) selectedMode else VerificationMode.FULL,
                            )
                        },
                        onClose = onClose,
                        canLaunch = !cacheDeletionInProgress,
                    )
                }
            }
}

    override fun dialogWidthModifier(state: State) = fullWidthDialogWidthModifier

    @Composable
    override fun title(state: State) =
        buildAnnotatedString {
            appendBoldSpan(state.archiveName)
            append(" - ")
            append(stringResource(Res.string.dialog_verify_title))
        }

    inner class VM(
        val scope: CoroutineScope,
        val repository: SharedFlow<RepositoryInformation>,
        val verifySupervisorService: VerifySupervisorService,
        val _onClose: () -> Unit,
    ) : IVM {
        val selectedMode = MutableStateFlow(VerificationMode.CONTINUE)
        val showCacheDeleteConfirmation = MutableStateFlow(false)
        val cacheDeletionInProgress = MutableStateFlow(false)
        val cacheDeletionResult = MutableStateFlow<VerifySupervisor.VerificationCacheDeletionResult?>(null)
        private val preparationRefresh = MutableStateFlow(0)
        val operation = verifySupervisorService.getVerifyOperation(uri)

        @OptIn(ExperimentalCoroutinesApi::class)
        val operationStateFlow =
            combine(operation.currentJobFlow.stickToFirstNotNull(), preparationRefresh) { job, _ -> job }
                .flatMapLatest { job ->
                    job?.state?.mapToLoadable() ?: operation.prepare()
                }
                .onEach { loadable ->
                    val preparation =
                        (loadable as? Loadable.Loaded<*>)?.value as? VerifySupervisor.Preparation
                    if (preparation != null) {
                        if (!preparation.result.hasLocalHistory) {
                            selectedMode.value = VerificationMode.FULL
                        }
                        if (cacheDeletionInProgress.value) {
                            cacheDeletionInProgress.value = false
                        }
                    }
                }

        fun requestCacheDelete() {
            showCacheDeleteConfirmation.value = true
        }

        fun cancelCacheDelete() {
            showCacheDeleteConfirmation.value = false
        }

        fun confirmCacheDelete() {
            showCacheDeleteConfirmation.value = false
            cacheDeletionResult.value = null
            cacheDeletionInProgress.value = true
            operation.invalidatePreparation()
            scope.launch {
                try {
                    cacheDeletionResult.value = operation.deleteVerificationCache()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    println("ERROR: could not delete verification history for $uri: $e")
                    e.printStackTrace()
                    cacheDeletionResult.value =
                        VerifySupervisor.VerificationCacheDeletionResult(
                            localRecordsDeleted = false,
                            repositoryRecordsDeleted = false,
                        )
                } finally {
                    preparationRefresh.update { it + 1 }
                }
            }
        }

        override fun onClose() {
            _onClose()
        }
    }

    @Composable
    override fun rememberVM(
        scope: CoroutineScope,
        repository: Repository,
        onClose: () -> Unit,
    ): VM {
        val verifySupervisorService = LocalApplicationServices.current.verifySupervisorService

        return remember {
            VM(
                scope,
                repository.informationFlow,
                verifySupervisorService,
                _onClose = onClose,
            )
        }
    }

    @Composable
    override fun rememberState(vm: VM): Loadable<State> =
        remember(vm) {
            combine(
                combine(vm.repository, vm.operationStateFlow.waitLoadedValue(), vm.selectedMode) { repository, operationState, selectedMode ->
                    Triple(repository, operationState, selectedMode)
                },
                combine(vm.showCacheDeleteConfirmation, vm.cacheDeletionInProgress, vm.cacheDeletionResult) { showConfirmation, deletionInProgress, deletionResult ->
                    Triple(showConfirmation, deletionInProgress, deletionResult)
                },
            ) { (repository, operationState, selectedMode), (showConfirmation, deletionInProgress, deletionResult) ->
                State(
                    archiveName = repository.displayName,
                    operationState = operationState,
                    selectedMode = selectedMode,
                    showCacheDeleteConfirmation = showConfirmation,
                    cacheDeletionInProgress = deletionInProgress,
                    cacheDeletionResult = deletionResult,
                    onModeSelected = { mode ->
                        if (!deletionInProgress &&
                            (mode == VerificationMode.FULL ||
                                (operationState is VerifySupervisor.Preparation && operationState.result.hasLocalHistory))
                        ) {
                            vm.selectedMode.value = mode
                        }
                    },
                    onRequestCacheDelete = vm::requestCacheDelete,
                    onConfirmCacheDelete = vm::confirmCacheDelete,
                    onCancelCacheDelete = vm::cancelCacheDelete,
                    onCancel = { vm.operation.currentJobFlow.value?.cancel() },
                    onClose = vm::onClose,
                )
            }
        }.collectAsLoadable()

    @Composable
    override fun ColumnScope.renderContent(state: State) {
        when (val operationState = state.operationState) {
            is VerifySupervisor.Preparation -> {
                val preparationState = operationState.result
                val selectedMode =
                    if (preparationState.hasLocalHistory) state.selectedMode else VerificationMode.FULL
                Text(
                    stringResource(
                        Res.string.dialog_verify_estimated_checksum_reads,
                        if (selectedMode == VerificationMode.CONTINUE) {
                            preparationState.continueChecksumCount
                        } else {
                            preparationState.fullChecksumCount
                        },
                    ),
                )
                RadioWithText(
                    selected = selectedMode == VerificationMode.CONTINUE,
                    enabled = preparationState.hasLocalHistory && !state.cacheDeletionInProgress,
                    onClick = { state.onModeSelected(VerificationMode.CONTINUE) },
                    text =
                        if (preparationState.hasLocalHistory) {
                            stringResource(Res.string.dialog_verify_mode_continue, preparationState.continueChecksumCount)
                        } else {
                            stringResource(Res.string.dialog_verify_mode_continue_unavailable)
                        },
                )
                RadioWithText(
                    selected = selectedMode == VerificationMode.FULL,
                    enabled = !state.cacheDeletionInProgress,
                    onClick = { state.onModeSelected(VerificationMode.FULL) },
                    text = stringResource(Res.string.dialog_verify_mode_full, preparationState.fullChecksumCount),
                )
                if (preparationState.hasLocalHistory) {
                    Spacer(modifier = Modifier.height(8.dp))
                    InfoAlert {
                        Text(stringResource(Res.string.dialog_verify_mode_limitations))
                        Spacer(modifier = Modifier.height(8.dp))
                        Row {
                            DialogSecondaryButton(
                                stringResource(
                                    if (state.cacheDeletionInProgress) {
                                        Res.string.dialog_verify_delete_cache_deleting
                                    } else {
                                        Res.string.dialog_verify_delete_cache
                                    },
                                ),
                                enabled = !state.cacheDeletionInProgress,
                                onClick = state.onRequestCacheDelete,
                            )
                        }
                    }
                }
                if (preparationState.warnings.isNotEmpty()) {
                    InfoAlert {
                        Text(preparationState.warnings.joinToString("\n"))
                    }
                }
                if (state.cacheDeletionInProgress) {
                    InfoAlert {
                        Text(stringResource(Res.string.dialog_verify_delete_cache_deleting))
                    }
                }
            }

            is VerifySupervisor.JobState -> {
                OperationProgressTabs(::VerifyProgress, operationState)
                if (operationState.verifyProgress.failedFiles.isNotEmpty()) {
                    ErrorAlert {
                        Text(
                            stringResource(
                                Res.string.dialog_verify_failed,
                                filesAutoPluralTranslated(operationState.verifyProgress.failedFiles.size),
                                filesAutoPluralTranslated(operationState.verifyProgress.filesToVerify),
                            ),
                        )
                    }
                }
                if (operationState.verifyProgress.completelyVerified) {
                    InfoAlert {
                        Text(stringResource(Res.string.dialog_verify_completely_verified))
                    }
                }
                if (operationState.verifyProgress.persistenceFailedFiles.isNotEmpty()) {
                    InfoAlert {
                        Text(
                            stringResource(
                                Res.string.dialog_verify_preservation_warning,
                                operationState.verifyProgress.persistenceFailedFiles.size,
                            ),
                        )
                    }
                }
            }
        }

        state.cacheDeletionResult?.let { result ->
            val resultText =
                if (result.verificationWasRunning) {
                    stringResource(Res.string.dialog_verify_delete_cache_blocked)
                } else {
                    stringResource(
                        Res.string.dialog_verify_delete_cache_result,
                        stringResource(
                            if (result.localRecordsDeleted) {
                                Res.string.dialog_verify_delete_cache_cleared
                            } else {
                                Res.string.dialog_verify_delete_cache_failed
                            },
                        ),
                        stringResource(
                            when (result.repositoryRecordsDeleted) {
                                true -> Res.string.dialog_verify_delete_cache_cleared
                                false -> Res.string.dialog_verify_delete_cache_failed
                                null -> Res.string.dialog_verify_delete_cache_unavailable
                            },
                        ),
                    )
                }
            InfoAlert { Text(resultText) }
        }

        if (state.showCacheDeleteConfirmation) {
            AlertDialog(
                onDismissRequest = state.onCancelCacheDelete,
                title = { Text(stringResource(Res.string.dialog_verify_delete_cache_title)) },
                text = { Text(stringResource(Res.string.dialog_verify_delete_cache_confirmation)) },
                confirmButton = {
                    TextButton(onClick = state.onConfirmCacheDelete) {
                        Text(stringResource(Res.string.common_delete))
                    }
                },
                dismissButton = {
                    TextButton(onClick = state.onCancelCacheDelete) {
                        Text(stringResource(Res.string.common_cancel))
                    }
                },
            )
        }
    }

    @Composable
    override fun RowScope.renderButtons(state: State) {
        DialogOperationControlButtons(
            state.controlState,
            launchText = stringResource(Res.string.procedure_execute_verify),
        )
    }
}
