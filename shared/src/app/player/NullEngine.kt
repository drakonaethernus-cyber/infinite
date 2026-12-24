package app.player

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.player.models.MediaFile
import app.player.models.MediaFileLocation
import app.player.models.Track
import app.preferences.settings.SettingCategory
import app.room.RoomViewmodel
import app.uicomponents.controls.Text
import io.github.vinceglb.filekit.PlatformFile
import org.jetbrains.compose.resources.DrawableResource
import syncplaymobile.shared.generated.resources.Res
import syncplaymobile.shared.generated.resources.mpv
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Motor nulo: sem reprodução offline. A sala conecta, o palco aguarda a transmissão. */
object NullEngine : PlayerEngine {
    override val name = "Infinite"
    override val isDefault = true
    override val isAvailable = true
    override val img: DrawableResource = Res.drawable.mpv
    override fun createImpl(viewmodel: RoomViewmodel): PlayerImpl = NullPlayerImpl(viewmodel)
}

class NullPlayerImpl(viewmodel: RoomViewmodel) : PlayerImpl(viewmodel, NullEngine) {
    override val supportsChapters = false
    override val supportsPictureInPicture = false
    override val trackerJobInterval: Duration = 0.seconds
    override fun initialize() { isInitialized = true }
    override suspend fun destroy() { isInitialized = false }
    override suspend fun configurableSettings(): SettingCategory? = null
    override suspend fun hasMedia(): Boolean = false
    override suspend fun isPlaying(): Boolean = false
    override suspend fun analyzeTracks(mediafile: MediaFile) {}
    override suspend fun selectTrack(track: Track?, type: TrackType) {}
    override suspend fun analyzeChapters(mediafile: MediaFile) {}
    override suspend fun reapplyTrackChoices() {}
    override suspend fun loadExternalSubImpl(uri: PlatformFile, extension: String) {}
    override suspend fun injectVideoURLImpl(location: MediaFileLocation.Remote) {}
    override suspend fun injectVideoFileImpl(location: MediaFileLocation.Local) {}
    override suspend fun pause() {}
    override suspend fun play() {}
    override suspend fun setSpeed(speed: Double) {}
    override suspend fun isSeekable(): Boolean = false
    override fun currentPositionMs(): Long = 0L
    override suspend fun switchAspectRatio(): String = ""
    override suspend fun changeSubtitleSize(newSize: Int) {}
    @Composable
    override fun VideoPlayer(modifier: Modifier, onPlayerReady: () -> Unit) {
        LaunchedEffect(Unit) { onPlayerReady() }
        Box(modifier, contentAlignment = Alignment.Center) { Text("Aguardando transmissão") }
    }
    override fun getEngineVolume(): Int = 100
    override fun setEngineVolume(percent: Int) {}
}
