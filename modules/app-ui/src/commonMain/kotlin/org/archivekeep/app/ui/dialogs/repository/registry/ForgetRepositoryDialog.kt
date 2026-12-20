package org.archivekeep.app.ui.dialogs.repository.registry

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import org.archivekeep.app.core.domain.repositories.Repository
import org.archivekeep.app.core.domain.repositories.RepositoryRegistryService
import org.archivekeep.app.core.domain.storages.StorageRepository
import org.archivekeep.app.core.domain.storages.StorageService
import org.archivekeep.app.core.utils.identifiers.RepositoryURI
import org.archivekeep.app.ui.components.feature.dialogs.SimpleActionDialogControlButtons
import org.archivekeep.app.ui.components.feature.dialogs.operations.LaunchableExecutionErrorIfPresent
import org.archivekeep.app.ui.components.designsystem.input.RadioWithText
import org.archivekeep.app.ui.dialogs.repository.AbstractRepositoryDialog
import org.archivekeep.app.ui.domain.wiring.LocalApplicationServices
import org.archivekeep.app.ui.utils.Launchable
import org.archivekeep.app.ui.utils.asTrivialAction
import org.archivekeep.app.ui.utils.collectLoadableFlow
import org.archivekeep.app.ui.utils.simpleLaunchable
import org.archivekeep.ui.resources.Res
import org.archivekeep.ui.resources.common_forget
import org.archivekeep.ui.resources.dialog_forget_repository_data_not_deleted
import org.archivekeep.ui.resources.dialog_forget_repository_message
import org.archivekeep.ui.resources.dialog_forget_repository_delete_verification_history
import org.archivekeep.ui.resources.dialog_forget_repository_keep_verification_history
import org.archivekeep.ui.resources.dialog_forget_repository_title
import org.archivekeep.utils.loading.Loadable
import org.archivekeep.utils.loading.mapToLoadable
import org.jetbrains.compose.resources.stringResource

class ForgetRepositoryDialog(
    uri: RepositoryURI,
) : AbstractRepositoryDialog<ForgetRepositoryDialog.State, ForgetRepositoryDialog.VM>(uri) {
    class VM(
        val scope: CoroutineScope,
        storageService: StorageService,
        val repositoryRegistryService: RepositoryRegistryService,
        val uri: RepositoryURI,
        val _onClose: () -> Unit,
    ) : IVM {
        val storageRepository = storageService.repository(uri)
        val keepVerificationHistory = MutableStateFlow(true)

        val launchable =
            simpleLaunchable(scope) {
                repositoryRegistryService.forgetRepository(uri, keepVerificationHistory.value)
                onClose()
            }

        fun setKeepVerificationHistory(keep: Boolean) {
            keepVerificationHistory.value = keep
        }

        override fun onClose() {
            _onClose()
        }
    }

    data class State(
        val currentRepo: StorageRepository,
        val launchable: Launchable<Unit>,
        val onClose: () -> Unit,
        val keepVerificationHistory: Boolean,
        val onKeepVerificationHistoryChanged: (Boolean) -> Unit,
    ) {
        val action by launchable.asTrivialAction()
    }

    @Composable
    override fun title(state: State) =
        buildAnnotatedString {
            append(stringResource(Res.string.dialog_forget_repository_title))
        }

    @Composable
    override fun rememberVM(
        scope: CoroutineScope,
        repository: Repository,
        onClose: () -> Unit,
    ): VM {
        val storageService = LocalApplicationServices.current.storageService
        val repositoryRegistryService = LocalApplicationServices.current.repositoryRegistryService

        return remember {
            VM(scope, storageService, repositoryRegistryService, uri, onClose)
        }
    }

    @Composable
    override fun rememberState(vm: VM): Loadable<State> =
        remember(vm) {
            combine(vm.storageRepository, vm.keepVerificationHistory) { storageRepository, keepHistory ->
                State(
                    storageRepository,
                    vm.launchable,
                    vm::onClose,
                    keepHistory,
                    vm::setKeepVerificationHistory,
                )
            }
                .mapToLoadable { it }
        }.collectLoadableFlow()

    @Composable
    override fun ColumnScope.renderContent(state: State) {
        Text(
            stringResource(
                Res.string.dialog_forget_repository_message,
                state.currentRepo.repositoryState.displayName,
                state.currentRepo.storage.displayName,
            ),
        )
        Text(
            stringResource(Res.string.dialog_forget_repository_data_not_deleted),
            modifier = Modifier.padding(top = 10.dp),
        )
        RadioWithText(
            selected = state.keepVerificationHistory,
            onClick = { state.onKeepVerificationHistoryChanged(true) },
            text = stringResource(Res.string.dialog_forget_repository_keep_verification_history),
        )
        RadioWithText(
            selected = !state.keepVerificationHistory,
            onClick = { state.onKeepVerificationHistoryChanged(false) },
            text = stringResource(Res.string.dialog_forget_repository_delete_verification_history),
        )
        LaunchableExecutionErrorIfPresent(state.launchable)
    }

    @Composable
    override fun RowScope.renderButtons(state: State) {
        SimpleActionDialogControlButtons(
            stringResource(Res.string.common_forget),
            actionState = state.action,
            onClose = state.onClose,
        )
    }
}
