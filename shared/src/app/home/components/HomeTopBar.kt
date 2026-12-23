package app.home.components

import app.uicomponents.LocalWindowControls
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.runtime.Composable
import SyncplayMobile.shared.KiteBuildConfig
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.LocalGlobalViewmodel
import app.Screen
import app.home.HomeViewmodel
import app.i18n.strings
import androidx.compose.ui.draw.clip
import app.theme.Radius
import app.theme.Space
import app.theme.Type
import app.theme.palette
import app.uicomponents.controls.controlStates
import app.theme.ThemeMenu
import org.jetbrains.compose.resources.painterResource
import syncplaymobile.shared.generated.resources.Res
import syncplaymobile.shared.generated.resources.infinite_logo
import app.uicomponents.controls.GlyphButton
import app.uicomponents.controls.Rule
import app.uicomponents.controls.SettingsGlyph
import app.uicomponents.controls.Text
import app.utils.appName

/**
 * The home screen's top bar: the logo and wordmark on the left, the theme and settings buttons on
 * the right, and a thin line under it.
 */
@Composable
fun HomeTopBar(viewmodel: HomeViewmodel, onTips: () -> Unit = {}) {
    val aboutOpen = remember { mutableStateOf(false) }
    val globalViewmodel = LocalGlobalViewmodel.current
    var themeOpen by remember { mutableStateOf(false) }

    PopupAPropos.AProposPopup(aboutOpen, viewmodel)
    ThemeMenu(themeOpen, onDismiss = { themeOpen = false })

    Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)))) {
        Box(Modifier.fillMaxWidth().windowInsetsPadding(LocalWindowControls.current).padding(horizontal = Space.gapTight)) {
            val logoSource = remember { MutableInteractionSource() }
            Column(
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 90.dp).clip(Radius.controlShape)
                    .clickable(interactionSource = logoSource, indication = null, role = Role.Button) { aboutOpen.value = true }
                    .controlStates(logoSource, Radius.controlShape).padding(horizontal = Space.gapTight),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(painter = painterResource(Res.drawable.infinite_logo), contentDescription = null, modifier = Modifier.width(280.dp).height(185.dp).clip(Radius.panelShape))
                Text(appName, style = Type.display.copy(fontSize = androidx.compose.ui.unit.TextUnit(40f, androidx.compose.ui.unit.TextUnitType.Sp)), color = palette.ink, maxLines = 1)
                Box(Modifier.width(36.dp).height(3.dp).background(palette.accent))
            }
            Row(Modifier.align(Alignment.TopEnd)) {
                GlyphButton(Icons.Outlined.Lightbulb, name = strings.tipsDidYaKnow) { onTips() }
                GlyphButton(Icons.Outlined.Palette, name = strings.themePopupSelectATheme) { themeOpen = true }
                GlyphButton(SettingsGlyph, name = strings.settingsTitle) { globalViewmodel.backstack.add(Screen.Settings()) }
            }
        }
    }
}
