package com.techtitans.signalsafe.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.techtitans.signalsafe.R
import com.techtitans.signalsafe.activities.MessageActivity
import com.techtitans.signalsafe.activities.SOSActivity
import com.techtitans.signalsafe.models.Message
import com.techtitans.signalsafe.utils.Constants

object EmergencyNotification {

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(NotificationManager::class.java)

            val serviceChannel = NotificationChannel(
                Constants.CHANNEL_SERVICE,
                "SignalSafe Offline Mesh",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps offline Bluetooth & Wi-Fi Direct receiver active"
            }

            val msgChannel = NotificationChannel(
                Constants.CHANNEL_MESSAGES,
                "Offline Messages",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifications for incoming offline messages"
            }

            val sosChannel = NotificationChannel(
                Constants.CHANNEL_EMERGENCY,
                "Emergency SOS Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Urgent SOS alerts received without internet"
                enableVibration(true)
            }

            nm.createNotificationChannel(serviceChannel)
            nm.createNotificationChannel(msgChannel)
            nm.createNotificationChannel(sosChannel)
        }
    }

    fun showIncomingMessage(context: Context, message: Message) {
        ensureChannels(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val targetClass = if (message.isSos) SOSActivity::class.java else MessageActivity::class.java
        val intent = Intent(context, targetClass).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            message.id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val channelId = if (message.isSos) Constants.CHANNEL_EMERGENCY else Constants.CHANNEL_MESSAGES
        val title = if (message.isSos) "SOS ALERT from ${message.senderName}" else "Message from ${message.senderName}"
        val soundUri = RingtoneManager.getDefaultUri(
            if (message.isSos) RingtoneManager.TYPE_ALARM else RingtoneManager.TYPE_NOTIFICATION
        )

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_signal_safe)
            .setContentTitle(title)
            .setContentText(message.content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message.content))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setSound(soundUri)
            .setContentIntent(pi)
            .build()

        val nm = context.getSystemService(NotificationManager::class.java)
        nm.notify(message.id.hashCode(), notification)

        if (message.isSos) {
            vibrateSos(context)
        }
    }

    private fun vibrateSos(context: Context) {
        val pattern = longArrayOf(0, 300, 150, 300, 150, 600)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(VibratorManager::class.java)
            vm?.defaultVibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } else {
            @Suppress("DEPRECATION")
            val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v?.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                v?.vibrate(pattern, -1)
            }
        }
    }
}
