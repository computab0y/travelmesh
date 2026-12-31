package uk.co.travelmesh.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.widget.Toast
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.Constraints
import androidx.work.NetworkType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** Notification channels and small helpers shared by the alerts. */
object Alerts {
    const val CH_REMIND = "remind"
    const val CH_GETOFF = "getoff"
    const val CH_COMMUTE = "commute"

    fun channels(c: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_REMIND, "Time to leave", NotificationManager.IMPORTANCE_HIGH).apply { description = "Reminders you set for when to leave" })
        nm.createNotificationChannel(NotificationChannel(CH_GETOFF, "Get-off alerts", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Buzzes when you're nearly at your stop"; enableVibration(true); vibrationPattern = longArrayOf(0, 400, 200, 400, 200, 800)
        })
        nm.createNotificationChannel(NotificationChannel(CH_COMMUTE, "Delays on my journeys", NotificationManager.IMPORTANCE_HIGH).apply { description = "Problems on lines you travel on, before you leave" })
    }

    fun openApp(c: Context, req: Int): PendingIntent {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://travelmesh.co.uk/app/")).setPackage(c.packageName)
        return PendingIntent.getActivity(c, req, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun canNotify(c: Context) = Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun notify(c: Context, id: Int, ch: String, title: String, text: String, extra: (Notification.Builder) -> Unit = {}) {
        if (!canNotify(c)) return
        channels(c)
        val b = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, ch) else Notification.Builder(c))
            .setSmallIcon(R.drawable.ic_share_note).setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(openApp(c, id))
        extra(b)
        c.getSystemService(NotificationManager::class.java).notify(id, b.build())
    }

    fun get(url: String): String {
        val cn = URL(url).openConnection() as HttpURLConnection
        cn.connectTimeout = 15000; cn.readTimeout = 15000; cn.setRequestProperty("User-Agent", "TravelMesh-Android")
        try { if (cn.responseCode != 200) throw RuntimeException("HTTP " + cn.responseCode); return cn.inputStream.bufferedReader().readText() } finally { cn.disconnect() }
    }
}

/**
 * Opened by the web app: travelmesh://remind, travelmesh://getoff, travelmesh://commute and travelmesh://trip.
 * Asks for the permissions it needs, sets the alert up on the phone itself, then closes.
 */
class AlertsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Commute.dropDaily(this)
        val need = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) need += Manifest.permission.POST_NOTIFICATIONS
        if (intent?.data?.host == "getoff" && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            need += Manifest.permission.ACCESS_FINE_LOCATION; need += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (need.isEmpty()) go() else requestPermissions(need.toTypedArray(), 2)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) { super.onRequestPermissionsResult(code, perms, res); go() }

    private fun go() {
        val u = intent?.data ?: return finish()
        val msg = try {
            when (u.host) {
                "remind" -> Remind.set(this, u.getQueryParameter("t")!!.toLong(), u.getQueryParameter("title") ?: "Time to leave", u.getQueryParameter("body") ?: "")
                "getoff" -> GetOffService.start(this, u.getQueryParameter("la")!!.toDouble(), u.getQueryParameter("lo")!!.toDouble(), u.getQueryParameter("n") ?: "your stop")
                "commute" -> Commute.add(this, u.getQueryParameter("ids")!!, u.getQueryParameter("n") ?: "My journey", u.getQueryParameter("h")!!.toInt(), u.getQueryParameter("m")!!.toInt())
                "calendar" -> {
                    // straight into the phone's calendar app, filled in, so nothing is downloaded
                    val i = Intent(Intent.ACTION_INSERT).setData(android.provider.CalendarContract.Events.CONTENT_URI)
                        .putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, u.getQueryParameter("start")!!.toLong())
                        .putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, u.getQueryParameter("end")!!.toLong())
                        .putExtra(android.provider.CalendarContract.Events.TITLE, (u.getQueryParameter("title") ?: "Journey").take(120))
                        .putExtra(android.provider.CalendarContract.Events.DESCRIPTION, (u.getQueryParameter("desc") ?: "").take(1500))
                        .putExtra(android.provider.CalendarContract.Events.EVENT_LOCATION, (u.getQueryParameter("loc") ?: "").take(120))
                    try { startActivity(i); null } catch (e: android.content.ActivityNotFoundException) { "No calendar app found on this phone." }
                }
                "trip" -> if (u.getQueryParameter("op") == "del") { Trips.remove(this, u.getQueryParameter("id") ?: ""); null } else Trips.add(this, u)
                else -> null
            }
        } catch (e: Exception) { "Couldn't set that up: " + e.message }
        if (msg != null) Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        if (!Alerts.canNotify(this)) Toast.makeText(this, "Notifications are off for TravelMesh, so alerts can't show. Turn them on in Settings › Apps › TravelMesh.", Toast.LENGTH_LONG).show()
        finish()
    }
}

