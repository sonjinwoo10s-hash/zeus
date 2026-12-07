package com.example.ui.components

import android.content.ComponentName
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.example.model.DownloadTask
import com.example.model.MediaFormatType
import com.example.services.MediaService
import com.example.services.ZeusPlaybackService
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.DarkInk
import com.example.ui.theme.ElevatedSurface
import com.example.ui.theme.MusicBlue
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.SnapYellow
import com.example.ui.theme.SnapYellowMuted
import com.example.ui.theme.SubtleBorder
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale
import androidx.media3.common.MediaItem as Media3Item

@OptIn(UnstableApi::class)
@Composable
fun MediaPreviewDialog(
    task: DownloadTask,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val mediaUri: Uri? = remember(task.id, task.contentUri, task.localFilePath) {
        when {
            !task.contentUri.isNullOrBlank() -> Uri.parse(task.contentUri)
            !task.localFilePath.isNullOrBlank() -> Uri.fromFile(File(task.localFilePath))
            else -> null
        }
    }

    val isAudio = task.formatType == MediaFormatType.AUDIO
    var isPlaying by remember(task.id) { mutableStateOf(false) }
    var durationMs by remember(task.id) { mutableLongStateOf(0L) }
    var positionMs by remember(task.id) { mutableLongStateOf(0L) }
    var sliderProgress by remember(task.id) { mutableFloatStateOf(0f) }

    var activePlayer by remember(task.id) { mutableStateOf<Player?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current

    if (mediaUri != null) {
        if (isAudio) {
            // Audio connects to Media3 MediaSessionService so background playback & lock-screen controls work
            DisposableEffect(task.id, mediaUri) {
                val token = SessionToken(context, ComponentName(context, ZeusPlaybackService::class.java))
                val controllerFuture = MediaController.Builder(context, token).buildAsync()
                var controllerRef: MediaController? = null

                val listener = object : Player.Listener {
                    override fun onIsPlayingChanged(playing: Boolean) {
                        isPlaying = playing
                    }
                }

                controllerFuture.addListener(
                    {
                        val controller = runCatching { controllerFuture.get() }.getOrNull() ?: return@addListener
                        controllerRef = controller
                        activePlayer = controller
                        controller.addListener(listener)

                        val mediaItem = Media3Item.Builder()
                            .setUri(mediaUri)
                            .setMediaMetadata(
                                MediaMetadata.Builder()
                                    .setTitle(task.title)
                                    .setArtist(task.channelName)
                                    .build()
                            )
                            .build()
                        controller.setMediaItem(mediaItem)
                        controller.prepare()
                        controller.play()
                    },
                    ContextCompat.getMainExecutor(context)
                )

                onDispose {
                    controllerRef?.removeListener(listener)
                    MediaController.releaseFuture(controllerFuture)
                    activePlayer = null
                }
            }
        } else {
            // Video uses dedicated ExoPlayer + PlayerView inside the dialog and pauses when backgrounded
            DisposableEffect(task.id, mediaUri, lifecycleOwner) {
                val exoPlayer = ExoPlayer.Builder(context).build().apply {
                    setMediaItem(Media3Item.fromUri(mediaUri))
                    prepare()
                    playWhenReady = true
                }
                val listener = object : Player.Listener {
                    override fun onIsPlayingChanged(playing: Boolean) {
                        isPlaying = playing
                    }
                }
                val lifecycleObserver = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_STOP && exoPlayer.isPlaying) {
                        exoPlayer.pause()
                    }
                }
                exoPlayer.addListener(listener)
                lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
                activePlayer = exoPlayer

                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
                    exoPlayer.removeListener(listener)
                    exoPlayer.release()
                    activePlayer = null
                }
            }
        }
    }

    LaunchedEffect(activePlayer, isPlaying, task.id) {
        val p = activePlayer ?: return@LaunchedEffect
        fun syncSnapshot() {
            val dur = p.duration.coerceAtLeast(0L)
            val pos = p.currentPosition.coerceAtLeast(0L)
            durationMs = dur
            positionMs = pos
            sliderProgress = if (dur > 0L) (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
            isPlaying = p.isPlaying
        }
        syncSnapshot()
        while (isPlaying) {
            delay(250L)
            syncSnapshot()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = CharcoalSurface,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .border(1.dp, SubtleBorder, RoundedCornerShape(22.dp))
                .testTag("media_preview_dialog")
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(SnapYellow)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = task.formatLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = DarkInk,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = MediaService.formatBytes(task.totalBytes),
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondary
                        )
                        if (isAudio) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(SnapYellowMuted)
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "BG Play Ready",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SnapYellow
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("close_preview_dialog_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close player",
                            tint = TextSecondary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(ObsidianBackground),
                    contentAlignment = Alignment.Center
                ) {
                    if (!isAudio && activePlayer is ExoPlayer) {
                        val videoPlayer = activePlayer as ExoPlayer
                        AndroidView(
                            factory = { ctx ->
                                PlayerView(ctx).apply {
                                    useController = true
                                    player = videoPlayer
                                }
                            },
                            update = { view ->
                                if (view.player != videoPlayer) {
                                    view.player = videoPlayer
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        MediaThumbnailImage(
                            thumbnailUrl = task.thumbnailUrl,
                            fallbackResId = task.resolvedDrawable(),
                            contentDescription = task.title,
                            modifier = Modifier.matchParentSize()
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(Color.Black.copy(alpha = 0.50f))
                        )
                        if (isAudio) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(MusicBlue.copy(alpha = 0.92f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MusicNote,
                                    contentDescription = "Audio playback",
                                    tint = Color.White,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = task.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${task.displayFolderPath} · Powered by Media3 ExoPlayer",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(10.dp))

                Slider(
                    value = sliderProgress,
                    onValueChange = { nextFrac ->
                        sliderProgress = nextFrac
                        if (durationMs > 0L) {
                            val target = (durationMs * nextFrac).toLong()
                            positionMs = target
                            activePlayer?.seekTo(target)
                        }
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = SnapYellow,
                        activeTrackColor = SnapYellow,
                        inactiveTrackColor = ElevatedSurface
                    )
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = formatMs(positionMs),
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        IconButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                activePlayer?.let { p ->
                                    p.seekTo((p.currentPosition - 10_000L).coerceAtLeast(0L))
                                }
                            },
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Replay10,
                                contentDescription = "Rewind 10 seconds",
                                tint = TextPrimary
                            )
                        }

                        IconButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                activePlayer?.let { p ->
                                    if (p.isPlaying) p.pause() else p.play()
                                }
                            },
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(SnapYellow)
                                .testTag("preview_play_pause_button")
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = DarkInk,
                                modifier = Modifier.size(30.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                activePlayer?.let { p ->
                                    val maxDur = p.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                                    p.seekTo((p.currentPosition + 10_000L).coerceAtMost(maxDur))
                                }
                            },
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Forward10,
                                contentDescription = "Forward 10 seconds",
                                tint = TextPrimary
                            )
                        }
                    }

                    Text(
                        text = if (durationMs > 0L) formatMs(durationMs) else task.durationText,
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary
                    )
                }
            }
        }
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}
