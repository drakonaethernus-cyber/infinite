package app.stream

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.protocol.WireMessage
import app.room.RoomViewmodel
import app.uicomponents.controls.SecondaryAction
import app.uicomponents.controls.Text
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

/**
 * Palco Android da transmissão: dono escolhe arquivo local, link direto ou
 * Drive e transmite; os outros só assistem (botão "Assistir" pede com HELLO).
 * Site qualquer (página de streaming) não entra: só arquivo/link direto.
 */
@Composable
actual fun StreamStage(viewmodel: RoomViewmodel, modifier: Modifier, onReady: () -> Unit) {
    val context = LocalContext.current
    var status by remember { mutableStateOf("Aguardando transmissão") }
    var remoteTrack by remember { mutableStateOf<VideoTrack?>(null) }
    var streaming by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var showLinkDialog by remember { mutableStateOf(false) }
    var linkText by remember { mutableStateOf("") }

    val users by viewmodel.session.userList.collectAsState()
    val me = viewmodel.session.currentUsername
    val iAmOwner = users.any { it.name == me && it.isController }

    val streamer = remember {
        RtcStreamer(
            context = context.applicationContext,
            myName = { viewmodel.session.currentUsername },
            sendSignal = { to, payload ->
                val id = RtcStreamer.newSignalId()
                StreamSignal.encode(to, id, payload).forEach { message ->
                    viewmodel.networkManager.sendAsync(WireMessage.chatRequest(message))
                }
            },
            onStatus = { status = it },
            onRemoteTrack = { remoteTrack = it },
        )
    }

    LaunchedEffect(Unit) {
        onReady()
        StreamBus.incoming.collect { incoming ->
            streamer.onSignal(incoming.from, incoming.message)
        }
    }
    DisposableEffect(Unit) {
        onDispose { streamer.release() }
    }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val name = queryDisplayName(context, uri) ?: "Arquivo local"
            streamer.startStreaming(StreamSource.Local(uri.toString(), name))
            streaming = streamer.isStreaming
            playing = streamer.isPlaying
        }
    }

    Box(modifier) {
        val track = remoteTrack ?: if (streaming) streamer.localVideoTrack() else null
        if (track != null) {
            AndroidView(
                factory = { ctx ->
                    SurfaceViewRenderer(ctx).apply {
                        init(streamer.eglContext(), null)
                        setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                        setEnableHardwareScaler(true)
                        track.addSink(this)
                    }
                },
                modifier = Modifier.fillMaxSize(),
                onRelease = { renderer ->
                    track.removeSink(renderer)
                    renderer.release()
                },
            )
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Bottom,
        ) {
            Text(status)
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                if (iAmOwner) {
                    if (!streaming) {
                        SecondaryAction("Transmitir arquivo", onClick = {
                            filePicker.launch(arrayOf("video/*"))
                        })
                        SecondaryAction("Transmitir link", onClick = { showLinkDialog = true })
                    } else {
                        SecondaryAction(if (playing) "Pausar" else "Play", onClick = {
                            streamer.togglePlayPause()
                            playing = streamer.isPlaying
                        })
                        SecondaryAction("-10s", onClick = { streamer.seekBy(-10_000) })
                        SecondaryAction("+10s", onClick = { streamer.seekBy(10_000) })
                        SecondaryAction("Parar", onClick = {
                            streamer.stopStreaming()
                            streaming = false
                            playing = false
                            status = "Transmissão parada"
                        })
                    }
                } else if (track == null) {
                    SecondaryAction("Assistir", onClick = { streamer.askToWatch() })
                } else {
                    SecondaryAction("Sair da transmissão", onClick = {
                        streamer.stopWatching()
                        status = "Aguardando transmissão"
                    })
                }
            }
        }
    }

    if (showLinkDialog) {
        AlertDialog(
            onDismissRequest = { showLinkDialog = false },
            title = { Text("Transmitir link") },
            text = {
                Column {
                    Text("Cole um link direto de vídeo ou um link do Drive (compartilhado com qualquer pessoa). Página de site de streaming não funciona aqui.")
                    OutlinedTextField(
                        value = linkText,
                        onValueChange = { linkText = it },
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        singleLine = false,
                    )
                }
            },
            confirmButton = {
                SecondaryAction("Transmitir", onClick = {
                    val source = streamSourceFromLink(linkText)
                    if (source == null) {
                        status = "Esse link não é vídeo direto nem Drive. Site qualquer não dá nesta rodada."
                    } else {
                        streamer.startStreaming(source)
                        streaming = streamer.isStreaming
                        playing = streamer.isPlaying
                    }
                    showLinkDialog = false
                })
            },
            dismissButton = {
                SecondaryAction("Cancelar", onClick = { showLinkDialog = false })
            },
        )
    }
}

private fun queryDisplayName(context: android.content.Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }.getOrNull()
}
