package org.archivekeep.app.ui.components.feature

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.archivekeep.app.core.domain.device.DeviceInformationService
import org.archivekeep.app.ui.components.designsystem.input.TextField
import org.archivekeep.app.ui.domain.wiring.LocalApplicationServices
import org.archivekeep.files.api.repository.DeviceInformation
import org.archivekeep.files.api.repository.normalizeDeviceName
import org.archivekeep.ui.resources.Res
import org.archivekeep.ui.resources.common_cancel
import org.archivekeep.ui.resources.common_change
import org.archivekeep.ui.resources.common_loading_ellipsis
import org.archivekeep.ui.resources.common_save
import org.archivekeep.ui.resources.device_name
import org.archivekeep.ui.resources.device_name_explanation
import org.archivekeep.ui.resources.device_name_invalid
import org.archivekeep.ui.resources.device_name_update_failed
import org.jetbrains.compose.resources.stringResource

@Composable
fun DeviceNameSetting(
    modifier: Modifier = Modifier,
) {
    val service = LocalApplicationServices.current.deviceInformationService
    val profile by service.profile.collectAsState()
    var showEditor by remember { mutableStateOf(false) }

    Surface(
        onClick = { showEditor = true },
        modifier = modifier,
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(8.dp),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(stringResource(Res.string.device_name), style = MaterialTheme.typography.labelMedium)
                Text(profile?.friendlyName ?: stringResource(Res.string.common_loading_ellipsis))
                Text(
                    stringResource(Res.string.device_name_explanation),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(stringResource(Res.string.common_change), style = MaterialTheme.typography.labelLarge)
        }
    }

    if (showEditor) {
        DeviceNameEditorDialog(
            service = service,
            profile = profile,
            onDismiss = { showEditor = false },
        )
    }
}

@Composable
private fun DeviceNameEditorDialog(
    service: DeviceInformationService,
    profile: DeviceInformation?,
    onDismiss: () -> Unit,
) {
    var name by remember(profile?.id, profile?.friendlyName) { mutableStateOf(profile?.friendlyName.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val isValid = runCatching { normalizeDeviceName(name) }.isSuccess

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.device_name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectionContainer {
                    Text(stringResource(Res.string.device_name_explanation))
                }
                TextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(Res.string.device_name)) },
                    singleLine = true,
                    isError = !isValid || error != null,
                )
                error?.let { Text(stringResource(Res.string.device_name_update_failed, it), color = MaterialTheme.colorScheme.error) }
                if (!isValid && error == null) {
                    Text(stringResource(Res.string.device_name_invalid), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = profile != null && isValid && !isSaving,
                onClick = {
                    scope.launch {
                        isSaving = true
                        error = null
                        try {
                            service.updateName(name)
                            onDismiss()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            error = e.message ?: e.toString()
                        } finally {
                            isSaving = false
                        }
                    }
                },
            ) {
                Text(stringResource(Res.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) {
                Text(stringResource(Res.string.common_cancel))
            }
        },
    )
}
