package com.amatchstudio.code.ide

import com.amatchstudio.code.i18n.tr
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.amatchstudio.code.MainActivity
import com.amatchstudio.code.R

/** Mantém o processo da app vivo enquanto houver terminais abertos, para um agente poder trabalhar em segundo plano. */
class TerminalKeepAliveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, tr("Terminais abertos"), NotificationManager.IMPORTANCE_LOW),
            )
        }
        val count = intent?.getIntExtra(COUNT, 1) ?: 1
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        startForeground(
            NOTIFICATION,
            NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(tr("AMATCH Studio Code"))
                .setContentText(tr(if (count == 1) "1 terminal aberto" else "$count terminais abertos"))
                .setContentIntent(open)
                .setOngoing(true)
                .build(),
        )
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "terminal_sessions"
        private const val COUNT = "count"
        private const val NOTIFICATION = 4107

        fun update(context: Context, sessions: Int) {
            val intent = Intent(context, TerminalKeepAliveService::class.java).putExtra(COUNT, sessions)
            // Em segundo plano o Android pode recusar o arranque; o terminal continua a funcionar sem o serviço.
            runCatching {
                if (sessions > 0) ContextCompat.startForegroundService(context, intent) else context.stopService(intent)
            }
        }
    }
}
