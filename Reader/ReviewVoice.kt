package awalegado

import AwAUI.Media.*
import AwAUI.UI.UIHost
import Legado.ChapterReviews
import Legado.ReviewItem
import Legado.VoiceRecording
import System.Exception
import System.IO.MemoryStream
import System.Threading.CancellationTokenSource
import awaui.kotlin.*
import awaui.kotlin.icons.Icon

// Only fixed events and AwAUI enum values. In particular, backend error
// messages can include the original URL or a local media path.
internal fun voiceEvent(event: String) {
    if (System.Environment.GetEnvironmentVariable("AWALEGADO_VOICE_DIAGNOSTICS") == "1") {
        try { System.Console.Error.WriteLine("[Voice] stage=player event=$event") }
        catch (_: Exception) { }
    }
}

// A thread preview and its expanded reply refer to the same ReviewItem. IDs
// alone are unsafe here: different parent comments may reuse the same ID.
internal class ReviewVoice {
    private var item by state<ReviewItem?>(null)
    private var phase by state(MediaPlaybackState.Idle)
    private var duration by state(0)
    private var elapsed by state(0)
    private var reason by state("")
    private var pending: (() -> Unit)? = null
    private var player: AudioPlayer? = null
    private var release: () -> Unit = {}

    fun owns(row: ReviewItem) = item === row

    fun stop() {
        item = null
        pending?.invoke()
        pending = null
        disposePlayer()
        phase = MediaPlaybackState.Idle
        elapsed = 0
        duration = 0
        reason = ""
    }

    private fun disposePlayer() {
        val old = player
        player = null
        release()
        release = {}
        old?.Dispose()
    }

    private fun fail(message: String) {
        disposePlayer()
        reason = message
        phase = MediaPlaybackState.Error
    }

    fun toggle(row: ReviewItem, host: UIHost, reviews: ChapterReviews) {
        voiceEvent("tap")
        if (owns(row)) {
            val audio = player
            try {
                when (phase) {
                    MediaPlaybackState.Playing, MediaPlaybackState.Buffering -> { audio?.Pause(); return }
                    MediaPlaybackState.Paused -> { audio?.Play(); return }
                    MediaPlaybackState.Ready, MediaPlaybackState.Opening -> { stop(); return }
                    else -> { }
                }
            } catch (_: Exception) { voiceEvent("control_failed"); fail("播放失败"); return }
        }

        stop()
        item = row
        phase = MediaPlaybackState.Opening
        pending = reviews.Audio(row.AudioUrl.orEmpty(), { recording ->
            pending = null
            if (owns(row)) play(host, recording)
        }, { message ->
            pending = null
            if (owns(row)) fail(if (message.length <= 12) message else "加载失败")
        })
    }

    private fun play(host: UIHost, recording: VoiceRecording) {
        try {
            val dispatcher = checkNotNull(host.Dispatcher)
            val audio = AudioPlayer(MediaCreationOptions().apply { MixWithOthers = true })
            player = audio
            val stream = MemoryStream(recording.Bytes, false)
            val timeout = CancellationTokenSource()
            val timer = timeout.Token.Register {
                dispatcher.Post {
                    if (player === audio && (phase == MediaPlaybackState.Opening || phase == MediaPlaybackState.Ready ||
                            phase == MediaPlaybackState.Buffering)) {
                        voiceEvent("open_timeout")
                        fail("打开语音超时")
                    }
                }
            }
            timeout.CancelAfter(15000)
            val progress = audio.PositionChanged.subscribe { e ->
                if (player === audio) {
                    elapsed = e.Position.TotalMilliseconds.toInt().coerceAtLeast(0)
                    duration = e.Duration.TotalMilliseconds.toInt().coerceAtLeast(0)
                }
            }
            val states = audio.StateChanged.subscribe { e ->
                if (player === audio) {
                    voiceEvent("state_${e.CurrentState}")
                    phase = e.CurrentState
                    if (phase == MediaPlaybackState.Playing) timeout.CancelAfter(-1)
                    if (phase == MediaPlaybackState.Completed) {
                        duration = audio.Duration.TotalMilliseconds.toInt().coerceAtLeast(0)
                        elapsed = duration
                        // Do not tear down the backend inside its own callback.
                        dispatcher.Post { if (player === audio) disposePlayer() }
                    }
                }
            }
            val errors = audio.ErrorOccurred.subscribe { e ->
                voiceEvent("error_${e.Code}")
                val message = when (e.Code) {
                    MediaErrorCode.LibraryLoadFailed, MediaErrorCode.BackendNotRegistered ->
                        if (System.OperatingSystem.IsLinux() && !System.OperatingSystem.IsAndroid()) "缺少 GStreamer" else "播放器不可用"
                    MediaErrorCode.UnsupportedFormat, MediaErrorCode.DecodeError -> "无法解码"
                    else -> "播放失败"
                }
                dispatcher.Post { if (player === audio) fail(message) }
            }
            release = {
                progress.close()
                states.close()
                errors.close()
                timer.Dispose()
                timeout.Dispose()
                stream.Dispose()
            }
            // Bind the dispatcher before opening, including on the native
            // polling backends. No UI state may change on their timer threads.
            audio.Controller.AttachBackend(null, host)
            if (audio.State != MediaPlaybackState.Error)
                audio.Play(MediaSource.FromStream(stream, recording.Mime))
        } catch (_: Exception) { voiceEvent("open_failed"); fail("播放器不可用") }
    }

    private fun time(ms: Int): String {
        val seconds = ms / 1000
        return "${seconds / 60}:" + (seconds % 60).toString().padStart(2, '0')
    }

    fun control(scope: UiScope, row: ReviewItem, id: String, click: () -> Unit) = with(scope) {
        val current = if (owns(row)) phase else MediaPlaybackState.Idle
        val playing = current == MediaPlaybackState.Playing || current == MediaPlaybackState.Buffering
        val paused = current == MediaPlaybackState.Paused
        val loading = current == MediaPlaybackState.Opening || current == MediaPlaybackState.Ready
        val finished = current == MediaPlaybackState.Completed
        val failed = current == MediaPlaybackState.Error
        val icon = when {
            loading -> "x"
            playing -> "pause"
            failed || finished -> "rotate-ccw"
            else -> "play"
        }
        val label = when {
            loading -> "取消加载语音"
            failed -> "重试语音"
            playing -> "暂停语音"
            paused -> "继续播放语音"
            finished -> "重新播放语音"
            else -> "播放语音"
        }
        Button(action = click) {
            HStack(9) {
                VStack { Icon(icon).size(14) }.size(26).classes("voiceIcon")
                when {
                    loading -> Text("加载中…").single().expanded()
                    failed -> Text(reason.ifBlank { "播放失败" } + " · 重试").single().expanded()
                    playing || paused -> VStack(4) {
                        Text(if (duration > 0) time(elapsed) + " / " + time(duration) else time(elapsed))
                            .fontSize(12).single().id("voice-time-$id")
                        HStack {
                            val percent = if (duration > 0) (elapsed * 100L / duration).coerceIn(0, 100) else 0L
                            VStack {}.height(3).css("width:$percent%;background-color:var(--foreground)")
                        }.classes("rule").fillWidth().height(3).css("overflow:hidden;border-radius:2px")
                    }.expanded()
                    else -> {
                        Icon("audio-lines").size(18)
                        Text(if (finished && duration > 0) time(duration) else "语音").single().expanded()
                    }
                }
            }.fillWidth()
        }.classes("reviewVoice").fixed().id("voice-$id").accessibilityLabel(label)
    }
}
