package io.github.charlesmmorais.ronco.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import io.github.charlesmmorais.ronco.R
import io.github.charlesmmorais.ronco.RoncoApp
import io.github.charlesmmorais.ronco.session.ConnState
import io.github.charlesmmorais.ronco.ui.MainActivity
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Mantém o app vivo enquanto conectado ao carro (tela apagada, outro app em primeiro plano). */
class ObdService : LifecycleService() {
    private val channel = "ronco_conexao"

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(
            NotificationChannel(channel, "Conexão com o carro", NotificationManager.IMPORTANCE_LOW)
        )
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        ServiceCompat.startForeground(this, 1, build("Conectado ao carro"), type)
        val session = (application as RoncoApp).session
        lifecycleScope.launch {
            combine(session.state, session.trip, session.insights) { s, t, i -> Triple(s, t, i) }.collect { (s, t, i) ->
                if (s !is ConnState.Connected && s !is ConnState.Connecting) { stopSelf(); return@collect }
                val text = i.firstOrNull()?.title
                    ?: t?.let { "Viagem: %.1f km · %s".format(it.distanceKm, it.kmPerLiter?.let { k -> "%.1f km/L".format(k) } ?: "—") }
                    ?: "Lendo o carro"
                nm.notify(1, build(text))
            }
        }
        return START_NOT_STICKY
    }

    private fun build(text: String): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_stat_ronco)
            .setContentTitle("Ronco")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }
}
