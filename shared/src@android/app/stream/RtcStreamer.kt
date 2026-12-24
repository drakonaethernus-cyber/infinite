package app.stream

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Surface
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * Transmissão WebRTC da sala (Android).
 *
 * Dono: toca a fonte (arquivo local, link direto ou Drive) num MediaPlayer
 * cuja imagem vai pra uma SurfaceTexture do WebRTC — vira a track de vídeo
 * pra cada espectador (uma PeerConnection por pessoa, malha simples).
 * O áudio não tem API pública de injeção em track no Android, então ele é
 * decodificado pra PCM (MediaExtractor+MediaCodec) e mandado pelo
 * DataChannel da mesma conexão; o espectador toca com AudioTrack.
 *
 * Espectador: recebe a track de vídeo (SurfaceViewRenderer) e o PCM.
 *
 * Sinalização: chat da sala, mensagens INFINITE_RTC fatiadas (StreamSignal).
 * ICE: STUN público do Google; sem TURN nesta rodada — rede muito fechada
 * (CGNAT dos dois lados) pode não conectar, limitação honesta.
 */
class RtcStreamer(
    private val context: Context,
    private val myName: () -> String,
    private val sendSignal: (to: String, payload: String) -> Unit,
    private val onStatus: (String) -> Unit,
    private val onRemoteTrack: (VideoTrack?) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val egl: EglBase = EglBase.create()
    private val factory: PeerConnectionFactory
    private val peers = ConcurrentHashMap<String, PeerConnection>()
    private val audioChannels = ConcurrentHashMap<String, DataChannel>()
    private val pendingPieces = ConcurrentHashMap<String, MutableList<StreamSignal.Piece>>()

    // Lado dono
    private var player: MediaPlayer? = null
    private var helper: SurfaceTextureHelper? = null
    private var videoSource: VideoSource? = null
    private var localTrack: VideoTrack? = null
    @Volatile private var audioPumpRunning = false
    @Volatile private var audioSeekToMs: Long = -1L
    var isStreaming = false
        private set
    var isPlaying = false
        private set
    private var currentSource: StreamSource? = null

    // Lado espectador
    private var pcmTrack: AudioTrack? = null
    private var pcmRate = 0
    private var pcmChannels = 0

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions()
        )
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
    }

    fun eglContext() = egl.eglBaseContext

    /** Track local pro dono ver o que está transmitindo. */
    fun localVideoTrack(): VideoTrack? = localTrack

    // ---------------------------------------------------------------- dono

    fun startStreaming(source: StreamSource) {
        stopStreaming(notify = false)
        currentSource = source
        val src = factory.createVideoSource(false)
        videoSource = src
        val h = SurfaceTextureHelper.create("InfiniteStream", egl.eglBaseContext)
        helper = h
        src.capturerObserver.onCapturerStarted(true)
        h.startListening { frame -> src.capturerObserver.onFrameCaptured(frame) }
        // setTextureSize (não setDefaultBufferSize direto): o helper só entrega
        // frames depois de saber o tamanho; sem isso descarta tudo e fica preto.
        h.setTextureSize(1280, 720)
        localTrack = factory.createVideoTrack("video0", src)

        val mp = MediaPlayer()
        player = mp
        try {
            when (source) {
                is StreamSource.Local -> mp.setDataSource(context, Uri.parse(source.uri))
                is StreamSource.DirectUrl -> mp.setDataSource(source.url)
            }
        } catch (e: Exception) {
            onStatus("Não consegui abrir essa fonte: ${e.message}")
            stopStreaming(notify = false)
            return
        }
        mp.setSurface(Surface(h.surfaceTexture))
        mp.setOnPreparedListener {
            val w = it.videoWidth.takeIf { v -> v > 0 } ?: 1280
            val vh = it.videoHeight.takeIf { v -> v > 0 } ?: 720
            h.setTextureSize(w, vh)
            it.start()
            isPlaying = true
            onStatus("Transmitindo: ${source.label}")
            startAudioPump(source)
            // Avisa a sala; quem estiver dentro pede com HELLO.
            sendSignal("*", "STATE\nstreaming")
        }
        mp.setOnCompletionListener {
            isPlaying = false
            onStatus("Transmissão terminou")
            sendSignal("*", "STATE\nended")
        }
        mp.setOnErrorListener { _, what, extra ->
            onStatus("Erro ao tocar a fonte ($what/$extra). Link do Drive grande ou site qualquer não abre aqui.")
            true
        }
        onStatus("Abrindo ${source.label}…")
        isStreaming = true
        mp.prepareAsync()
    }

    fun togglePlayPause() {
        val mp = player ?: return
        if (mp.isPlaying) {
            mp.pause()
            isPlaying = false
            sendSignal("*", "STATE\npaused")
        } else {
            mp.start()
            isPlaying = true
            audioSeekToMs = mp.currentPosition.toLong()
            sendSignal("*", "STATE\nplaying")
        }
    }

    fun seekBy(deltaMs: Long) {
        val mp = player ?: return
        val target = (mp.currentPosition + deltaMs).coerceAtLeast(0)
        mp.seekTo(target.toInt())
        audioSeekToMs = target.toLong()
    }

    fun stopStreaming(notify: Boolean = true) {
        if (notify && isStreaming) sendSignal("*", "STATE\nstopped")
        isStreaming = false
        isPlaying = false
        audioPumpRunning = false
        runCatching { player?.release() }
        player = null
        peers.values.forEach { runCatching { it.close() } }
        peers.clear()
        audioChannels.clear()
        runCatching { helper?.stopListening() }
        runCatching { helper?.dispose() }
        helper = null
        runCatching { localTrack?.dispose() }
        localTrack = null
        runCatching { videoSource?.dispose() }
        videoSource = null
        currentSource = null
    }

    /** Decodifica o áudio da fonte pra PCM e manda pros espectadores. */
    private fun startAudioPump(source: StreamSource) {
        audioPumpRunning = true
        thread(name = "infinite-audio-pump") {
            val extractor = MediaExtractor()
            var codec: MediaCodec? = null
            try {
                when (source) {
                    is StreamSource.Local ->
                        extractor.setDataSource(context, Uri.parse(source.uri), null)
                    is StreamSource.DirectUrl -> extractor.setDataSource(source.url)
                }
                var trackIndex = -1
                var format: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val f = extractor.getTrackFormat(i)
                    if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                        trackIndex = i
                        format = f
                        break
                    }
                }
                if (trackIndex < 0 || format == null) return@thread
                extractor.selectTrack(trackIndex)
                val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
                codec.configure(format, null, null, 0)
                codec.start()
                // Cabeçalho do PCM vai na frente de cada bloco: taxa/canais no 1º byte de controle.
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                while (audioPumpRunning) {
                    val seek = audioSeekToMs
                    if (seek >= 0) {
                        audioSeekToMs = -1
                        extractor.seekTo(seek * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                        codec.flush()
                        inputDone = false
                    }
                    if (!isPlaying) {
                        Thread.sleep(80)
                        continue
                    }
                    if (!inputDone) {
                        val inIndex = codec.dequeueInputBuffer(10_000)
                        if (inIndex >= 0) {
                            val buffer = codec.getInputBuffer(inIndex)!!
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                    if (outIndex >= 0) {
                        val out = codec.getOutputBuffer(outIndex)!!
                        out.position(info.offset)
                        out.limit(info.offset + info.size)
                        val pcm = ByteArray(info.size)
                        out.get(pcm)
                        codec.releaseOutputBuffer(outIndex, false)
                        sendPcm(sampleRate, channels, pcm)
                        // Ritmo aproximado do tempo real pra não inundar o canal.
                        val frames = if (channels > 0) info.size / (2 * channels) else 0
                        val ms = if (sampleRate > 0) frames * 1000L / sampleRate else 0
                        if (ms > 0) Thread.sleep(ms.coerceAtMost(200))
                    } else if (inputDone) {
                        break
                    }
                }
            } catch (_: Exception) {
                // Sem áudio decodificável: vídeo continua, limitação avisada na tela.
                main.post { onStatus("Transmitindo sem áudio (não consegui decodificar o som dessa fonte)") }
            } finally {
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                runCatching { extractor.release() }
            }
        }
    }

    private fun sendPcm(sampleRate: Int, channels: Int, pcm: ByteArray) {
        if (audioChannels.isEmpty()) return
        // 8 bytes de cabeçalho: taxa (4) + canais (1) + reserva (3).
        val packet = ByteBuffer.allocate(8 + pcm.size)
        packet.putInt(sampleRate)
        packet.put(channels.toByte())
        packet.put(byteArrayOf(0, 0, 0))
        packet.put(pcm)
        packet.flip()
        audioChannels.values.forEach { channel ->
            if (channel.state() == DataChannel.State.OPEN && channel.bufferedAmount() < 512_000) {
                runCatching { channel.send(DataChannel.Buffer(packet.duplicate(), true)) }
            }
        }
    }

    // ----------------------------------------------------------- espectador

    fun askToWatch() {
        sendSignal("*", "HELLO\n${myName()}")
        onStatus("Pedindo a transmissão…")
    }

    fun stopWatching() {
        peers.values.forEach { runCatching { it.close() } }
        peers.clear()
        audioChannels.clear()
        onRemoteTrack(null)
        runCatching { pcmTrack?.release() }
        pcmTrack = null
        pcmRate = 0
    }

    private fun playPcm(packet: ByteBuffer) {
        if (packet.remaining() < 8) return
        val rate = packet.int
        val channels = packet.get().toInt()
        packet.position(packet.position() + 3)
        val pcm = ByteArray(packet.remaining())
        packet.get(pcm)
        if (pcmTrack == null || rate != pcmRate || channels != pcmChannels) {
            runCatching { pcmTrack?.release() }
            pcmRate = rate
            pcmChannels = channels
            val channelMask = if (channels >= 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
            val minBuffer = AudioTrack.getMinBufferSize(rate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
            pcmTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(rate)
                        .setChannelMask(channelMask)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuffer * 4, rate * channels))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            pcmTrack?.play()
        }
        pcmTrack?.write(pcm, 0, pcm.size)
    }

    // ------------------------------------------------------------- sinalização

    /** Chamado pra cada mensagem INFINITE_RTC que chega pelo chat. */
    fun onSignal(from: String, message: String) {
        val piece = StreamSignal.parse(message) ?: return
        if (piece.to != "*" && piece.to != myName()) return
        if (from == myName()) return
        val key = "$from:${piece.id}"
        val list = pendingPieces.getOrPut(key) { mutableListOf() }
        synchronized(list) {
            if (list.none { it.index == piece.index }) list.add(piece)
            if (list.size < piece.total) return
        }
        pendingPieces.remove(key)
        val payload = StreamSignal.decode(list) ?: return
        val type = payload.substringBefore('\n')
        val body = payload.substringAfter('\n', "")
        main.post {
            when (type) {
                "HELLO" -> if (isStreaming) offerTo(from)
                "OFFER" -> answerOffer(from, body)
                "ANSWER" -> peers[from]?.setRemoteDescription(
                    SimpleSdpObserver(), SessionDescription(SessionDescription.Type.ANSWER, body)
                )
                "ICE" -> {
                    val p = body.split("\n", limit = 3)
                    if (p.size == 3) {
                        peers[from]?.addIceCandidate(IceCandidate(p[0], p[1].toIntOrNull() ?: 0, p[2]))
                    }
                }
                "STATE" -> onStatus(
                    when (body) {
                        "streaming" -> "O dono começou a transmitir"
                        "paused" -> "O dono pausou"
                        "playing" -> "O dono deu play"
                        "ended" -> "A transmissão terminou"
                        "stopped" -> "O dono parou a transmissão"
                        else -> body
                    }
                )
                "BYE" -> {
                    peers.remove(from)?.close()
                    audioChannels.remove(from)
                    onRemoteTrack(null)
                }
            }
        }
    }

    private fun newPeer(remote: String): PeerConnection {
        peers[remote]?.close()
        val config = PeerConnection.RTCConfiguration(
            listOf(
                PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
            )
        )
        val pc = factory.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                sendSignal(
                    remote,
                    "ICE\n${candidate.sdpMid}\n${candidate.sdpMLineIndex}\n${candidate.sdp}"
                )
            }
            override fun onTrack(transceiver: RtpTransceiver) {
                val track = transceiver.receiver.track()
                if (track is VideoTrack) main.post {
                    onRemoteTrack(track)
                    onStatus("Assistindo à transmissão")
                }
            }
            override fun onDataChannel(channel: DataChannel) {
                channel.registerObserver(object : DataChannel.Observer {
                    override fun onBufferedAmountChange(previousAmount: Long) {}
                    override fun onStateChange() {}
                    override fun onMessage(buffer: DataChannel.Buffer) {
                        if (buffer.binary) playPcm(buffer.data)
                    }
                })
            }
            override fun onSignalingChange(state: PeerConnection.SignalingState) {}
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                if (state == PeerConnection.IceConnectionState.FAILED) {
                    main.post { onStatus("Não conectou com $remote (rede fechada dos dois lados?)") }
                }
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {}
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
            override fun onAddStream(stream: org.webrtc.MediaStream) {}
            override fun onRemoveStream(stream: org.webrtc.MediaStream) {}
            override fun onRenegotiationNeeded() {}
            override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {}
        })!!
        peers[remote] = pc
        return pc
    }

    private fun offerTo(viewer: String) {
        val track = localTrack ?: return
        val pc = newPeer(viewer)
        pc.addTrack(track, listOf("infinite-stream"))
        val channel = pc.createDataChannel("audio", DataChannel.Init())
        audioChannels[viewer] = channel
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(description: SessionDescription) {
                pc.setLocalDescription(SimpleSdpObserver(), description)
                sendSignal(viewer, "OFFER\n${description.description}")
            }
        }, MediaConstraints())
    }

    private fun answerOffer(owner: String, sdp: String) {
        val pc = newPeer(owner)
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                pc.createAnswer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(description: SessionDescription) {
                        pc.setLocalDescription(SimpleSdpObserver(), description)
                        sendSignal(owner, "ANSWER\n${description.description}")
                    }
                }, MediaConstraints())
            }
        }, SessionDescription(SessionDescription.Type.OFFER, sdp))
    }

    fun release() {
        stopStreaming(notify = false)
        stopWatching()
        runCatching { factory.dispose() }
        runCatching { egl.release() }
    }

    companion object {
        fun newSignalId(): String = UUID.randomUUID().toString().take(8)
    }
}

private open class SimpleSdpObserver : SdpObserver {
    override fun onCreateSuccess(description: SessionDescription) {}
    override fun onSetSuccess() {}
    override fun onCreateFailure(error: String) {}
    override fun onSetFailure(error: String) {}
}
