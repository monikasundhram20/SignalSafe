package com.techtitans.signalsafe.activities

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.techtitans.signalsafe.R
import com.techtitans.signalsafe.communication.BleMeshService
import com.techtitans.signalsafe.database.SignalSafeDbHelper
import com.techtitans.signalsafe.databinding.ActivityHomeBinding
import com.techtitans.signalsafe.location.OfflineLocationHelper
import com.techtitans.signalsafe.utils.Constants
import com.techtitans.signalsafe.utils.PermissionHelper
import com.techtitans.signalsafe.voice.VoiceAssistantManager
import com.techtitans.signalsafe.voice.VoiceCommand

class HomeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHomeBinding
    private lateinit var voiceAssistant: VoiceAssistantManager

    private val meshReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Constants.ACTION_CONNECTION_STATE, Constants.ACTION_PEER_LIST_UPDATED -> updateStatus()
                Constants.ACTION_MESSAGE_RECEIVED -> {
                    val sender = intent.getStringExtra("sender_name") ?: "Peer"
                    val content = intent.getStringExtra("content") ?: ""
                    val isSos = intent.getBooleanExtra("is_sos", false)
                    updateLatestReceivedMessage()
                    val prefs = getSharedPreferences(Constants.PREFS_NAME, MODE_PRIVATE)
                    if (prefs.getBoolean(Constants.KEY_AUTO_TTS, true)) {
                        val prefix = if (isSos) "Emergency SOS from $sender: " else "New message from $sender: "
                        voiceAssistant.speak(prefix + content)
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        BleMeshService.start(this)

        val prefs = getSharedPreferences(Constants.PREFS_NAME, MODE_PRIVATE)
        binding.switchAutoTts.isChecked = prefs.getBoolean(Constants.KEY_AUTO_TTS, true)
        binding.switchMeshRelay.isChecked = prefs.getBoolean(Constants.KEY_RELAY_ENABLED, true)

        binding.switchAutoTts.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(Constants.KEY_AUTO_TTS, isChecked).apply()
        }
        binding.switchMeshRelay.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(Constants.KEY_RELAY_ENABLED, isChecked).apply()
        }

        voiceAssistant = VoiceAssistantManager(
            context = this,
            onCommand = { cmd -> handleVoiceCommand(cmd) },
            onStatus = { status -> binding.tvVoiceStatus.text = status }
        )

        binding.btnVoiceAssistant.setOnClickListener {
            if (PermissionHelper.hasAudioPermission(this)) {
                voiceAssistant.startListening()
            } else {
                Toast.makeText(this, "Microphone permission required for Voice Assistant", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnQuickSos.setOnClickListener {
            startActivity(Intent(this, SOSActivity::class.java))
        }
        binding.btnQuickMedical.setOnClickListener { sendQuickIncident("MEDICAL EMERGENCY! Need medical help.") }
        binding.btnQuickFire.setOnClickListener { sendQuickIncident("FIRE EMERGENCY! Immediate help needed.") }
        binding.btnQuickAccident.setOnClickListener { sendQuickIncident("ACCIDENT EMERGENCY! Assistance required.") }
        binding.btnQuickFlood.setOnClickListener { sendQuickIncident("FLOOD EMERGENCY! Trapped / need rescue.") }

        binding.btnHistory.setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }

        binding.bottomNav.selectedItemId = R.id.nav_home
        binding.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home -> true
                R.id.nav_chat -> {
                    startActivity(Intent(this, MessageActivity::class.java))
                    true
                }
                R.id.nav_nearby -> {
                    startActivity(Intent(this, NearbyDevicesActivity::class.java))
                    true
                }
                R.id.nav_contacts -> {
                    startActivity(Intent(this, ContactsActivity::class.java))
                    true
                }
                else -> false
            }
        }

        updateStatus()
    }

    private fun sendQuickIncident(message: String) {
        val coords = OfflineLocationHelper.getLastKnownCoordinates(this)
        BleMeshService.instance?.sendMessage(
            content = message,
            isSos = true,
            lat = coords?.first,
            lon = coords?.second
        )
        Toast.makeText(this, "Emergency alert broadcast!", Toast.LENGTH_SHORT).show()
        voiceAssistant.speak("Emergency alert broadcast sent.")
    }

    override fun onResume() {
        super.onResume()
        binding.bottomNav.selectedItemId = R.id.nav_home
        val filter = IntentFilter().apply {
            addAction(Constants.ACTION_CONNECTION_STATE)
            addAction(Constants.ACTION_PEER_LIST_UPDATED)
            addAction(Constants.ACTION_MESSAGE_RECEIVED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(meshReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(meshReceiver, filter)
        }
        updateStatus()
    }

    override fun onPause() {
        super.onPause()
        unregisterReceiver(meshReceiver)
    }

    override fun onDestroy() {
        voiceAssistant.destroy()
        super.onDestroy()
    }

    private fun updateStatus() {
        val service = BleMeshService.instance
        val connected = service?.getConnectedCount() ?: 0
        val discovered = service?.getPeers()?.size ?: 0
        binding.tvMeshStatus.text = "Offline Mesh • $connected Connected ($discovered Nearby)"
        updateLatestReceivedMessage()
    }

    private fun updateLatestReceivedMessage() {
        val latest = SignalSafeDbHelper.getInstance(this).getLatestIncomingMessage()
        binding.tvReceivedMessage.text = if (latest != null) {
            val tag = if (latest.isSos) "[SOS] " else ""
            "$tag${latest.senderName}: ${latest.content}"
        } else {
            "No received messages yet."
        }
    }

    private fun handleVoiceCommand(cmd: VoiceCommand) {
        when (cmd) {
            is VoiceCommand.SendSos -> {
                val coords = OfflineLocationHelper.getLastKnownCoordinates(this)
                BleMeshService.instance?.sendMessage(
                    content = "VOICE SOS: ${cmd.note}",
                    isSos = true,
                    lat = coords?.first,
                    lon = coords?.second
                )
                voiceAssistant.speak("Emergency SOS broadcast sent to nearby devices.")
            }
            is VoiceCommand.SendMessage -> {
                BleMeshService.instance?.sendMessage(content = cmd.text)
                voiceAssistant.speak("Message sent: ${cmd.text}")
            }
            is VoiceCommand.ReadLastMessage -> {
                val latest = SignalSafeDbHelper.getInstance(this).getLatestIncomingMessage()
                if (latest != null) {
                    voiceAssistant.speak("From ${latest.senderName}: ${latest.content}")
                } else {
                    voiceAssistant.speak("No incoming messages yet.")
                }
            }
            is VoiceCommand.ScanDevices -> {
                BleMeshService.instance?.startScanning()
                voiceAssistant.speak("Scanning for nearby SignalSafe devices.")
                startActivity(Intent(this, NearbyDevicesActivity::class.java))
            }
            is VoiceCommand.StopAction -> voiceAssistant.stopSpeaking()
            is VoiceCommand.Dictation -> {
                BleMeshService.instance?.sendMessage(content = cmd.text)
                voiceAssistant.speak("Sent: ${cmd.text}")
            }
        }
    }
}
