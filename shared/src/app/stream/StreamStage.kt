package app.stream

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.room.RoomViewmodel

/**
 * O palco da sala: quem é dono escolhe a fonte (arquivo local, link direto
 * ou Drive) e transmite por WebRTC; os outros só assistem. No Android é a
 * implementação de verdade; nas outras plataformas, por enquanto, só o aviso.
 */
@Composable
expect fun StreamStage(viewmodel: RoomViewmodel, modifier: Modifier, onReady: () -> Unit)
