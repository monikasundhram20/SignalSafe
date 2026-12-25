package com.techtitans.signalsafe.activities

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.techtitans.signalsafe.communication.BleMeshService
import com.techtitans.signalsafe.databinding.ActivityPermissionBinding
import com.techtitans.signalsafe.utils.PermissionHelper

class BluetoothPermissionActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPermissionBinding

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (PermissionHelper.hasAllCorePermissions(this)) {
            BleMeshService.start(this)
            startActivity(Intent(this, HomeActivity::class.java))
            finish()
        } else {
            Toast.makeText(this, "Bluetooth & Location permissions are needed for offline messaging", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPermissionBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnGrantPermissions.setOnClickListener {
            permissionLauncher.launch(PermissionHelper.getRequiredPermissions())
        }
    }
}
