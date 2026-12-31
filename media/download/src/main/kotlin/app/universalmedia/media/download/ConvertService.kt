package app.universalmedia.media.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ResultReceiver
import androidx.core.app.NotificationCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer

/**
 * Runs the MP4 re-packaging in its own process (":convert"). The phone's video tools
 * sometimes crash on unusual files; in here that only ends this process, and the app
 * reports "couldn't convert" instead of closing.
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class ConvertService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var transformer: Transformer? = null
    @Volatile private var reply: ResultReceiver? = null

    override fun onCreate() {
        super.onCreate()
        // A Java crash in here: tell the app what it was before this process ends.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                reply?.send(RESULT_ERROR, Bundle().apply { putString(KEY_MESSAGE, "the converter crashed (${e.javaClass.simpleName}: ${e.message ?: "no details"})") })
            }
            previous?.uncaughtException(thread, e)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val input = intent?.getStringExtra(EXTRA_INPUT)
        val output = intent?.getStringExtra(EXTRA_OUTPUT)
        @Suppress("DEPRECATION")
        val reply = intent?.getParcelableExtra<ResultReceiver>(EXTRA_REPLY)
        this.reply = reply
        startInForeground()
        if (input == null || output == null || reply == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        transformer?.cancel()
        val startMs = intent.getLongExtra(EXTRA_START_MS, -1L)
        val endMs = intent.getLongExtra(EXTRA_END_MS, -1L)
        val maxHeight = intent.getIntExtra(EXTRA_MAX_HEIGHT, 0)

        val itemBuilder = MediaItem.Builder().setUri(Uri.parse(input))
        if (startMs >= 0 || endMs >= 0) {
            itemBuilder.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().apply {
                    if (startMs >= 0) setStartPositionMs(startMs)
                    if (endMs >= 0) setEndPositionMs(endMs)
                }.build(),
            )
        }
        val editedBuilder = EditedMediaItem.Builder(itemBuilder.build())
        // Scaling needs a re-encode; trimming alone can copy the streams (lossless, fast).
        val tvWidth = intent.getIntExtra(EXTRA_TV_WIDTH, 0)
        val tvHeight = intent.getIntExtra(EXTRA_TV_HEIGHT, 0)
        val forTv = tvWidth > 0 && tvHeight > 0
        val scaling = maxHeight > 0 || forTv
        if (forTv) {
            editedBuilder.setEffects(
                androidx.media3.transformer.Effects(
                    emptyList(),
                    listOf(
                        androidx.media3.effect.Presentation.createForWidthAndHeight(
                            tvWidth, tvHeight, androidx.media3.effect.Presentation.LAYOUT_SCALE_TO_FIT,
                        ),
                    ),
                ),
            )
        } else if (scaling) {
            editedBuilder.setEffects(
                androidx.media3.transformer.Effects(
                    emptyList(),
                    listOf(androidx.media3.effect.Presentation.createForHeight(maxHeight)),
                ),
            )
        }
        val composition = Composition.Builder(
            EditedMediaItemSequence(editedBuilder.build()),
        ).setTransmuxAudio(!forTv).setTransmuxVideo(!scaling).apply {
            // TVs and ordinary screens show HDR as washed out or not at all; make normal colours.
            if (scaling) setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
        }.build()
        val t = Transformer.Builder(this)
            .apply {
                // Without this a copy keeps the original's format, and a TV that refused the
                // original refuses the copy too. H.264 plays everywhere.
                if (scaling) setVideoMimeType(androidx.media3.common.MimeTypes.VIDEO_H264)
                if (forTv) setAudioMimeType(androidx.media3.common.MimeTypes.AUDIO_AAC)
            }
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    finish(reply, RESULT_DONE, null, startId)
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    val reason = when (exportException.errorCode) {
                        ExportException.ERROR_CODE_MUXING_FAILED -> "its video or sound format can't go in an MP4 without re-compressing"
                        ExportException.ERROR_CODE_IO_FILE_NOT_FOUND, ExportException.ERROR_CODE_IO_NO_PERMISSION -> "the file couldn't be read"
                        ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED ->
                            "its format isn't supported for MP4"
                        else -> exportException.errorCodeName.lowercase().replace('_', ' ')
                    }
                    finish(reply, RESULT_ERROR, reason, startId)
                }
            })
            .build()
        transformer = t
        try {
            t.start(composition, output)
        } catch (e: Exception) {
            finish(reply, RESULT_ERROR, e.message ?: "couldn't start", startId)
            return START_NOT_STICKY
        }
        // Progress, which also tells the app this process is still alive.
        val holder = ProgressHolder()
        val tick = object : Runnable {
            override fun run() {
                val current = transformer ?: return
                val pct = if (current.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) holder.progress else -1
                reply.send(RESULT_PROGRESS, Bundle().apply { putInt(KEY_PERCENT, pct) })
                main.postDelayed(this, 500)
            }
        }
        main.post(tick)
        return START_NOT_STICKY
    }

    private fun finish(reply: ResultReceiver, code: Int, message: String?, startId: Int) {
        transformer = null
        main.removeCallbacksAndMessages(null)
        reply.send(code, Bundle().apply { message?.let { putString(KEY_MESSAGE, it) } })
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        transformer?.cancel()
        transformer = null
        super.onDestroy()
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager?.getNotificationChannel(CHANNEL) == null) {
            manager?.createNotificationChannel(NotificationChannel(CHANNEL, "Background work", NotificationManager.IMPORTANCE_MIN))
        }
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Working…")
            .setOngoing(true)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setSilent(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val EXTRA_INPUT = "input"
        const val EXTRA_OUTPUT = "output"
        const val EXTRA_REPLY = "reply"
        const val EXTRA_START_MS = "start_ms"
        const val EXTRA_END_MS = "end_ms"
        const val EXTRA_MAX_HEIGHT = "max_height"
        const val EXTRA_TV_WIDTH = "tv_width"
        const val EXTRA_TV_HEIGHT = "tv_height"
        const val KEY_PERCENT = "percent"
        const val KEY_MESSAGE = "message"
        const val RESULT_PROGRESS = 1
        const val RESULT_DONE = 2
        const val RESULT_ERROR = 3
        private const val CHANNEL = "work"
        private const val NOTIFICATION_ID = 7341

        internal fun start(context: Context, job: ExportJob, reply: ResultReceiver) {
            val intent = Intent(context, ConvertService::class.java)
                .putExtra(EXTRA_INPUT, job.input.toString())
                .putExtra(EXTRA_OUTPUT, job.out.absolutePath)
                .putExtra(EXTRA_REPLY, reply)
                .putExtra(EXTRA_START_MS, job.startMs)
                .putExtra(EXTRA_END_MS, job.endMs)
                .putExtra(EXTRA_MAX_HEIGHT, job.maxHeight)
                .putExtra(EXTRA_TV_WIDTH, job.tvFrame?.first ?: 0)
                .putExtra(EXTRA_TV_HEIGHT, job.tvFrame?.second ?: 0)
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
        }
    }
}
