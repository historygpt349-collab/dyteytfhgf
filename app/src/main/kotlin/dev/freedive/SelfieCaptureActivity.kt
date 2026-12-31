package dev.freedive

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.media.MediaActionSound
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Real Camera2 front/back selfie capture overlay with live preview, cute flash, and zero-permission MediaStore save.
class SelfieCaptureActivity : PipSettingsPage() {
    companion object {
        const val EXTRA_LENS_FRONT = "lens_front"
        const val EXTRA_AUTO_CAPTURE = "auto_capture"
        private const val REQ_CAMERA = 41
    }

    private val main = Handler(Looper.getMainLooper())
    private val ui by lazy { ControlViews(this) }
    private lateinit var preview: TextureView
    private lateinit var statusText: TextView
    private lateinit var countdownText: TextView
    private lateinit var flashOverlay: View
    private lateinit var savedPreview: ImageView
    private lateinit var actionsRow: LinearLayout

    private var lensFront = true
    private var autoCapture = true
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var capturedUri: Uri? = null
    private var shutterSound: MediaActionSound? = null
    private var capturing = false
    private var closed = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        lensFront = intent.getBooleanExtra(EXTRA_LENS_FRONT, true)
        autoCapture = intent.getBooleanExtra(EXTRA_AUTO_CAPTURE, true)
        shutterSound = runCatching { MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) } }.getOrNull()
        buildUi()
        ensureCameraPermission()
    }

    private fun buildUi() = with(ui) {
        val root = FrameLayout(context).apply {
            setBackgroundColor(ink)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = compatBarInsets(insets, includeIme = false)
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        root.addView(LiquidBackdropView(context, dark), MATCH_PARENT, MATCH_PARENT)

        val column = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(14), dp(20), dp(20))
        }

        val headerBar = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(iconButton(R.drawable.pip_back, R.string.pip_back, card).apply {
                setOnClickListener { finish() }
            })
            addView(title(if (lensFront) R.string.camera_front_title else R.string.camera_back_title, 22),
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
            addView(iconButton(R.drawable.camera_flip, R.string.camera_switch, card).apply {
                setOnClickListener {
                    lensFront = !lensFront
                    closeCamera()
                    openCamera()
                }
            })
        }
        column.line(headerBar, 0)

        val frame = FrameLayout(context).apply {
            background = glassCard(context, dark, 28)
            clipToOutline = true
            elevation = dp(10).toFloat()
        }
        preview = TextureView(context).apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    if (hasCamera()) openCamera()
                }
                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                    configureTransform(width, height)
                }
                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture) = true
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
            }
        }
        savedPreview = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            contentDescription = getString(R.string.camera_saved_preview)
        }
        countdownText = label(size = 54, color = Color.WHITE).apply {
            typeface = strong
            gravity = Gravity.CENTER
            setShadowLayer(16f, 0f, 4f, 0x99000000.toInt())
        }
        flashOverlay = View(context).apply {
            setBackgroundColor(Color.WHITE)
            alpha = 0f
            isClickable = false
        }
        frame.addView(preview, MATCH_PARENT, MATCH_PARENT)
        frame.addView(savedPreview, MATCH_PARENT, MATCH_PARENT)
        frame.addView(countdownText, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        frame.addView(flashOverlay, MATCH_PARENT, MATCH_PARENT)

        column.addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply {
            topMargin = dp(14)
            bottomMargin = dp(14)
        })

        statusText = label(R.string.camera_preparing, 15, primaryText).apply {
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        column.line(statusText, 2)

        val shutterRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            val snap = button(R.string.camera_snap, R.id.camera_snap_button, mint).apply {
                minHeight = dp(56)
                setPadding(dp(28), dp(12), dp(28), dp(12))
                background = glassPill(context, mint, dark, 28)
                setTextColor(if (dark) ink else Color.WHITE)
                attachGlassPress()
                setOnClickListener { takePhoto() }
            }
            addView(snap)
        }
        column.line(shutterRow, 12)

        actionsRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            val viewBtn = button(R.string.camera_open_gallery, color = card).apply {
                background = glassCard(context, dark, 22)
                setTextColor(mint)
                attachGlassPress()
                setOnClickListener { openSavedPhoto() }
            }
            val retakeBtn = button(R.string.camera_retake, color = card).apply {
                background = glassCard(context, dark, 22)
                setTextColor(primaryText)
                attachGlassPress()
                setOnClickListener { retake() }
            }
            val doneBtn = button(R.string.close, color = mint).apply {
                background = glassPill(context, mint, dark, 22)
                setTextColor(if (dark) ink else Color.WHITE)
                attachGlassPress()
                setOnClickListener { finish() }
            }
            addView(viewBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
            addView(retakeBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
            addView(doneBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        column.line(actionsRow, 10)

        root.addView(column, MATCH_PARENT, MATCH_PARENT)
        setContentView(root)
    }

    private fun hasCamera() =
        checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun ensureCameraPermission() {
        if (hasCamera()) {
            startBackgroundThread()
            if (preview.isAvailable) openCamera()
        } else {
            statusText.setText(R.string.camera_permission_needed)
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode != REQ_CAMERA) return
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED && hasCamera()) {
            startBackgroundThread()
            if (preview.isAvailable) openCamera()
        } else {
            statusText.setText(R.string.camera_permission_denied)
            PipVoiceOutput.speak(this, getString(R.string.camera_permission_denied))
        }
    }

    private fun startBackgroundThread() {
        if (cameraThread != null) return
        cameraThread = HandlerThread("FluffyCamera").also {
            it.start()
            cameraHandler = Handler(it.looper)
        }
    }

    private fun stopBackgroundThread() {
        cameraThread?.quitSafely()
        try {
            cameraThread?.join(500)
        } catch (_: InterruptedException) {
        }
        cameraThread = null
        cameraHandler = null
    }

    private fun selectCameraId(manager: CameraManager): String? {
        val wanted = if (lensFront) CameraCharacteristics.LENS_FACING_FRONT
        else CameraCharacteristics.LENS_FACING_BACK
        return manager.cameraIdList.firstOrNull { id ->
            manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == wanted
        } ?: manager.cameraIdList.firstOrNull()
    }

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        if (!hasCamera() || closed) return
        startBackgroundThread()
        val handler = cameraHandler ?: return
        val manager = getSystemService(CameraManager::class.java) ?: run {
            statusText.setText(R.string.camera_unavailable)
            return
        }
        val cameraId = selectCameraId(manager) ?: run {
            statusText.setText(R.string.camera_unavailable)
            return
        }
        try {
            val chars = manager.getCameraCharacteristics(cameraId)
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val jpegSize = map?.getOutputSizes(ImageFormat.JPEG)
                ?.filter { it.width <= 1920 && it.height <= 1920 }
                ?.maxByOrNull { it.width * it.height }
                ?: android.util.Size(1280, 960)

            imageReader?.close()
            imageReader = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2).apply {
                setOnImageAvailableListener({ reader ->
                    try {
                        val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                        val buffer = image.planes[0].buffer
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        image.close()
                        saveJpeg(bytes)
                    } catch (_: Throwable) {
                    }
                }, handler)
            }

            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (closed) {
                        camera.close()
                        return
                    }
                    cameraDevice = camera
                    createPreviewSession()
                }
                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    if (cameraDevice === camera) cameraDevice = null
                }
                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    if (cameraDevice === camera) cameraDevice = null
                    main.post { if (!closed) statusText.setText(R.string.camera_unavailable) }
                }
            }, handler)
        } catch (_: Exception) {
            statusText.setText(R.string.camera_unavailable)
        }
    }

    private fun configureTransform(width: Int, height: Int) {
        if (width == 0 || height == 0) return
        val matrix = Matrix()
        val rect = RectF(0f, 0f, width.toFloat(), height.toFloat())
        if (lensFront) {
            matrix.postScale(-1f, 1f, rect.centerX(), rect.centerY())
        }
        preview.setTransform(matrix)
    }

    private fun createPreviewSession() {
        val camera = cameraDevice ?: return
        val texture = preview.surfaceTexture ?: return
        val reader = imageReader ?: return
        texture.setDefaultBufferSize(1280, 960)
        val previewSurface = Surface(texture)
        try {
            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(previewSurface)
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            }
            @Suppress("DEPRECATION")
            camera.createCaptureSession(listOf(previewSurface, reader.surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (closed || cameraDevice == null) return
                    captureSession = session
                    try {
                        session.setRepeatingRequest(request.build(), null, cameraHandler)
                        main.post {
                            configureTransform(preview.width, preview.height)
                            statusText.setText(if (autoCapture) R.string.camera_smile else R.string.camera_ready)
                            if (autoCapture) runAutoCountdown()
                        }
                    } catch (_: Exception) {
                        main.post { statusText.setText(R.string.camera_unavailable) }
                    }
                }
                override fun onConfigureFailed(session: CameraCaptureSession) {
                    main.post { statusText.setText(R.string.camera_unavailable) }
                }
            }, cameraHandler)
        } catch (_: Exception) {
            main.post { statusText.setText(R.string.camera_unavailable) }
        }
    }

    private fun runAutoCountdown() {
        if (closed || capturing) return
        countdownText.text = "2"
        main.postDelayed({
            if (closed || capturing) return@postDelayed
            countdownText.text = "1"
            main.postDelayed({
                if (closed || capturing) return@postDelayed
                countdownText.text = ""
                takePhoto()
            }, 420L)
        }, 420L)
    }

    private fun takePhoto() {
        if (capturing || closed) return
        val camera = cameraDevice ?: return
        val session = captureSession ?: return
        val reader = imageReader ?: return
        capturing = true
        autoCapture = false
        countdownText.text = ""
        statusText.setText(R.string.camera_capturing)
        try {
            shutterSound?.play(MediaActionSound.SHUTTER_CLICK)
        } catch (_: RuntimeException) {
        }
        flashOverlay.alpha = 0.85f
        flashOverlay.animate().alpha(0f).setDuration(240L).start()

        try {
            val capture = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(reader.surface)
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                set(CaptureRequest.JPEG_ORIENTATION, if (lensFront) 270 else 90)
            }
            session.capture(capture.build(), object : CameraCaptureSession.CaptureCallback() {}, cameraHandler)
        } catch (_: Exception) {
            capturing = false
            statusText.setText(R.string.camera_unavailable)
        }
    }

    private fun saveJpeg(bytes: ByteArray) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val name = "FluffyPilot_$stamp.jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Fluffy Pilot")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = runCatching {
            contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        }.getOrNull()
        val ok = uri != null && runCatching {
            contentResolver.openOutputStream(uri)?.use { out: OutputStream -> out.write(bytes) } != null
        }.getOrDefault(false)
        if (uri != null && Build.VERSION.SDK_INT >= 29) {
            runCatching {
                contentResolver.update(uri, ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }, null, null)
            }
        }
        val thumb = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
        main.post {
            if (closed) return@post
            capturing = false
            if (ok && uri != null) {
                capturedUri = uri
                if (thumb != null) {
                    savedPreview.setImageBitmap(thumb)
                    savedPreview.visibility = View.VISIBLE
                }
                actionsRow.visibility = View.VISIBLE
                statusText.setText(R.string.camera_saved)
                PipVoiceOutput.speak(this, getString(R.string.camera_saved_spoken))
                main.postDelayed({ if (!isFinishing && !closed) finish() }, 4500L)
            } else {
                statusText.setText(R.string.camera_save_failed)
            }
        }
    }

    private fun retake() {
        savedPreview.visibility = View.GONE
        actionsRow.visibility = View.GONE
        capturedUri = null
        statusText.setText(R.string.camera_ready)
    }

    private fun openSavedPhoto() {
        val uri = capturedUri ?: return
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }
    }

    private fun closeCamera() {
        try {
            captureSession?.close()
            captureSession = null
            cameraDevice?.close()
            cameraDevice = null
            imageReader?.close()
            imageReader = null
        } catch (_: RuntimeException) {
        }
    }

    override fun onDestroy() {
        closed = true
        main.removeCallbacksAndMessages(null)
        closeCamera()
        stopBackgroundThread()
        runCatching { shutterSound?.release() }
        super.onDestroy()
    }
}
