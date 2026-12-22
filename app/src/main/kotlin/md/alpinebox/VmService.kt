package md.alpinebox

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/** Keeps the process (and QEMU with it) alive while a machine is running. */
class VmService : Service() {
    private var lock: PowerManager.WakeLock? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("vm", "Running machine", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, "vm").setSmallIcon(R.drawable.ic_box)
            .setContentTitle("Alpine box").setContentText("A virtual machine is running").setContentIntent(open).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, note)
        if (lock == null) lock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "alpinebox:vm").apply { acquire(12 * 60 * 60 * 1000L) }
        return START_NOT_STICKY
    }

    override fun onDestroy() { lock?.let { if (it.isHeld) it.release() }; lock = null }
    override fun onBind(intent: Intent?): IBinder? = null
}
