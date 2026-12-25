package com.techtitans.signalsafe.activities

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.techtitans.signalsafe.database.SignalSafeDbHelper
import com.techtitans.signalsafe.databinding.ActivityHistoryBinding
import java.text.SimpleDateFormat
import java.util.*

class HistoryActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHistoryBinding
    private val fmt = SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHistoryBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnClearHistory.setOnClickListener {
            SignalSafeDbHelper.getInstance(this).clearMessages()
            refreshHistory()
        }
        refreshHistory()
    }

    private fun refreshHistory() {
        val msgs = SignalSafeDbHelper.getInstance(this).getAllMessages().reversed()
        binding.tvHistoryLog.text = if (msgs.isEmpty()) {
            "No offline messages or SOS alerts recorded yet."
        } else {
            msgs.joinToString("\n\n") { m ->
                val dir = if (m.isIncoming) "IN (${m.senderName})" else "OUT (${m.status.name})"
                val tag = if (m.isSos) "[SOS] " else ""
                "${fmt.format(Date(m.timestamp))} • $dir\n$tag${m.content}"
            }
        }
    }
}
