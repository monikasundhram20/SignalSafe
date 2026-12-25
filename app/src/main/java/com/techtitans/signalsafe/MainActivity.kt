package com.techtitans.signalsafe

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.techtitans.signalsafe.activities.BluetoothPermissionActivity
import com.techtitans.signalsafe.activities.HomeActivity
import com.techtitans.signalsafe.communication.BleMeshService
import com.techtitans.signalsafe.utils.PermissionHelper

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (PermissionHelper.hasAllCorePermissions(this)) {
            BleMeshService.start(this)
            startActivity(Intent(this, HomeActivity::class.java))
        } else {
            startActivity(Intent(this, BluetoothPermissionActivity::class.java))
        }
        finish()
    }
}
