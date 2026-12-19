package org.archivekeep.app.ui.views.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import org.archivekeep.app.ui.components.designsystem.layout.views.ViewScrollableContainer
import org.archivekeep.app.ui.components.designsystem.theme.CColors
import org.archivekeep.app.ui.components.feature.DeviceNameSetting
import org.archivekeep.app.ui.components.feature.demo.PresetSettings
import org.archivekeep.app.ui.enableUnfinishedFeatures
import org.archivekeep.app.ui.views.View
import org.archivekeep.ui.resources.Res
import org.archivekeep.ui.resources.settings_title
import org.jetbrains.compose.resources.stringResource

class SettingsView : View<String> {
    @Composable
    override fun produceViewModel(scope: CoroutineScope): String = "TODO"

    @Composable
    override fun render(
        modifier: Modifier,
        vm: String,
    ) {
        Surface(
            modifier = modifier,
            color = CColors.cardsGridBackground,
        ) {
            ViewScrollableContainer {
                Column(
                    modifier = Modifier.padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(Res.string.settings_title), style = MaterialTheme.typography.titleLarge)
                    DeviceNameSetting()
                    if(enableUnfinishedFeatures) {
                        PresetSettings()
                    }
                }
            }
        }
    }
}
