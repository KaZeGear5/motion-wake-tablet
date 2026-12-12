package com.kazegear5.motionwake

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.sqrt

class MotionWakeService : LifecycleService(), SensorEventListener {

    companion object {
        private const val TAG = "MotionWakeService"
        private const val CHANNEL_ID = "motionwake_channel"
        private const val NOTIF_ID = 1

        // Seuils à ajuster selon ton appareil / luminosité ambiante.
        private const val LUMINANCE_THRESHOLD = 12.0
        private const val SHAKE_THRESHOLD = 14.0 // en m/s², ~ un peu au-dessus de 9.8
        private const val SCREEN_TIMEOUT_MS = 15000
    }

    private var lastLuminance: Double? = null
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private lateinit var sensorManager: SensorManager
    private lateinit var powerManager: PowerManager

    override fun onCreate() {
        super.onCreate()
        powerManager = getSystemService(POWER_SERVICE) as PowerManager
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager

        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification())

        applyScreenTimeout()
        startCamera()
        startAccelerometer()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    override fun onDestroy() {
        super.onDestroy()
        sensorManager.unregisterListener(this)
        cameraExecutor.shutdown()
    }

    // ---------- Réglage de l'extinction auto après 15s ----------

    private fun applyScreenTimeout() {
        if (Settings.System.canWrite(this)) {
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, SCREEN_TIMEOUT_MS)
        } else {
            Log.w(TAG, "Permission WRITE_SETTINGS manquante, le délai d'extinction n'a pas été fixé à 15s")
        }
    }

    // ---------- Caméra : détection de mouvement par luminance ----------

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()

            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                analyzeFrame(imageProxy)
            }

            try {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    analysis
                )
            } catch (e: Exception) {
                Log.e(TAG, "Impossible d'ouvrir la caméra", e)
            }
        }, androidx.core.content.ContextCompat.getMainExecutor(this))
    }

    private fun analyzeFrame(imageProxy: ImageProxy) {
        // Plan Y du format YUV_420_888 = la luminance brute, pas besoin de décoder la couleur.
        val buffer = imageProxy.planes[0].buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)

        var sum = 0L
        // Echantillonnage : on ne lit qu'un pixel sur 50 pour rester léger en CPU.
        var i = 0
        var count = 0
        while (i < bytes.size) {
            sum += bytes[i].toInt() and 0xFF
            count++
            i += 50
        }
        val avgLuminance = if (count > 0) sum.toDouble() / count else 0.0

        val previous = lastLuminance
        if (previous != null) {
            val diff = abs(avgLuminance - previous)
            if (diff > LUMINANCE_THRESHOLD) {
                Log.d(TAG, "Mouvement caméra détecté (diff=$diff)")
                triggerWake()
            }
        }
        lastLuminance = avgLuminance

        imageProxy.close()
    }

    // ---------- Accéléromètre : détection de vibration/secousse ----------

    private fun startAccelerometer() {
        val sensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val magnitude = sqrt((x * x + y * y + z * z).toDouble())

        if (magnitude > SHAKE_THRESHOLD) {
            Log.d(TAG, "Vibration détectée (magnitude=$magnitude)")
            triggerWake()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // ---------- Réveil de l'écran ----------

    private fun triggerWake() {
        val wakeLock = powerManager.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "motionwake:wake"
        )
        // acquire(timeout) relâche automatiquement le wakelock après ce délai.
        // L'écran reste ensuite allumé grâce au SCREEN_OFF_TIMEOUT fixé à 15s,
        // et toute interaction tactile réinitialise ce délai nativement côté Android.
        wakeLock.acquire(3000)
    }

    // ---------- Notification obligatoire pour un foreground service ----------

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "MotionWake actif",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("MotionWake")
            .setContentText("Surveillance mouvement/vibration active")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()
    }
}
