package com.kazegear5.motionwake

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private var running = false

    private val cameraPermissionLauncher =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                checkWriteSettingsThenStart()
            } else {
                findViewById<TextView>(R.id.statusText).text =
                    "Permission caméra refusée, impossible de démarrer"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val button = findViewById<Button>(R.id.toggleButton)
        button.setOnClickListener {
            if (!running) {
                requestCameraThenStart()
            } else {
                stopService(Intent(this, MotionWakeService::class.java))
                running = false
                updateUi()
            }
        }
        updateUi()
    }

    private fun requestCameraThenStart() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            checkWriteSettingsThenStart()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun checkWriteSettingsThenStart() {
        if (!Settings.System.canWrite(this)) {
            // Nécessaire pour fixer le délai d'extinction d'écran à 15s automatiquement.
            findViewById<TextView>(R.id.statusText).text =
                "Autorise \"Modifier les paramètres système\" dans l'écran qui s'ouvre, puis relance"
            val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
            intent.data = Uri.parse("package:$packageName")
            startActivity(intent)
            return
        }
        startServiceReal()
    }

    private fun startServiceReal() {
        ContextCompat.startForegroundService(this, Intent(this, MotionWakeService::class.java))
        running = true
        updateUi()
    }

    private fun updateUi() {
        findViewById<TextView>(R.id.statusText).text =
            if (running) "Service actif" else "Service arrêté"
        findViewById<Button>(R.id.toggleButton).text =
            if (running) "Arrêter" else "Démarrer"
    }
}
