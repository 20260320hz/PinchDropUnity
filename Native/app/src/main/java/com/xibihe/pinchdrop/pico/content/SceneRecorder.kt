package com.xibihe.pinchdrop.pico.content

import android.app.*
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import androidx.compose.runtime.mutableStateOf

class SceneRecorder : Service() {
    companion object {
        const val SECONDS = 30
        const val GRANT = "projection"
        val busy = mutableStateOf(false)
        val message = mutableStateOf("")
        private const val CHANNEL = "pinchdrop.capture"
    }

    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var recorder: MediaRecorder? = null
    private var output: ParcelFileDescriptor? = null
    private var video: Uri? = null
    private var started = false
    private var finished = false

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            finishCapture()
            return START_NOT_STICKY
        }
        if (projection != null) return START_NOT_STICKY
        try {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "场景录屏", NotificationManager.IMPORTANCE_LOW))
            val stop = PendingIntent.getService(this, 0, Intent(this, SceneRecorder::class.java).setAction("stop"),
                PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.presence_video_online)
                .setContentTitle("PinchDrop 正在录屏").setContentText("点此停止并保存")
                .setContentIntent(stop).setOngoing(true).build()
            startForeground(11, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            val grant = checkNotNull(intent?.getParcelableExtra(GRANT, Intent::class.java))
            val capture = checkNotNull(getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(Activity.RESULT_OK, grant))
            projection = capture
            capture.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() = finishCapture()
            }, main)
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "PinchDrop_${System.currentTimeMillis()}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/PinchDrop")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = checkNotNull(contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values))
            video = uri
            val file = checkNotNull(contentResolver.openFileDescriptor(uri, "rw"))
            output = file
            val encoder = MediaRecorder(this)
            recorder = encoder
            encoder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            encoder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            encoder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            encoder.setVideoSize(1920, 1080)
            encoder.setVideoFrameRate(30)
            encoder.setVideoEncodingBitRate(14_000_000)
            encoder.setOutputFile(file.fileDescriptor)
            encoder.setOnErrorListener { _, _, _ -> finishCapture() }
            encoder.prepare()
            display = checkNotNull(capture.createVirtualDisplay("PinchDrop", 1920, 1080,
                resources.displayMetrics.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                encoder.surface, null, main))
            encoder.start()
            started = true
            Log.i("PinchDrop", "Recording started")
            main.postDelayed({ finishCapture() }, SECONDS * 1000L)
        } catch (e: Exception) {
            Log.e("PinchDrop", "Recording failed", e)
            finishCapture()
        }
        return START_NOT_STICKY
    }

    private fun finishCapture() {
        if (finished) return
        finished = true
        main.removeCallbacksAndMessages(null)
        val complete = started && runCatching { recorder?.stop() }.isSuccess
        runCatching { display?.release() }
        runCatching { recorder?.release() }
        runCatching { output?.close() }
        runCatching { projection?.stop() }
        val published = video?.let { uri ->
            runCatching {
                if (complete) contentResolver.update(uri, ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }, null, null) > 0 else {
                    contentResolver.delete(uri, null, null)
                    false
                }
            }.getOrDefault(false)
        } == true
        Log.i("PinchDrop", "Recording saved=$published")
        message.value = if (published) "已保存到 Movies/PinchDrop" else "未能保存录屏，请重试"
        busy.value = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        finishCapture()
        super.onDestroy()
    }
}
