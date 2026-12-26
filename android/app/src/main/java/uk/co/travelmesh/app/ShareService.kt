package uk.co.travelmesh.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Keeps sharing your location while the screen is off.
 * It sends exactly what the web app sends: AES-GCM encrypted JSON on the same ntfy.sh topic,
 * so whoever follows your link sees no difference. The key never leaves the phone except inside the link you sent.
 */
class ShareService : Service(), LocationListener {

    companion object {
        const val ACTION_START = "uk.co.travelmesh.app.SHARE_START"
        const val ACTION_STOP = "uk.co.travelmesh.app.SHARE_STOP"
        private const val CH = "sharing"
        private const val NOTE = 7
        private const val PREFS = "share"
        private const val NTFY = "https://ntfy.sh/"

        /** Same rules as the web app: at most once a minute while moving (30 m+), and every 5 minutes anyway. */
        private const val MOVE_M = 30f
        private const val MOVE_MS = 60_000L
        private const val BEAT_MS = 300_000L

        fun seal(key64: String, json: String): String {
            val key = Base64.decode(key64.replace('-', '+').replace('_', '/').let { it + "=".repeat((4 - it.length % 4) % 4) }, Base64.DEFAULT)
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            val ct = c.doFinal(json.toByteArray(Charsets.UTF_8))
            return Base64.encodeToString(iv + ct, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        }

        fun stop(ctx: Context) = ctx.startService(Intent(ctx, ShareService::class.java).setAction(ACTION_STOP))
    }

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var topic = ""; private var key = ""; private var name = ""; private var exp = 0L
    private var last: Location? = null; private var sentAt = 0L; private var sentLoc: Location? = null

    private val beat = object : Runnable {
        override fun run() {
            if (exp > 0 && System.currentTimeMillis() > exp) { finish(true); return }
            tick(false); main.postDelayed(this, 20_000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val p = getSharedPreferences(PREFS, MODE_PRIVATE)
        if (intent?.action == ACTION_STOP) { finish(false); return START_NOT_STICKY }
        if (intent?.action == ACTION_START) {
            p.edit().putString("t", intent.getStringExtra("t")).putString("k", intent.getStringExtra("k"))
                .putString("n", intent.getStringExtra("n") ?: "").putLong("exp", intent.getLongExtra("exp", 0L)).apply()
        }
        topic = p.getString("t", "") ?: ""; key = p.getString("k", "") ?: ""; name = p.getString("n", "") ?: ""; exp = p.getLong("exp", 0L)
        if (!topic.matches(Regex("^tm[a-z0-9]{20,}$")) || key.length < 40 || (exp > 0 && System.currentTimeMillis() > exp)) { finish(false); return START_NOT_STICKY }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) { finish(false); return START_NOT_STICKY }

        val n = note()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) else startForeground(NOTE, n)
        listen()
        main.removeCallbacks(beat); main.post(beat)
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun listen() {
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        lm.removeUpdates(this)
        for (prov in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try { if (lm.isProviderEnabled(prov)) lm.requestLocationUpdates(prov, 15_000L, 0f, this, Looper.getMainLooper()) } catch (_: Exception) {}
        }
        for (prov in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try { lm.getLastKnownLocation(prov)?.let { if (last == null || it.time > last!!.time) last = it } } catch (_: Exception) {}
        }
    }

    override fun onLocationChanged(loc: Location) {
        val l = last
        // prefer the more accurate fix when two arrive close together
        if (l == null || loc.time - l.time > 10_000 || loc.accuracy <= l.accuracy) last = loc
        tick(sentLoc == null)
    }

    @Deprecated("Deprecated in Java") override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    private fun tick(force: Boolean) {
        val p = last ?: return
        val now = System.currentTimeMillis()
        val moved = sentLoc?.distanceTo(p) ?: 1e9f
        if (force || (moved > MOVE_M && now - sentAt > MOVE_MS) || now - sentAt > BEAT_MS) {
            sentAt = now; sentLoc = p
            val o = JSONObject().put("la", Math.round(p.latitude * 1e5) / 1e5).put("lo", Math.round(p.longitude * 1e5) / 1e5)
                .put("acc", Math.round(p.accuracy)).put("t", now).put("n", name).put("exp", exp)
            send(o.toString())
        }
    }

    private fun send(json: String, after: (() -> Unit)? = null) {
        val t = topic; val k = key
        io.execute {
            try {
                val body = seal(k, json).toByteArray()
                val c = URL(NTFY + t).openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15000; c.readTimeout = 15000
                c.setRequestProperty("Cache", "yes"); c.setRequestProperty("User-Agent", "TravelMesh-Android/1.1")
                c.outputStream.use { it.write(body) }
                c.responseCode; c.disconnect()
            } catch (_: Exception) {}
            after?.let { main.post(it) }
        }
    }

    private fun finish(expired: Boolean) {
        main.removeCallbacks(beat)
        try { (getSystemService(LOCATION_SERVICE) as LocationManager).removeUpdates(this) } catch (_: Exception) {}
        val done = {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().clear().apply()
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
            stopSelf()
        }
        if (topic.isNotEmpty() && key.isNotEmpty()) send(JSONObject().put("stop", 1).put("t", System.currentTimeMillis()).put("n", name).toString(), done) else done()
    }

    override fun onDestroy() { main.removeCallbacks(beat); super.onDestroy() }

    private fun note(): Notification {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CH, "Location sharing", NotificationManager.IMPORTANCE_LOW).apply { description = "Shown while TravelMesh is sharing your location" })
        val stopPi = PendingIntent.getService(this, 1, Intent(this, ShareService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val openPi = PendingIntent.getActivity(this, 2, Intent(Intent.ACTION_VIEW, Uri.parse("https://travelmesh.co.uk/app/")).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val until = if (exp > 0) " until " + SimpleDateFormat("HH:mm", Locale.UK).format(Date(exp)) else ""
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else @Suppress("DEPRECATION") Notification.Builder(this)
        return b.setSmallIcon(R.drawable.ic_share_note)
            .setContentTitle("Sharing your location$until")
            .setContentText("Anyone with your TravelMesh link can see where you are. Tap Stop to end.")
            .setOngoing(true).setContentIntent(openPi)
            .addAction(Notification.Action.Builder(null, "Stop", stopPi).build())
            .build()
    }
}
