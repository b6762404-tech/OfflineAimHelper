package com.helper.offlineaim

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Button
import androidx.core.app.NotificationCompat
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import kotlin.math.hypot

class ScreenCaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var objectDetector: ObjectDetector? = null
    private var windowManager: WindowManager? = null
    private var overlayButton: Button? = null

    private var isAimActive = false
    private var lastActionTime = 0L

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val notification = NotificationCompat.Builder(this, "aim_channel")
            .setContentTitle("Aim Helper")
            .setContentText("Помощник запущен поверх игры")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
        startForeground(1, notification)

        setupDetector()
        setupFloatingButton()
    }

    private fun setupDetector() {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath("efficientdet_lite0.tflite")
            .build()

        val options = ObjectDetector.ObjectDetectorOptions.builder()
            .setBaseOptions(baseOptions)
            .setScoreThreshold(0.45f)
            .setMaxResults(3)
            .setCategoryAllowlist(listOf("person"))
            .setRunningMode(RunningMode.IMAGE)
            .build()

        objectDetector = ObjectDetector.createFromOptions(this, options)
    }

    private fun setupFloatingButton() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        overlayButton = Button(this).apply {
            text = "AIM: ВЫКЛ"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#88000000"))
            textSize = 12f
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 100
            y = 100
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isClick = false

        overlayButton?.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isClick = true
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (hypot(dx.toDouble(), dy.toDouble()) > 10) {
                        isClick = false
                        params.x = initialX + dx
                        params.y = initialY + dy
                        windowManager?.updateViewLayout(overlayButton, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (isClick) {
                        isAimActive = !isAimActive
                        overlayButton?.text = if (isAimActive) "AIM: ВКЛ" else "AIM: ВЫКЛ"
                        overlayButton?.setBackgroundColor(
                            if (isAimActive) Color.parseColor("#AA00AA00")
                            else Color.parseColor("#88000000")
                        )
                    }
                    true
                }
                else -> false
            }
        }

        windowManager?.addView(overlayButton, params)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultCode = intent?.getIntExtra("RESULT_CODE", Activity.RESULT_CANCELED) ?: return START_NOT_STICKY
        val data = intent.getParcelableExtra<Intent>("DATA") ?: return START_NOT_STICKY

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = projectionManager.getMediaProjection(resultCode, data)

        startCapture()
        return START_STICKY
    }

    private fun startCapture() {
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels / 2
        val height = metrics.heightPixels / 2
        val density = metrics.densityDpi

        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "ScreenCapture", width, height, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface, null, null
        )

        val handler = Handler(Looper.getMainLooper())
        imageReader?.setOnImageAvailableListener({ reader ->
            val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
            if (!isAimActive || System.currentTimeMillis() - lastActionTime < 60) {
                image.close()
                return@setOnImageAvailableListener
            }

            try {
                val planes = image.planes
                val buffer = planes[0].buffer
                val pixelStride = planes[0].pixelStride
                val rowStride = planes[0].rowStride
                val rowPadding = rowStride - pixelStride * width

                val bitmap = Bitmap.createBitmap(
                    width + rowPadding / pixelStride,
                    height,
                    Bitmap.Config.ARGB_8888
                )
                bitmap.copyPixelsFromBuffer(buffer)

                val croppedBitmap = Bitmap.createBitmap(bitmap, 0, 0, width, height)
                processFrame(croppedBitmap, width, height)
            } catch (_: Exception) {
            } finally {
                image.close()
            }
        }, handler)
    }

    private fun processFrame(bitmap: Bitmap, screenW: Int, screenH: Int) {
        val detector = objectDetector ?: return
        val mpImage = BitmapImageBuilder(bitmap).build()
        val result = detector.detect(mpImage)

        val centerX = screenW / 2f
        val centerY = screenH / 2f
        var bestTargetDeltaX = 0f
        var bestTargetDeltaY = 0f
        var minDistance = Float.MAX_VALUE

        for (detection in result.detections()) {
            val box = detection.boundingBox()
            val targetX = box.centerX()
            val targetY = box.top + box.height() * 0.25f

            val dx = targetX - centerX
            val dy = targetY - centerY
            val dist = hypot(dx, dy)

            if (dist < minDistance) {
                minDistance = dist
                bestTargetDeltaX = dx
                bestTargetDeltaY = dy
            }
        }

        if (minDistance < screenW * 0.4f && minDistance > 12f) {
            lastActionTime = System.currentTimeMillis()
            AimControlService.instance?.moveAim(bestTargetDeltaX * 2f, bestTargetDeltaY * 2f)
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            "aim_channel", "Aim Helper Service",
            NotificationManager.IMPORTANCE_LOW
        )
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        super.onDestroy()
        overlayButton?.let { windowManager?.removeView(it) }
        virtualDisplay?.release()
        mediaProjection?.stop()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
