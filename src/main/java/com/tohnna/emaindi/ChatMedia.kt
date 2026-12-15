package com.tohnna.emaindi

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Alignment
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import android.media.MediaMetadataRetriever
import android.graphics.Bitmap

/** Plays one voice message at a time. */
object VoicePlayer {
    var playingId by mutableStateOf<String?>(null)
        private set
    private var player: MediaPlayer? = null

    fun toggle(id: String, path: String) {
        val wasPlaying = playingId == id
        stop()
        if (wasPlaying) return
        try {
            player = MediaPlayer().apply {
                setDataSource(path)
                setOnCompletionListener { stop() }
                prepare()
                start()
            }
            playingId = id
        } catch (e: Exception) {
            stop()
        }
    }

    /** How far the playing message is, 0..1. */
    fun fraction(): Float {
        val p = player ?: return 0f
        return if (p.duration > 0) p.currentPosition.toFloat() / p.duration else 0f
    }

    fun stop() {
        player?.release()
        player = null
        playingId = null
    }
}

/** Records a voice message into a temporary .m4a file. */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L

    fun start(): Boolean {
        val target = File(context.cacheDir, "voice_${System.currentTimeMillis()}.m4a")
        @Suppress("DEPRECATION")
        val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
        return try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(48_000)
            r.setAudioSamplingRate(44_100)
            r.setOutputFile(target.path)
            r.prepare()
            r.start()
            recorder = r
            file = target
            startedAt = System.currentTimeMillis()
            true
        } catch (e: Exception) {
            r.release()
            target.delete()
            false
        }
    }

    /** Stops and returns the recording with its length in seconds, or null if it was too short. */
    fun stop(): Pair<File, Int>? {
        val r = recorder ?: return null
        val f = file
        recorder = null
        file = null
        val seconds = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
        val ok = try {
            r.stop()
            true
        } catch (e: RuntimeException) {
            false
        }
        r.release()
        if (!ok || f == null || seconds < 1) {
            f?.delete()
            return null
        }
        return f to seconds
    }

    fun cancel() {
        stop()?.first?.delete()
    }
}

private fun open(context: Context, path: String, mime: String) {
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", File(path))
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    } catch (e: Exception) {
        Toast.makeText(context, "No app on this phone can open this file.", Toast.LENGTH_SHORT).show()
    }
}

private fun thumbnail(path: String): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 720) sample *= 2
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}

private fun sizeText(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1048576.0)
    else -> "${maxOf(1, bytes / 1024)} KB"
}

private fun videoFrame(path: String): ImageBitmap? {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(path)
        r.getFrameAtTime(0)?.let { frame ->
            val scale = minOf(1f, 720f / maxOf(frame.width, frame.height))
            Bitmap.createScaledBitmap(
                frame, (frame.width * scale).toInt(), (frame.height * scale).toInt(), true
            ).asImageBitmap()
        }
    } catch (e: Exception) {
        null
    } finally {
        r.release()
    }
}

/** A round icon button; the ring around it shows how much of the file has moved. */
@Composable
private fun RoundAction(icon: ImageVector, color: Color, background: Color, percent: Int?, onClick: () -> Unit) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(44.dp)) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(background)
                .clickable(onClick = onClick)
        ) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
        }
        if (percent != null) {
            CircularProgressIndicator(
                progress = { percent / 100f },
                color = color,
                strokeWidth = 2.dp,
                modifier = Modifier.size(44.dp)
            )
        }
    }
}

/** Play button, sound bars and length. */
@Composable
private fun VoiceRow(
    id: String,
    seconds: Int,
    icon: ImageVector,
    percent: Int?,
    color: Color,
    onClick: () -> Unit
) {
    val playing = VoicePlayer.playingId == id
    var played by remember(id) { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        while (playing) {
            played = VoicePlayer.fraction()
            delay(100)
        }
        played = 0f
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        RoundAction(icon, color, color.copy(alpha = 0.12f), percent, onClick)
        Spacer(Modifier.width(8.dp))
        // the bar heights are only decoration, steady for each message
        val heights = remember(id) { Random(id.hashCode()).let { r -> List(28) { r.nextInt(5, 22) } } }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            heights.forEachIndexed { i, h ->
                Box(
                    Modifier
                        .width(3.dp)
                        .height(h.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(color.copy(alpha = if (i < played * heights.size) 1f else 0.35f))
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(text = clock(seconds), color = color.copy(alpha = 0.7f), fontSize = 12.sp)
    }
}

/** The inside of a file message bubble. A long press selects the message, like any other. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileContent(
    m: MessageRow,
    meta: FileMeta,
    file: FileRow?,
    percent: Int?,
    color: Color,
    selecting: Boolean,
    onSelect: () -> Unit,
    onLongPress: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // your own file is on the phone from the start; theirs only after it has arrived
    val ready = file != null && (file.outgoing || file.state == FileRow.DONE) && File(file.path).exists()
    val gone = file?.state == FileRow.GONE
    val needsDownload = file != null && !file.outgoing && !file.accepted

    fun tap() {
        when {
            selecting -> onSelect()
            file == null || gone -> Unit
            needsDownload -> scope.launch { FileTransfers.accept(context, m.id) }
            ready && meta.kind == "voice" -> VoicePlayer.toggle(m.id, file.path)
            ready -> open(context, file.path, meta.mime)
            else -> FileTransfers.retry(file.peerId)
        }
    }

    val picture = meta.kind == "image" || meta.kind == "video"
    val image by produceState<ImageBitmap?>(null, ready, file?.path) {
        value = if (ready && picture) {
            withContext(Dispatchers.IO) {
                if (meta.kind == "image") thumbnail(file!!.path) else videoFrame(file!!.path)
            }
        } else null
    }
    val icon = when {
        needsDownload -> AppIcons.Download
        !ready -> AppIcons.Clock
        meta.kind == "voice" -> if (VoicePlayer.playingId == m.id) AppIcons.Pause else AppIcons.Play
        meta.kind == "video" -> AppIcons.Play
        meta.kind == "image" -> AppIcons.Image
        else -> AppIcons.File
    }

    Box(modifier = Modifier.combinedClickable(onClick = { tap() }, onLongClick = onLongPress)) {
        val shown = image
        when {
            meta.kind == "voice" -> VoiceRow(m.id, meta.seconds, icon, percent, color) { tap() }

            picture -> Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .width(240.dp)
                    .height(if (meta.kind == "video") 160.dp else 240.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(color.copy(alpha = 0.10f))
            ) {
                if (shown != null) {
                    Image(
                        bitmap = shown,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                // a finished photo needs no button on top of it
                if (!(meta.kind == "image" && shown != null && percent == null)) {
                    RoundAction(icon, Color.White, Color(0x99000000), percent) { tap() }
                }
                if (gone) Text("Not available", color = color, fontSize = 12.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(6.dp))
            }

            else -> Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .widthIn(min = 200.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(color.copy(alpha = 0.08f))
                    .padding(8.dp)
            ) {
                RoundAction(icon, color, color.copy(alpha = 0.12f), percent) { tap() }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        text = meta.name,
                        color = color,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 190.dp)
                    )
                    Text(
                        text = if (gone) "Not available" else sizeText(meta.size),
                        color = color.copy(alpha = 0.6f),
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}
