package com.jasondam.batterypowermonitor.engine

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.jasondam.batterypowermonitor.MainActivity
import com.jasondam.batterypowermonitor.R
import com.jasondam.batterypowermonitor.domain.BatteryAlertType

/**
 * v3.11: Kênh thông báo + chuông riêng cho cảnh báo bảo vệ pin
 * (đạt 80–85%, quá nhiệt >42°C, củ sạc tụt về 5V). Hoạt động cho cả 3 chế độ.
 */
object BatteryAlertNotifier {
    private const val ALERT_CHANNEL_ID = "battery_protection_alerts_channel"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(ALERT_CHANNEL_ID) != null) return
        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttr = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val channel = NotificationChannel(
            ALERT_CHANNEL_ID,
            context.getString(R.string.alert_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.alert_channel_desc)
            enableVibration(true)
            setSound(soundUri, audioAttr)
        }
        nm.createNotificationChannel(channel)
    }

    fun notify(
        context: Context,
        type: BatteryAlertType,
        levelPercent: Int,
        temperatureC: Float,
        targetPercent: Int,
    ): String {
        ensureChannel(context)
        val (title, body, notifId) = when (type) {
            BatteryAlertType.CHARGE_LIMIT_REACHED -> Triple(
                context.getString(R.string.alert_charge_limit_title, levelPercent),
                context.getString(R.string.alert_charge_limit_body, targetPercent),
                2001
            )
            BatteryAlertType.OVERHEAT -> Triple(
                context.getString(R.string.alert_overheat_title, String.format("%.1f°C", temperatureC)),
                context.getString(R.string.alert_overheat_body),
                2002
            )
            BatteryAlertType.DROPPED_TO_5V -> Triple(
                context.getString(R.string.alert_drop_5v_title),
                context.getString(R.string.alert_drop_5v_body),
                2003
            )
        }

        val openIntent = Intent(context, MainActivity::class.java)
        val pendingOpen = PendingIntent.getActivity(
            context, notifId, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(pendingOpen)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        runCatching { nm?.notify(notifId, notif) }

        // Phát thêm âm báo ngắn (phòng trường hợp đang mở app hoặc tắt thông báo).
        runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            RingtoneManager.getRingtone(context, uri)?.play()
        }

        return "$title — $body"
    }
}
