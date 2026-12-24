package app.stream

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Sinalização da transmissão WebRTC pelo chat da sala, no mesmo padrão do
 * INFINITE_PASS_CONTROL: mensagens prefixadas que nunca aparecem no chat.
 *
 * O chat corta em 2000 caracteres (MAX_CHAT_CHARS), e um SDP passa disso,
 * então cada sinal vai fatiado:
 *   INFINITE_RTC:<para>:<id>:<parte>/<total>:<base64 da fatia>
 * O payload remontado é "TIPO\n<corpo>", onde TIPO é OFFER, ANSWER, ICE,
 * HELLO (espectador pede a transmissão), BYE ou STATE.
 */
object StreamSignal {
    const val PREFIX = "INFINITE_RTC:"
    private const val CHUNK_CHARS = 1100

    @OptIn(ExperimentalEncodingApi::class)
    fun encode(to: String, id: String, payload: String): List<String> {
        val b64 = Base64.encode(payload.encodeToByteArray())
        val chunks = b64.chunked(CHUNK_CHARS)
        return chunks.mapIndexed { i, chunk -> "$PREFIX$to:$id:${i + 1}/${chunks.size}:$chunk" }
    }

    /** Uma fatia recebida; null se a mensagem não é sinal de transmissão. */
    data class Piece(val to: String, val id: String, val index: Int, val total: Int, val data: String)

    fun parse(message: String): Piece? {
        if (!message.startsWith(PREFIX)) return null
        val parts = message.removePrefix(PREFIX).split(":", limit = 4)
        if (parts.size != 4) return null
        val pos = parts[2].split("/")
        if (pos.size != 2) return null
        val index = pos[0].toIntOrNull() ?: return null
        val total = pos[1].toIntOrNull() ?: return null
        if (index < 1 || total < 1 || index > total) return null
        return Piece(parts[0], parts[1], index, total, parts[3])
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun decode(pieces: List<Piece>): String? {
        if (pieces.isEmpty()) return null
        val sorted = pieces.sortedBy { it.index }
        if (sorted.size != sorted.first().total) return null
        return runCatching {
            Base64.decode(sorted.joinToString("") { it.data }).decodeToString()
        }.getOrNull()
    }
}

/** Sinais que chegam pelo chat, entregues pra tela da transmissão. */
object StreamBus {
    data class Incoming(val from: String, val message: String)

    private val _incoming = MutableSharedFlow<Incoming>(extraBufferCapacity = 256)
    val incoming: SharedFlow<Incoming> = _incoming.asSharedFlow()

    fun deliver(from: String, message: String) {
        _incoming.tryEmit(Incoming(from, message))
    }
}

/** De onde vem o vídeo que o dono transmite. */
sealed interface StreamSource {
    val label: String

    /** Arquivo no aparelho do dono (content:// ou caminho). */
    data class Local(val uri: String, override val label: String) : StreamSource

    /** Link direto de vídeo (MP4 etc.) que o dono abre e retransmite. */
    data class DirectUrl(val url: String, override val label: String = url) : StreamSource
}

/**
 * Classifica um link colado pelo dono:
 * - Drive (file/d/ID, open?id=ID, uc?id=ID) vira link de download direto.
 *   Limitação honesta: arquivo grande do Drive pode cair na tela de
 *   confirmação de vírus do Google e aí não abre; arquivo precisa estar
 *   compartilhado como "qualquer pessoa com o link".
 * - Link direto de vídeo (.mp4/.mkv/.webm/.mov/.m4v, com ou sem query).
 * - Qualquer outro site (página de streaming, YouTube etc.) retorna null:
 *   não dá pra transmitir página nesta rodada, só arquivo/link direto.
 */
fun streamSourceFromLink(link: String): StreamSource? {
    val url = link.trim()
    if (!url.startsWith("http://") && !url.startsWith("https://")) return null
    val driveId = driveFileId(url)
    if (driveId != null) {
        return StreamSource.DirectUrl(
            url = "https://drive.google.com/uc?export=download&id=$driveId",
            label = "Vídeo do Drive",
        )
    }
    val path = url.substringBefore('?').substringBefore('#').lowercase()
    val videoExt = listOf(".mp4", ".mkv", ".webm", ".mov", ".m4v", ".avi", ".ts")
    if (videoExt.any { path.endsWith(it) }) return StreamSource.DirectUrl(url)
    return null
}

private fun driveFileId(url: String): String? {
    val host = url.substringAfter("://").substringBefore('/').lowercase()
    if (host != "drive.google.com" && host != "docs.google.com") return null
    Regex("""/file/d/([A-Za-z0-9_-]+)""").find(url)?.let { return it.groupValues[1] }
    Regex("""[?&]id=([A-Za-z0-9_-]+)""").find(url)?.let { return it.groupValues[1] }
    return null
}
