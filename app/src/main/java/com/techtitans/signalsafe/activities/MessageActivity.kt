package com.techtitans.signalsafe.activities

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.techtitans.signalsafe.R
import com.techtitans.signalsafe.communication.BleMeshService
import com.techtitans.signalsafe.database.SignalSafeDbHelper
import com.techtitans.signalsafe.databinding.ActivityMessageBinding
import com.techtitans.signalsafe.databinding.ItemMessageBinding
import com.techtitans.signalsafe.location.OfflineLocationHelper
import com.techtitans.signalsafe.models.DeliveryStatus
import com.techtitans.signalsafe.models.Message
import com.techtitans.signalsafe.utils.Constants
import com.techtitans.signalsafe.utils.PermissionHelper
import com.techtitans.signalsafe.voice.VoiceAssistantManager
import com.techtitans.signalsafe.voice.VoiceCommand
import java.text.SimpleDateFormat
import java.util.*

class MessageActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMessageBinding
    private lateinit var adapter: MessageAdapter
    private lateinit var voiceAssistant: VoiceAssistantManager
    private val messages = mutableListOf<Message>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            loadMessages()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMessageBinding.inflate(layoutInflater)
        setContentView(binding.root)

        adapter = MessageAdapter(messages)
        binding.rvMessages.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        binding.rvMessages.adapter = adapter

        voiceAssistant = VoiceAssistantManager(
            context = this,
            onCommand = { cmd ->
                when (cmd) {
                    is VoiceCommand.SendMessage -> binding.etMessage.setText(cmd.text)
                    is VoiceCommand.Dictation -> binding.etMessage.setText(cmd.text)
                    is VoiceCommand.SendSos -> sendOfflineMessage("VOICE SOS: ${cmd.note}", isSos = true)
                    else -> {}
                }
            },
            onStatus = { status ->
                Toast.makeText(this, status, Toast.LENGTH_SHORT).show()
            }
        )

        binding.btnSend.setOnClickListener {
            val text = binding.etMessage.text.toString().trim()
            if (text.isNotEmpty()) {
                sendOfflineMessage(text, isSos = false)
                binding.etMessage.text.clear()
            }
        }

        binding.btnAttachLocation.setOnClickListener {
            if (!OfflineLocationHelper.isLocationEnabled(this)) {
                Toast.makeText(this, "Turn ON Phone Location (GPS) first", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            Toast.makeText(this, "Getting offline GPS...", Toast.LENGTH_SHORT).show()
            OfflineLocationHelper.requestFreshCoordinates(this) { coords ->
                val locText = if (coords != null) {
                    "My Offline GPS: ${OfflineLocationHelper.formatCoordinates(coords.first, coords.second)}"
                } else {
                    "Offline GPS unavailable (move near window/open sky)"
                }
                sendOfflineMessage(locText, isSos = false, lat = coords?.first, lon = coords?.second)
            }
        }

        binding.btnMicInput.setOnClickListener {
            if (PermissionHelper.hasAudioPermission(this)) {
                voiceAssistant.startListening()
            } else {
                Toast.makeText(this, "Grant Microphone permission first", Toast.LENGTH_SHORT).show()
            }
        }

        loadMessages()
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter().apply {
            addAction(Constants.ACTION_MESSAGE_RECEIVED)
            addAction(Constants.ACTION_MESSAGE_STATUS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(receiver, filter)
        }
        loadMessages()
    }

    override fun onPause() {
        super.onPause()
        unregisterReceiver(receiver)
    }

    override fun onDestroy() {
        voiceAssistant.destroy()
        super.onDestroy()
    }

    private fun sendOfflineMessage(
        text: String,
        isSos: Boolean,
        lat: Double? = null,
        lon: Double? = null
    ) {
        val service = BleMeshService.instance
        if (service == null) {
            BleMeshService.start(this)
            Toast.makeText(this, "Starting offline mesh... tap Send again", Toast.LENGTH_SHORT).show()
            return
        }
        val msg = service.sendMessage(content = text, isSos = isSos, lat = lat, lon = lon)
        if (msg.status == DeliveryStatus.PENDING) {
            Toast.makeText(this, "Queued — waiting for nearby receiver to connect", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Sent to nearby device ✓", Toast.LENGTH_SHORT).show()
        }
        loadMessages()
    }

    private fun loadMessages() {
        val db = SignalSafeDbHelper.getInstance(this)
        messages.clear()
        messages.addAll(db.getAllMessages())
        adapter.notifyDataSetChanged()
        if (messages.isNotEmpty()) {
            binding.rvMessages.scrollToPosition(messages.size - 1)
        }
        val latestIn = messages.lastOrNull { it.isIncoming }
        binding.tvReceivedMessageBox.text = if (latestIn != null) {
            val tag = if (latestIn.isSos) "[SOS] " else ""
            "$tag${latestIn.senderName}: ${latestIn.content}"
        } else {
            "Waiting for incoming message..."
        }
    }

    class MessageAdapter(private val items: List<Message>) :
        RecyclerView.Adapter<MessageAdapter.VH>() {

        private val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())

        class VH(val b: ItemMessageBinding) : RecyclerView.ViewHolder(b.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemMessageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val msg = items[position]
            val ctx = holder.itemView.context
            val lp = holder.b.bubbleLayout.layoutParams as LinearLayout.LayoutParams
            lp.gravity = if (msg.isIncoming) Gravity.START else Gravity.END
            holder.b.bubbleLayout.layoutParams = lp

            val bgRes = when {
                msg.isSos -> R.drawable.bg_bubble_out
                msg.isIncoming -> R.drawable.bg_bubble_in
                else -> R.drawable.bg_bubble_out
            }
            holder.b.bubbleLayout.setBackgroundResource(bgRes)
            val isDarkBubble = !msg.isIncoming || msg.isSos
            val textColor = ContextCompat.getColor(
                ctx,
                if (isDarkBubble) android.R.color.white else R.color.ss_ink
            )
            val metaColor = ContextCompat.getColor(
                ctx,
                if (isDarkBubble) R.color.ss_sos_outer else R.color.ss_text_secondary
            )
            holder.b.tvSender.setTextColor(
                ContextCompat.getColor(ctx, if (isDarkBubble) R.color.ss_amber else R.color.ss_primary)
            )
            holder.b.tvContent.setTextColor(textColor)
            holder.b.tvMeta.setTextColor(metaColor)
            holder.b.tvSender.text = if (msg.isIncoming) msg.senderName else "You"
            holder.b.tvContent.text = if (msg.latitude != null && msg.longitude != null) {
                "${msg.content}\n[GPS: ${OfflineLocationHelper.formatCoordinates(msg.latitude, msg.longitude)}]"
            } else {
                msg.content
            }

            val statusText = if (msg.isIncoming) {
                "Received"
            } else {
                when (msg.status) {
                    DeliveryStatus.PENDING -> "Queued"
                    DeliveryStatus.SENT -> "Sent ✓"
                    DeliveryStatus.DELIVERED -> "Delivered ✓✓"
                    DeliveryStatus.FAILED -> "Failed"
                }
            }
            holder.b.tvMeta.text = "${fmt.format(Date(msg.timestamp))} • $statusText"
        }
    }
}