/** "Remind me when to leave": an alarm on the phone, so it works with TravelMesh closed. */
object Remind {
    fun cancel(c: Context, at: Long) {
        val pi = PendingIntent.getBroadcast(c, (at / 1000 % 100000).toInt(), Intent(c, RemindReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE)
        if (pi != null) { c.getSystemService(AlarmManager::class.java).cancel(pi); pi.cancel() }
    }
    fun set(c: Context, at: Long, title: String, body: String, q: String? = null): String {
        if (at < System.currentTimeMillis() - 60_000) return "That time has already passed."
        val i = Intent(c, RemindReceiver::class.java).putExtra("title", title).putExtra("body", body).putExtra("q", q)
        val pi = PendingIntent.getBroadcast(c, (at / 1000 % 100000).toInt(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        c.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        val cal = Calendar.getInstance().apply { timeInMillis = at }
        return "I'll remind you at %02d:%02d.".format(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
    }
}

class RemindReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = 300 + (System.currentTimeMillis() / 1000 % 1000).toInt(); val q = i.getStringExtra("q")
        Alerts.notify(c, id, Alerts.CH_REMIND, i.getStringExtra("title") ?: "Time to leave", i.getStringExtra("body") ?: "") { b -> if (q != null && q.startsWith("?")) b.setContentIntent(Trips.open(c, id, q)) }
    }
}

/** Watches your position on the way and buzzes when you're about 1.2 km from your stop, even with the screen locked. */
class GetOffService : Service(), LocationListener {
    companion object {
        private const val NOTE = 8
        private const val NEAR_M = 1200f
        private const val MAX_MS = 3 * 3600_000L
        fun start(c: Context, la: Double, lo: Double, n: String): String {
            val i = Intent(c, GetOffService::class.java).putExtra("la", la).putExtra("lo", lo).putExtra("n", n)
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
            return "I'll buzz when you're nearly at $n. Works with the screen locked."
        }
    }
    private var dest: Location? = null
    private var name = ""
    private val h = Handler(Looper.getMainLooper())

    override fun onBind(i: Intent?): IBinder? = null

    @SuppressLint("MissingPermission")
    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i?.action == "stop") { stopSelf(); return START_NOT_STICKY }
        Alerts.channels(this)
        name = i?.getStringExtra("n") ?: "your stop"
        dest = Location("d").apply { latitude = i?.getDoubleExtra("la", 0.0) ?: 0.0; longitude = i?.getDoubleExtra("lo", 0.0) ?: 0.0 }
        val stop = PendingIntent.getService(this, 81, Intent(this, GetOffService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, Alerts.CH_GETOFF) else Notification.Builder(this))
            .setSmallIcon(R.drawable.ic_share_note).setContentTitle("Watching for $name").setContentText("I'll buzz when you're nearly there.")
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(Alerts.openApp(this, 80))
            .addAction(Notification.Action.Builder(null, "Stop", stop).build()).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) else startForeground(NOTE, n)
        val lm = getSystemService(LocationManager::class.java)
        try {
            lm.removeUpdates(this)
            for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) if (lm.isProviderEnabled(p)) lm.requestLocationUpdates(p, 20_000L, 50f, this, Looper.getMainLooper())
        } catch (e: SecurityException) { stopSelf() }
        h.removeCallbacksAndMessages(null); h.postDelayed({ stopSelf() }, MAX_MS)
        return START_REDELIVER_INTENT
    }

    override fun onLocationChanged(l: Location) {
        val d = dest ?: return
        val m = l.distanceTo(d)
        if (m < NEAR_M) {
            Alerts.notify(this, 9, Alerts.CH_GETOFF, "Your stop is next", "Get ready to get off for $name (about ${(m / 10).toInt() * 10} m away).") {
                it.setCategory(Notification.CATEGORY_ALARM); if (Build.VERSION.SDK_INT < 26) it.setVibrate(longArrayOf(0, 400, 200, 400, 200, 800))
            }
            stopSelf()
        }
    }

    override fun onDestroy() { try { getSystemService(LocationManager::class.java).removeUpdates(this) } catch (_: Exception) {}; h.removeCallbacksAndMessages(null); super.onDestroy() }
    @Deprecated("needed for old Android") override fun onStatusChanged(p: String?, s: Int, b: Bundle?) {}
    override fun onProviderEnabled(p: String) {}
    override fun onProviderDisabled(p: String) {}
}

