package app.universalmedia.media.mirror

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where a screen recording is in its life, for the UI and for the app to save the result. */
sealed interface ScreenRecordStatus {
    data object Idle : ScreenRecordStatus
    data object Recording : ScreenRecordStatus
    /** A finished file in the private library (content:// via FileProvider), for the app to index. */
    data class Finished(val uri: String, val title: String) : ScreenRecordStatus
    data class Failed(val reason: String) : ScreenRecordStatus
}

object ScreenRecordState {
    internal val mutable = MutableStateFlow<ScreenRecordStatus>(ScreenRecordStatus.Idle)
    val status: StateFlow<ScreenRecordStatus> = mutable.asStateFlow()
    fun consumeFinished() {
        if (mutable.value is ScreenRecordStatus.Finished || mutable.value is ScreenRecordStatus.Failed) {
            mutable.value = ScreenRecordStatus.Idle
        }
    }
}

/**
 * Records the screen (and the microphone, if allowed) straight into the app's private library.
 * Apps that protect their video show up black — that's the operating system's copy protection,
 * which this app does not try to defeat.
 */
class ScreenRecorderService : Service() {

    private var projection: MediaProjection? = null
    private var recorder: MediaRecorder? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var outFile: File? = null
    private var title: String = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            if (outFile == null) stopSelf() else stopRecording(null)
            return START_NOT_STICKY
        }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>(EXTRA_DATA)
        val mic = intent?.getBooleanExtra(EXTRA_MIC, false) ?: false

        startForegroundNotice(mic)
        if (data == null || resultCode != Activity.RESULT_OK) {
            fail("Screen capture wasn't allowed.")
            return START_NOT_STICKY
        }
        try {
            start(resultCode, data, mic)
            ScreenRecordState.mutable.value = ScreenRecordStatus.Recording
        } catch (e: Exception) {
            fail("Couldn't start recording: ${e.message ?: e.javaClass.simpleName}")
        }
        return START_NOT_STICKY
    }

    private fun start(resultCode: Int, data: Intent, mic: Boolean) {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val p = manager.getMediaProjection(resultCode, data) ?: throw IllegalStateException("no permission")
        projection = p

        val metrics = DisplayMetrics().also {
            @Suppress("DEPRECATION")
            (getSystemService(WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.getRealMetrics(it)
        }
        // Keep the long side at most 1080, both sides even (encoders require it).
        var w = metrics.widthPixels
        var h = metrics.heightPixels
        val longSide = maxOf(w, h)
        if (longSide > 1080) {
            val scale = 1080f / longSide
            w = (w * scale).toInt()
            h = (h * scale).toInt()
        }
        w = w and 1.inv()
        h = h and 1.inv()

        val dir = File(filesDir, "library/Videos").apply { mkdirs() }
        val file = File(dir, "SCR_${System.currentTimeMillis()}.mp4")
        outFile = file
        title = file.nameWithoutExtension

        val useMic = mic && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val rec = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        if (useMic) rec.setAudioSource(MediaRecorder.AudioSource.MIC)
        rec.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        rec.setOutputFile(file.absolutePath)
        rec.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        rec.setVideoSize(w, h)
        rec.setVideoFrameRate(30)
        rec.setVideoEncodingBitRate((w * h * 4).coerceIn(2_000_000, 12_000_000))
        if (useMic) {
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioEncodingBitRate(128_000)
            rec.setAudioSamplingRate(44_100)
        }
        rec.prepare()
        recorder = rec

        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopRecording(null)
            }
        }, android.os.Handler(mainLooper))

        virtualDisplay = p.createVirtualDisplay(
            "UniversalMediaRec",
            w, h, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            rec.surface, null, null,
        )
        rec.start()
    }

    private fun stopRecording(error: String?) {
        // Ending the capture calls back into here a second time; without this the recording was
        // saved to the library twice.
        val file = outFile ?: return
        outFile = null
        val complete = runCatching { recorder?.stop() }.isSuccess
        runCatching { recorder?.reset() }
        runCatching { recorder?.release() }
        recorder = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { projection?.stop() }
        projection = null

        if (error != null) {
            file.delete()
            ScreenRecordState.mutable.value = ScreenRecordStatus.Failed(error)
        } else if (complete && file.length() > 0) {
            val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
            ScreenRecordState.mutable.value = ScreenRecordStatus.Finished(uri.toString(), title)
        } else {
            file.delete()
            ScreenRecordState.mutable.value = ScreenRecordStatus.Failed("The recording was empty.")
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun fail(reason: String) {
        // Let go of anything a half-finished start left behind.
        outFile?.delete()
        outFile = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { recorder?.release() }
        recorder = null
        runCatching { projection?.stop() }
        projection = null
        ScreenRecordState.mutable.value = ScreenRecordStatus.Failed(reason)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startForegroundNotice(mic: Boolean) {
        val mgr = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL, "Screen recording", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val stopIntent = android.app.PendingIntent.getService(
            this, 0, Intent(this, ScreenRecorderService::class.java).setAction(ACTION_STOP),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("Recording screen")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .addAction(0, "Stop", stopIntent)
            .setOngoing(true)
            .build()
        val type = when {
            Build.VERSION.SDK_INT < 29 -> 0
            Build.VERSION.SDK_INT >= 30 && mic &&
                checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED ->
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        }
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notification, type)
        else startForeground(NOTIFICATION_ID, notification)
    }

    companion object {
        private const val CHANNEL = "screen_rec"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_STOP = "stop"
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_DATA = "data"
        private const val EXTRA_MIC = "mic"

        fun start(context: Context, resultCode: Int, data: Intent, mic: Boolean) {
            val intent = Intent(context, ScreenRecorderService::class.java)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_DATA, data)
                .putExtra(EXTRA_MIC, mic)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, ScreenRecorderService::class.java).setAction(ACTION_STOP))
        }
    }
}
