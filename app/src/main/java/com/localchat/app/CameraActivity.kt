package com.localchat.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.Preview
import androidx.camera.camera2.interop.Camera2Interop
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class CameraActivity : ComponentActivity() {
    private var capture: ImageCapture? = null
    private var camera: Camera? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private lateinit var executor: ExecutorService
    private lateinit var torchButton: Button
    private lateinit var captureButton: Button
    private lateinit var cancelButton: Button
    private lateinit var usePhotosButton: Button
    private lateinit var countdownText: TextView
    private lateinit var previewView: PreviewView
    private var torchOn = false
    private var captureInProgress = false
    private var photosDeliveredToCaller = false
    private var pendingPhotoTarget: File? = null
    private var timer: CountDownTimer? = null
    private var countdownRemaining = 0
    private var lastLumaSample = 0L
    private var torchSetAutomatically = false
    private var focusAnnounced = false
    private var focusRequestedAt = 0L
    private var sharpSamples = 0
    private var darkSamples = 0
    private var brightSamples = 0
    private val capturedPhotos = mutableListOf<String>()
    private val maxPhotos by lazy { intent.getIntExtra("max_photos", 1).coerceIn(1, 4) }
    private val prefs by lazy { getSharedPreferences("settings", Context.MODE_PRIVATE) }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (shouldContinueCameraActivityWork(isFinishing, isDestroyed)) {
            if (ok) startCamera() else {
                announce("Camera permission is required to capture a photo.")
                finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        executor = Executors.newSingleThreadExecutor()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xff000000.toInt())
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        val backButton = Button(this).apply {
            text = "Back"
            contentDescription = "Back"
            minHeight = dp(64)
            setOnClickListener { finish() }
        }
        torchButton = Button(this).apply {
            text = "Flashlight off"
            contentDescription = "Flashlight off. Double tap to turn on"
            minHeight = dp(64)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                if (camera?.cameraInfo?.hasFlashUnit() != true) {
                    announce("This camera does not provide a flashlight.")
                    return@setOnClickListener
                }
                torchOn = !torchOn
                torchSetAutomatically = false
                camera?.cameraControl?.enableTorch(torchOn)
                text = if (torchOn) "Flashlight on" else "Flashlight off"
                contentDescription = if (torchOn) "Flashlight on. Double tap to turn off" else "Flashlight off. Double tap to turn on"
            }
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(backButton)
            addView(torchButton)
        }
        previewView = PreviewView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            contentDescription = "Camera preview"
        }
        countdownText = TextView(this).apply {
            setTextColor(-1)
            textSize = 24f
            gravity = android.view.Gravity.CENTER
            contentDescription = "Capture countdown"
            visibility = View.GONE
        }
        cancelButton = Button(this).apply {
            text = "Cancel countdown"
            contentDescription = "Cancel photo capture countdown"
            minHeight = dp(52)
            visibility = View.GONE
            setOnClickListener { cancelCountdown("Countdown canceled") }
        }
        captureButton = Button(this).apply {
            text = "Capture photo"
            contentDescription = "Capture photo"
            minHeight = dp(72)
            isEnabled = false
            setOnClickListener { requestCapture() }
        }
        usePhotosButton = Button(this).apply {
            text = "Use photos"
            contentDescription = "Use captured photos"
            minHeight = dp(60)
            visibility = View.GONE
            setOnClickListener { finishWithPhotos() }
        }
        root.addView(topRow)
        root.addView(countdownText)
        root.addView(cancelButton)
        root.addView(previewView)
        root.addView(captureButton)
        root.addView(usePhotosButton)
        setContentView(root)
        ViewCompat.requestApplyInsets(root)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else permission.launch(Manifest.permission.CAMERA)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun focusAt(x: Float, y: Float, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val point = SurfaceOrientedMeteringPointFactory(width.toFloat(), height.toFloat()).createPoint(x, y)
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE).setAutoCancelDuration(3, java.util.concurrent.TimeUnit.SECONDS).build()
        focusAnnounced = false; focusRequestedAt = System.currentTimeMillis(); sharpSamples = 0
        camera?.cameraControl?.startFocusAndMetering(action)?.addListener({
            if (shouldContinueCameraActivityWork(isFinishing, isDestroyed) &&
                prefs.getBoolean("guided_focus_cues", true) &&
                prefs.getBoolean("focus_lock_speech", true)
            ) {
                announce("Focusing camera on selected area.")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun startCamera() {
        if (!shouldContinueCameraActivityWork(isFinishing, isDestroyed)) return
        val future = try {
            ProcessCameraProvider.getInstance(this)
        } catch (error: Exception) {
            if (shouldContinueCameraActivityWork(isFinishing, isDestroyed)) {
                announce("Camera could not start: ${error.message ?: "unknown camera error"}")
                finish()
            }
            return
        }
        future.addListener({
            if (!shouldContinueCameraActivityWork(isFinishing, isDestroyed)) {
                return@addListener
            }
            try {
                val provider = future.get()
                if (!shouldContinueCameraActivityWork(isFinishing, isDestroyed)) {
                    provider.unbindAll()
                    return@addListener
                }
                cameraProvider = provider
                val previewBuilder = Preview.Builder()
                Camera2Interop.Extender(previewBuilder).setSessionCaptureCallback(object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                        val state = result.get(CaptureResult.CONTROL_AF_STATE) ?: return
                        val locked = state == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED || state == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED
                        runOnUiThread {
                            if (!shouldContinueCameraActivityWork(isFinishing, isDestroyed)) {
                                return@runOnUiThread
                            }
                            if (locked && !focusAnnounced && prefs.getBoolean("guided_focus_cues", true)) {
                                focusAnnounced = true
                                if (prefs.getBoolean("focus_lock_speech", true)) announce("Focus locked. Photo is ready to capture.")
                                if (prefs.getBoolean("focus_lock_haptic", true)) vibrateFocus()
                            } else if (!locked && state == CaptureResult.CONTROL_AF_STATE_ACTIVE_SCAN) focusAnnounced = false
                        }
                    }
                })
                val preview = previewBuilder.build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                val imageCapture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
                val imageAnalysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                imageAnalysis.setAnalyzer(executor) { frame ->
                    withImageFrameClosed(
                        analyze = {
                        val now = System.currentTimeMillis()
                        if (now - lastLumaSample >= 500) {
                            lastLumaSample = now
                            val plane = frame.planes.firstOrNull()
                            if (plane != null) {
                                val buffer = plane.buffer.duplicate(); var total = 0L; var squares = 0L; var count = 0
                                val stride = maxOf(1, buffer.remaining() / 128)
                                while (buffer.hasRemaining() && count < 128) { val sample = buffer.get().toInt() and 255; total += sample; squares += sample.toLong() * sample; count++; if (buffer.hasRemaining()) buffer.position((buffer.position() + stride - 1).coerceAtMost(buffer.limit())) }
                                val luma = if (count > 0) total / count else 255L
                                val contrast = if (count > 0) squares / count - (total / count) * (total / count) else 0L
                                runOnUiThread {
                                    if (!shouldContinueCameraActivityWork(isFinishing, isDestroyed)) {
                                        return@runOnUiThread
                                    }
                                    // Some GSI camera HALs omit AF_STATE callbacks. After a focus request,
                                    // use stable center-frame luminance contrast as a conservative fallback.
                                    if (focusRequestedAt > 0 && !focusAnnounced && now - focusRequestedAt > 500 && contrast > 180) {
                                        sharpSamples++
                                        if (sharpSamples >= 2 && prefs.getBoolean("guided_focus_cues", true)) {
                                            focusAnnounced = true; focusRequestedAt = 0; sharpSamples = 0
                                            if (prefs.getBoolean("focus_lock_speech", true)) announce("Image looks focused. Photo is ready to capture.")
                                            if (prefs.getBoolean("focus_lock_haptic", true)) vibrateFocus()
                                        }
                                    } else if (contrast <= 180) sharpSamples = 0
                                    if (luma < 38) darkSamples++ else darkSamples = 0
                                    if (luma > 100) brightSamples++ else brightSamples = 0
                                    if (prefs.getBoolean("auto_torch_low_light", false) && darkSamples >= 2 && !torchOn && camera?.cameraInfo?.hasFlashUnit() == true) {
                                        torchOn = true; torchSetAutomatically = true; camera?.cameraControl?.enableTorch(true)
                                        darkSamples = 0
                                        torchButton.text = "Flashlight on"; torchButton.contentDescription = "Flashlight on automatically in low light. Double tap to turn off"
                                        announce("Low light detected. Flashlight is on.")
                                    }
                                    if (brightSamples >= 4 && torchSetAutomatically) {
                                        torchOn = false; torchSetAutomatically = false; camera?.cameraControl?.enableTorch(false)
                                        brightSamples = 0
                                        torchButton.text = "Flashlight off"; torchButton.contentDescription = "Flashlight off. Double tap to turn on"
                                        announce("Lighting improved. Flashlight is off.")
                                    }
                                }
                            }
                        }
                        },
                        closeFrame = { frame.close() }
                    )
                }
                analysis = imageAnalysis
                previewView.setOnTouchListener { view, event ->
                    if (event.action == android.view.MotionEvent.ACTION_UP) {
                        focusAt(event.x, event.y, view.width, view.height)
                        true
                    } else true
                }
                previewView.setOnClickListener { focusAt(previewView.width / 2f, previewView.height / 2f, previewView.width, previewView.height) }
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture, imageAnalysis)
                capture = imageCapture
                torchButton.isEnabled = camera?.cameraInfo?.hasFlashUnit() == true
                if (!torchButton.isEnabled) torchButton.contentDescription = "Flashlight unavailable on this camera"
                captureButton.isEnabled = true
                captureButton.text = "Capture photo"
                captureButton.contentDescription = "Capture photo. Camera ready"
            } catch (error: Exception) {
                if (shouldContinueCameraActivityWork(isFinishing, isDestroyed)) {
                    announce("Camera could not start: ${error.message ?: "unknown camera error"}")
                    finish()
                }
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun requestCapture() {
        if (captureInProgress) return
        if (capture == null || camera == null) {
            announce("Camera is still starting. Please wait, then capture the photo.")
            return
        }
        val seconds = prefs.getInt("camera_countdown", 0).coerceIn(0, 10)
        if (seconds == 0) capturePhoto() else startCountdown(seconds)
    }

    private fun startCountdown(seconds: Int) {
        if (timer != null) return
        countdownRemaining = seconds
        cancelButton.visibility = View.VISIBLE
        countdownText.visibility = View.VISIBLE
        captureButton.isEnabled = false
        timer = object : CountDownTimer(seconds * 1000L, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                countdownRemaining = ((millisUntilFinished + 999L) / 1000L).toInt()
                val message = "Capturing in $countdownRemaining"
                countdownText.text = message
                countdownText.contentDescription = message
                announce(message)
                playTick()
            }
            override fun onFinish() {
                timer = null
                countdownRemaining = 0
                cancelButton.visibility = View.GONE
                countdownText.visibility = View.GONE
                captureButton.isEnabled = capture != null
                capturePhoto()
            }
        }.start()
    }

    private fun cancelCountdown(message: String) {
        val wasCounting = timer != null
        timer?.cancel()
        timer = null
        countdownRemaining = 0
        if (::cancelButton.isInitialized) cancelButton.visibility = View.GONE
        if (::countdownText.isInitialized) countdownText.visibility = View.GONE
        if (::captureButton.isInitialized) captureButton.isEnabled = capture != null && !captureInProgress
        if (wasCounting) announce(message)
    }

    private fun playTick() {
        runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 35).also { tone ->
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 70)
            window.decorView.postDelayed({ tone.release() }, 120)
        } }
    }

    private fun capturePhoto() {
        if (capturedPhotos.size >= maxPhotos) {
            announce("Maximum of $maxPhotos photos reached. Use the captured photos.")
            return
        }
        val activeCapture = capture
        if (activeCapture == null || captureInProgress) {
            if (activeCapture == null) announce("Camera is not ready to capture yet.")
            return
        }
        captureInProgress = true
        captureButton.isEnabled = false
        captureButton.text = "Capturing photo"
        captureButton.contentDescription = "Capturing photo"
        announce("Capturing photo…")
        playPhotoCue()
        vibrateIfEnabled()
        val target = File(cacheDir, "quick_photo_${UUID.randomUUID()}.jpg")
        pendingPhotoTarget = target
        val options = ImageCapture.OutputFileOptions.Builder(target).build()
        activeCapture.takePicture(options, executor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                runOnUiThread {
                    pendingPhotoTarget = null
                    if (isFinishing || isDestroyed) {
                        target.delete()
                        return@runOnUiThread
                    }
                    capturedPhotos.add(target.absolutePath)
                    if (maxPhotos == 1) {
                        photosDeliveredToCaller = true
                        announce("Photo captured and attached")
                        setResult(RESULT_OK, intent.putExtra("photo_path", target.absolutePath).putStringArrayListExtra("photo_paths", arrayListOf(target.absolutePath)))
                        finish()
                    } else {
                        captureInProgress = false
                        captureButton.isEnabled = capturedPhotos.size < maxPhotos
                        captureButton.text = if (capturedPhotos.size < maxPhotos) "Capture next photo" else "Maximum photos reached"
                        captureButton.contentDescription = "${capturedPhotos.size} of $maxPhotos photos captured. ${if (capturedPhotos.size < maxPhotos) "Capture next photo" else "Use photos"}"
                        usePhotosButton.visibility = View.VISIBLE
                        usePhotosButton.text = "Use ${capturedPhotos.size} photo${if (capturedPhotos.size == 1) "" else "s"}"
                        usePhotosButton.contentDescription = "Use ${capturedPhotos.size} captured photos"
                        announce("Photo ${capturedPhotos.size} of $maxPhotos captured. Capture another photo or use photos.")
                    }
                }
            }
            override fun onError(error: ImageCaptureException) {
                target.delete()
                runOnUiThread {
                    pendingPhotoTarget = null
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    runCatching { camera?.cameraControl?.enableTorch(false) }
                    torchOn = false
                    torchButton.text = "Flashlight off"
                    if (camera?.cameraInfo?.hasFlashUnit() == true) torchButton.contentDescription = "Flashlight off. Double tap to turn on"
                    captureInProgress = false
                    captureButton.isEnabled = capture != null
                    captureButton.text = "Capture photo"
                    captureButton.contentDescription = "Capture photo. Photo failed: ${error.message}"
                    announce("Photo capture failed: ${error.message ?: "unknown camera error"}")
                }
            }
        })
    }

    private fun finishWithPhotos() {
        if (capturedPhotos.isEmpty()) { announce("Capture at least one photo first."); return }
        announce("${capturedPhotos.size} photos attached")
        photosDeliveredToCaller = true
        setResult(RESULT_OK, intent.putExtra("photo_path", capturedPhotos.first()).putStringArrayListExtra("photo_paths", ArrayList(capturedPhotos)))
        finish()
    }

    private fun vibrateIfEnabled() {
        if (!prefs.getBoolean("camera_haptics", true)) return
        vibrateFocus()
    }

    private fun vibrateFocus() {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java).defaultVibrator
            else @Suppress("DEPRECATION") getSystemService(VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= 30 && vibrator.areEffectsSupported(VibrationEffect.EFFECT_TICK).firstOrNull() == android.os.Vibrator.VIBRATION_EFFECT_SUPPORT_YES) {
                vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
            } else if (Build.VERSION.SDK_INT >= 26) vibrator.vibrate(VibrationEffect.createOneShot(30, 120))
            else @Suppress("DEPRECATION") vibrator.vibrate(45)
        }
    }

    private fun playPhotoCue() {
        if (prefs.getBoolean("audio_cues", true)) runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 45).also { tone ->
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 100)
            window.decorView.postDelayed({ tone.release() }, 150)
        } }
    }

    private fun announce(message: String) { window.decorView.announceForAccessibility(message) }

    private fun closeCamera() {
        runCatching { camera?.cameraControl?.enableTorch(false) }
        torchOn = false
        runCatching { cameraProvider?.unbindAll() }
        runCatching { analysis?.clearAnalyzer() }
        camera = null
        capture = null
        analysis = null
        cameraProvider = null
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val shutterEnabled = prefs.getBoolean("volume_shutter", true)
        if (shutterEnabled && event.repeatCount == 0 && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            requestCapture()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (prefs.getBoolean("volume_shutter", true) && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) return true
        return super.onKeyUp(keyCode, event)
    }

    override fun onDestroy() {
        cancelCountdown("Capture countdown canceled")
        if (!photosDeliveredToCaller) {
            pendingPhotoTarget?.delete()
            capturedPhotos.forEach { File(it).delete() }
            pendingPhotoTarget = null
        }
        closeCamera()
        executor.shutdownNow()
        super.onDestroy()
    }
}
