package app.stream

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.room.RoomViewmodel
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Whether the stream options are open. The entry lives in the room rail (the
 * top bar icons); the stage itself only shows video and status, and the
 * Android stage renders the options dialog while this is true.
 */
object StreamPanel {
    val open = MutableStateFlow(false)
}

/**
 * O palco da sala: só vídeo e status. Quem é dono escolhe a fonte (arquivo
 * local, link direto ou Drive) nas opções abertas pelo ícone da barra da
 * sala e transmite por WebRTC; os outros só assistem. No Android é a
 * implementação de verdade; nas outras plataformas, por enquanto, só o aviso.
 */
@Composable
expect fun StreamStage(viewmodel: RoomViewmodel, modifier: Modifier, onReady: () -> Unit)