/** Journeys you asked TravelMesh to watch. Each is checked in the 90 minutes before you usually leave. */
object Commute {
    private const val PREFS = "commute"
    fun list(c: Context): JSONArray = JSONArray(c.getSharedPreferences(PREFS, 0).getString("j", "[]"))
    private fun save(c: Context, a: JSONArray) = c.getSharedPreferences(PREFS, 0).edit().putString("j", a.toString()).apply()

    fun add(c: Context, ids: String, n: String, h: Int, m: Int): String {
        require(ids.matches(Regex("^[a-z0-9,-]{2,300}$"))) { "bad lines" }
        val a = list(c); val out = JSONArray()
        for (k in 0 until a.length()) { val o = a.getJSONObject(k); if (o.getString("n") != n) out.put(o) }
        out.put(JSONObject().put("ids", ids).put("n", n).put("h", h).put("m", m))
        while (out.length() > 10) out.remove(0)
        save(c, out); schedule(c)
        return "I'll check %s every day before %02d:%02d and tell you about any problems.".format(n, h, m)
    }

    fun remove(c: Context, n: String) {
        val a = list(c); val out = JSONArray()
        for (k in 0 until a.length()) { val o = a.getJSONObject(k); if (o.getString("n") != n) out.put(o) }
        save(c, out)
        if (out.length() == 0) WorkManager.getInstance(c).cancelUniqueWork("commute")
    }

    /** 1.6: daily alerts are gone (you asked for a reminder on the day instead), so clear any set up before. */
    fun dropDaily(c: Context) {
        val p = c.getSharedPreferences(PREFS, 0)
        if (p.getBoolean("dropped16", false)) return
        p.edit().putString("j", "[]").putBoolean("dropped16", true).apply()
        WorkManager.getInstance(c).cancelUniqueWork("commute")
    }

    fun schedule(c: Context) {
        val req = PeriodicWorkRequestBuilder<CommuteWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(c).enqueueUniquePeriodicWork("commute", ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    /** Minutes until the next time hh:mm comes round (0..1439). */
    fun minsUntil(nowH: Int, nowM: Int, h: Int, m: Int) = ((h * 60 + m) - (nowH * 60 + nowM) + 1440) % 1440

    /** Problems from TfL's status JSON: one line per affected line, good service left out. */
    fun problems(json: String): List<String> {
        val a = JSONArray(json); val out = ArrayList<String>()
        for (k in 0 until a.length()) {
            val l = a.getJSONObject(k); val st = l.optJSONArray("lineStatuses") ?: continue
            for (j in 0 until st.length()) {
                val s = st.getJSONObject(j); if (s.optInt("statusSeverity", 10) >= 10) continue
                val r = s.optString("reason").replace(Regex("^[A-Z &'-]+:\\s*"), "").take(160)
                out += l.optString("name", l.optString("id")) + ": " + s.optString("statusSeverityDescription") + (if (r.isNotBlank()) " – $r" else "")
                break
            }
        }
        return out
    }
}

class CommuteWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val c = applicationContext; Commute.dropDaily(c); val a = Commute.list(c)
        if (a.length() == 0) return@withContext Result.success()
        val now = Calendar.getInstance(); val day = now.get(Calendar.DAY_OF_YEAR)
        val seen = c.getSharedPreferences("commute_seen", 0)
        for (k in 0 until a.length()) {
            val o = a.getJSONObject(k); val n = o.getString("n")
            if (Commute.minsUntil(now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE), o.getInt("h"), o.getInt("m")) > 90) continue
            val probs = try { Commute.problems(Alerts.get("https://api.tfl.gov.uk/Line/" + o.getString("ids") + "/Status")) } catch (e: Exception) { return@withContext Result.retry() }
            val key = day.toString() + "|" + probs.joinToString("|").hashCode()
            if (probs.isEmpty() || seen.getString(n, "") == key) continue
            seen.edit().putString(n, key).apply()
            val stop = PendingIntent.getBroadcast(c, 400 + k, Intent(c, CommuteStopReceiver::class.java).putExtra("n", n), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            Alerts.notify(c, 200 + k, Alerts.CH_COMMUTE, "Problems on $n", probs.joinToString("\n")) {
                it.addAction(Notification.Action.Builder(null, "Stop watching", stop).build())
            }
        }
        Result.success()
    }
}

class CommuteStopReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val n = i.getStringExtra("n") ?: return
        Commute.remove(c, n)
        c.getSystemService(NotificationManager::class.java).cancelAll()
        Toast.makeText(c, "Stopped watching $n.", Toast.LENGTH_SHORT).show()
    }
}
