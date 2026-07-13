package com.matzuka.app.alert

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.app.Notification
import com.matzuka.app.R
import com.matzuka.app.app.MainActivity

class AlertNotificationFactory(private val context: Context) : AlertNotifier {
    override fun show(incidentId: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "זיהוי מצוקה", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null); enableVibration(false); setShowBadge(false)
        })
        val open = PendingIntent.getActivity(context, 903, Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val cancel = action(AlertActionReceiver.ACTION_CANCEL, incidentId, 904)
        val escalate = action(AlertActionReceiver.ACTION_ESCALATE, incidentId, 905)
        manager.notify(NOTIFICATION_ID, Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield).setContentTitle("זוהתה קריאת מצוקה")
            .setContentText("פתחו את האפליקציה כדי לבטל או להזעיק עזרה").setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "אני בסדר", cancel).build())
            .addAction(Notification.Action.Builder(null, "הזעק עזרה עכשיו", escalate).build())
            .setCategory(Notification.CATEGORY_ALARM).setOngoing(true).setOnlyAlertOnce(true).build())
    }

    override fun cancel() { context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID) }

    private fun action(action: String, incidentId: String, requestCode: Int): PendingIntent = PendingIntent.getBroadcast(
        context,
        requestCode,
        Intent(context, AlertActionReceiver::class.java).setAction(action)
            .putExtra(AlertActionReceiver.EXTRA_INCIDENT_ID, incidentId),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object { const val CHANNEL_ID = "sos_detection_silent_v3"; const val NOTIFICATION_ID = 903 }
}
