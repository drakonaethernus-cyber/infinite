package app.stream

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.room.RoomViewmodel
import app.uicomponents.controls.Text

@Composable
actual fun StreamStage(viewmodel: RoomViewmodel, modifier: Modifier, onReady: () -> Unit) {
    LaunchedEffect(Unit) { onReady() }
    Box(modifier, contentAlignment = Alignment.Center) { Text("Aguardando transmissão") }
}
