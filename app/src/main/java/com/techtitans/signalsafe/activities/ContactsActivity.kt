package com.techtitans.signalsafe.activities

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.techtitans.signalsafe.database.SignalSafeDbHelper
import com.techtitans.signalsafe.databinding.ActivityContactsBinding
import com.techtitans.signalsafe.models.EmergencyContact

class ContactsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityContactsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityContactsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnAddContact.setOnClickListener {
            val name = binding.etContactName.text.toString().trim()
            val dev = binding.etContactDevice.text.toString().trim()
            if (name.isEmpty() || dev.isEmpty()) {
                Toast.makeText(this, "Enter both name and device ID", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            SignalSafeDbHelper.getInstance(this).insertContact(EmergencyContact(name = name, deviceId = dev))
            binding.etContactName.text.clear()
            binding.etContactDevice.text.clear()
            refreshContacts()
        }

        refreshContacts()
    }

    private fun refreshContacts() {
        val list = SignalSafeDbHelper.getInstance(this).getAllContacts()
        binding.tvContactsList.text = if (list.isEmpty()) {
            "No emergency contacts saved yet."
        } else {
            list.joinToString("\n\n") { "• ${it.name} (${it.deviceId})" }
        }
    }
}
