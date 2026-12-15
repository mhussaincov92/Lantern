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
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class CameraActivity : ComponentActivity() {
    private var capture: ImageCapture? = null
    private var camera: Camera? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private lateinit var executor: ExecutorService
    private lateinit var torchButton: Button
    private lateinit var captureButton: Button
    private lateinit var cancelButton: Button
    private lateinit var countdownText: TextView
    private lateinit var previewView: PreviewView
    private var torchOn = false
    private var captureInProgress = false
    private var timer: CountDownTimer? = null
    private var countdownRemaining = 0
    private val prefs by lazy { getSharedPreferences("settings", Context.MODE_PRIVATE) }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startCamera() else { announce("Camera permission is required to capture a photo."); finish() }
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
        torchButton = Button(this).apply {
            text = "Flashlight off"
            contentDescription = "Flashlight off. Double tap to turn on"
            minHeight = dp(64)
            setOnClickListener {
                if (camera?.cameraInfo?.hasFlashUnit() != true) {
                    announce("This camera does not provide a flashlight.")
                    return@setOnClickListener
                }
                torchOn = !torchOn
                camera?.cameraControl?.enableTorch(torchOn)
                text = if (torchOn) "Flashlight on" else "Flashlight off"
                contentDescription = if (torchOn) "Flashlight on. Double tap to turn off" else "Flashlight off. Double tap to turn on"
            }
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
        root.addView(torchButton)
        root.addView(countdownText)
        root.addView(cancelButton)
        root.addView(previewView)
        root.addView(captureButton)
        setContentView(root)
        ViewCompat.requestApplyInsets(root)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else permission.launch(Manifest.permission.CAMERA)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                cameraProvider = provider
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                val imageCapture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture)
                capture = imageCapture
                torchButton.isEnabled = camera?.cameraInfo?.hasFlashUnit() == true
                if (!torchButton.isEnabled) torchButton.contentDescription = "Flashlight unavailable on this camera"
                captureButton.isEnabled = true
                captureButton.text = "Capture photo"
                captureButton.contentDescription = "Capture photo. Camera ready"
            } catch (error: Exception) {
                announce("Camera could not start: ${error.message ?: "unknown camera error"}")
                finish()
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
        val target = File(cacheDir, "quick_photo_${System.currentTimeMillis()}.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(target).build()
        activeCapture.takePicture(options, executor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                runOnUiThread {
                    closeCamera()
                    announce("Photo captured and attached")
                    setResult(RESULT_OK, intent.putExtra("photo_path", target.absolutePath))
                    finish()
                }
            }
            override fun onError(error: ImageCaptureException) {
                target.delete()
                runOnUiThread {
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

    private fun vibrateIfEnabled() {
        if (!prefs.getBoolean("camera_haptics", true)) return
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java).defaultVibrator
            else @Suppress("DEPRECATION") getSystemService(VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= 26) vibrator.vibrate(VibrationEffect.createOneShot(45, VibrationEffect.DEFAULT_AMPLITUDE))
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
        camera = null
        capture = null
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
        closeCamera()
        executor.shutdownNow()
        super.onDestroy()
    }
}
