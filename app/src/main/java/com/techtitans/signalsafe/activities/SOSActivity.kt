package com.techtitans.signalsafe.activities

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import com.techtitans.signalsafe.communication.BleMeshService
import com.techtitans.signalsafe.databinding.ActivitySosBinding
import com.techtitans.signalsafe.location.OfflineLocationHelper

class SOSActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySosBinding
    private var sirenActive = false
    private var toneGenerator: ToneGenerator? = null
    private val handler = Handler(Looper.getMainLooper())

    private val sirenRunnable = object : Runnable {
        override fun run() {
            if (!sirenActive) return
            toneGenerator?.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 450)
            handler.postDelayed(this, 600)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySosBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (!OfflineLocationHelper.isLocationEnabled(this)) {
            binding.tvGpsCoords.text = "Turn ON Phone Location (GPS) in settings"
        } else {
            val cached = OfflineLocationHelper.getLastKnownCoordinates(this)
            if (cached != null) {
                binding.tvGpsCoords.text = "Offline GPS: ${OfflineLocationHelper.formatCoordinates(cached.first, cached.second)}"
            } else {
                binding.tvGpsCoords.text = "Offline GPS: Getting fix (stay near open sky)..."
                OfflineLocationHelper.requestFreshCoordinates(this) { coords ->
                    binding.tvGpsCoords.text = if (coords != null) {
                        "Offline GPS: ${OfflineLocationHelper.formatCoordinates(coords.first, coords.second)}"
                    } else {
                        "Offline GPS: Unavailable indoors — move near window/sky"
                    }
                }
            }
        }

        binding.btnTriggerSos.setOnClickListener {
            val note = binding.etSosNote.text.toString().trim()
            val body = if (note.isNotEmpty()) "SOS EMERGENCY: $note" else "SOS EMERGENCY! Need immediate help."
            val currentCoords = OfflineLocationHelper.getLastKnownCoordinates(this)
            BleMeshService.instance?.sendMessage(
                content = body,
                isSos = true,
                lat = currentCoords?.first,
                lon = currentCoords?.second
            )
            binding.tvSosStatus.text = "SOS Broadcast sent over Offline Mesh!"
        }

        binding.btnToggleSiren.setOnClickListener {
            sirenActive = !sirenActive
            if (sirenActive) {
                toneGenerator = ToneGenerator(AudioManager.STREAM_ALARM, 100)
                handler.post(sirenRunnable)
                binding.btnToggleSiren.text = "Stop Siren Alert"
            } else {
                stopSiren()
                binding.btnToggleSiren.text = "Toggle Loud Siren Alert"
            }
        }
    }

    private fun stopSiren() {
        sirenActive = false
        handler.removeCallbacks(sirenRunnable)
        toneGenerator?.release()
        toneGenerator = null
    }

    override fun onDestroy() {
        stopSiren()
        super.onDestroy()
    }
}
