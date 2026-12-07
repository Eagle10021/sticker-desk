package io.github.eagle10021.stickerlauncher

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Bundle
import android.util.Log

/** Debug builds only: posts sample notifications so that the capsule's cards can be checked. */
class DemoNotifyActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("loud", "Demo messages", NotificationManager.IMPORTANCE_HIGH))
        manager.createNotificationChannel(NotificationChannel("quiet", "Demo activities", NotificationManager.IMPORTANCE_LOW))
        val demo = Bundle().apply { putBoolean("capsule.demo", true) }
        fun builder(channel: String) = Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_bell).addExtras(demo)
        when (intent.getStringExtra("kind")) {
            "message" -> {
                val reply = PendingIntent.getBroadcast(this, 1, Intent(this, DemoReply::class.java), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                val action = Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_send), "Reply", reply)
                    .addRemoteInput(RemoteInput.Builder("text").build()).build()
                val read = Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_check), "Mark read", reply).build()
                manager.notify(1, builder("loud").setContentTitle("Sam").setContentText("Are we still on for tonight? Bring the long cable if you can.")
                    .addAction(action).addAction(read).build())
            }
            "download" -> manager.notify(2, builder("quiet").setContentTitle("big-file.zip").setContentText("12 MB of 40 MB")
                .setOngoing(true).setProgress(100, intent.getIntExtra("percent", 30), false).build())
            "downloaded" -> manager.cancel(2)
            "timer" -> manager.notify(3, builder("quiet").setContentTitle("Tea").setContentText("Timer").setOngoing(true).setShowWhen(true)
                .setUsesChronometer(true).setChronometerCountDown(true).setWhen(System.currentTimeMillis() + 240_000).build())
            "clear" -> manager.cancelAll()
        }
        finish()
    }
}

class DemoReply : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Log.i("CapsuleDemo", "reply: " + RemoteInput.getResultsFromIntent(intent)?.getCharSequence("text"))
    }
}
