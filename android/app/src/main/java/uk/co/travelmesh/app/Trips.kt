package uk.co.travelmesh.app

import android.content.Context
import android.content.Intent
import android.app.PendingIntent
import android.net.Uri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Journeys saved in TravelMesh ("My journeys"). The phone checks each one in the background for planned works,
 * strikes and closures on its lines at the time of travel, tells you when that changes, and reminds you on the day.
 */
object Trips {
    private const val PREFS = "trips"
    fun list(c: Context): JSONArray = JSONArray(c.getSharedPreferences(PREFS, 0).getString("j", "[]"))
    fun save(c: Context, a: JSONArray) = c.getSharedPreferences(PREFS, 0).edit().putString("j", a.toString()).apply()

    fun add(c: Context, u: Uri): String {
        val id = u.getQueryParameter("id")!!.take(20)
        val ids = u.getQueryParameter("ids") ?: ""
        require(ids.isEmpty() || ids.matches(Regex("^[a-z0-9,-]{2,300}$"))) { "bad lines" }
        val start = u.getQueryParameter("start")!!.toLong()
        val q = u.getQueryParameter("q") ?: ""
        require(q.isEmpty() || q.startsWith("?")) { "bad link" }
        val o = JSONObject().put("id", id).put("ids", ids).put("start", start).put("mins", (u.getQueryParameter("mins") ?: "0").toInt())
            .put("a", (u.getQueryParameter("a") ?: "").take(60)).put("b", (u.getQueryParameter("b") ?: "").take(60)).put("q", q.take(600))
        val auto = u.getQueryParameter("auto") == "1"
        if (auto) o.put("auto", true).put("dayNote", true)
        // a journey you've just planned: one reminder on the day, 3 hours before, not daily updates
        val remAt = start - 3 * 3_600_000L
        if (auto) {
            val a0 = list(c)
            for (k in 0 until a0.length()) { val x = a0.getJSONObject(k); if (x.optBoolean("auto") && x.optLong("rem") > 0 && x.optLong("rem") != remAt) Remind.cancel(c, x.optLong("rem")) }
            if (remAt > System.currentTimeMillis() + 5 * 60_000L) {
                Remind.set(c, remAt, "Your journey today at ${hm(start)}", "${o.getString("a")} → ${o.getString("b")}. Tap to check it’s still running.", o.optString("q"))
                o.put("rem", remAt)
            }
        }
        val a = list(c); val out = JSONArray()
        // only one journey is watched automatically at a time: the one you've just planned
        for (k in 0 until a.length()) { val x = a.getJSONObject(k); if (x.getString("id") != id && !(auto && x.optBoolean("auto"))) out.put(x) }
        out.put(o); while (out.length() > 30) out.remove(0)
        save(c, out); schedule(c)
        // a reminder 30 minutes before you leave, on the phone itself
        if (auto) return if (o.has("rem")) "I'll remind you about this journey at ${hm(remAt)} on ${day(start)}." else "Delay alerts are on for this journey."
        val at = start - 30 * 60_000
        if (at > System.currentTimeMillis()) Remind.set(c, at, "Leave for ${o.getString("b")} in 30 minutes", "Your journey from ${o.getString("a")} is at ${hm(start)}. Tap to check it's running.")
        return "Saved. I'll check this journey for changes and delays, and remind you on the day."
    }

    fun remove(c: Context, id: String) {
        val a = list(c); val out = JSONArray()
        for (k in 0 until a.length()) { val x = a.getJSONObject(k); if (x.getString("id") != id) out.put(x) }
        save(c, out); if (out.length() == 0) WorkManager.getInstance(c).cancelUniqueWork("trips")
    }

    fun schedule(c: Context) {
        val req = PeriodicWorkRequestBuilder<TripWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(c).enqueueUniquePeriodicWork("trips", ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun hm(t: Long): String { val c = Calendar.getInstance().apply { timeInMillis = t }; return "%02d:%02d".format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)) }
    fun day(t: Long): String = SimpleDateFormat("EEE d MMM", Locale.UK).format(Date(t))
    private fun iso(t: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.UK).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(t))
    private val isoIn = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.UK).apply { timeZone = TimeZone.getTimeZone("UTC") }

    /** Problems on the journey's lines while it is under way: key -> line name and what's wrong. */
    fun problems(o: JSONObject): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>(); val ids = o.getString("ids"); if (ids.isEmpty()) return out
        val start = o.getLong("start"); val mins = o.optInt("mins", 0)
        val json = Alerts.get("https://api.tfl.gov.uk/Line/$ids/Status/${iso(start - 3 * 3_600_000)}/to/${iso(start + (mins + 180) * 60_000L + 86_400_000)}")
        val from = start - 30 * 60_000; val to = start + (mins + 30) * 60_000L
        val a = JSONArray(json)
        for (k in 0 until a.length()) {
            val l = a.getJSONObject(k); val st = l.optJSONArray("lineStatuses") ?: continue
            for (j in 0 until st.length()) {
                val s = st.getJSONObject(j); val sev = s.optInt("statusSeverity", 10); if (sev == 10 || sev >= 18) continue
                val vp = s.optJSONArray("validityPeriods")
                if (vp != null && vp.length() > 0) {
                    var hit = false
                    for (v in 0 until vp.length()) { val p = vp.getJSONObject(v)
                        val f = try { isoIn.parse(p.getString("fromDate").take(19))!!.time } catch (e: Exception) { 0L }
                        val t = try { isoIn.parse(p.getString("toDate").take(19))!!.time } catch (e: Exception) { Long.MAX_VALUE }
                        if (f < to && t > from) hit = true }
                    if (!hit) continue
                }
                val why = (s.optString("reason").ifBlank { s.optString("statusSeverityDescription") }).replace(Regex("^[A-Z &'-]+:\\s*"), "").replace(Regex("\\s+"), " ").trim()
                val key = l.optString("id") + ":" + why.take(80)
                if (!out.containsKey(key)) out[key] = l.optString("name", l.optString("id")) + ": " + s.optString("statusSeverityDescription") + (if (why.isNotBlank()) " – " + why.take(140) else "")
            }
        }
        return out
    }

    fun open(c: Context, req: Int, q: String): PendingIntent {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://travelmesh.co.uk/app/" + q)).setPackage(c.packageName)
        return PendingIntent.getActivity(c, req, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}

class TripWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val c = applicationContext; val a = Trips.list(c); val now = System.currentTimeMillis()
        val keep = JSONArray(); var changed = false
        for (k in 0 until a.length()) {
            val o = a.getJSONObject(k); val start = o.getLong("start"); val mins = o.optInt("mins", 0)
            if (start + (mins + 120) * 60_000L < now) { changed = true; continue }   // journey is over
            keep.put(o)
            if (start - now > 15 * 86_400_000L) continue
            val title0 = "${o.getString("a")} → ${o.getString("b")}"; val nid0 = 600 + (o.getString("id").hashCode() and 0xff)
            // delays right now, from 2 hours before you leave until you arrive: on for every journey by default
            if (o.getString("ids").isNotEmpty() && now in (start - 2 * 3_600_000L)..(start + (mins + 15) * 60_000L)) {
                val live = try { Commute.problems(Alerts.get("https://api.tfl.gov.uk/Line/" + o.getString("ids") + "/Status")) } catch (e: Exception) { null }
                if (live != null) {
                    val lk = live.joinToString("|").hashCode().toString(); val was = o.optString("lk", "")
                    if (lk != was && (live.isNotEmpty() || was.isNotEmpty())) {
                        o.put("lk", if (live.isEmpty()) "" else lk); changed = true
                        if (live.isNotEmpty()) Alerts.notify(c, nid0 + 100, Alerts.CH_COMMUTE, "Delays on your journey to ${o.getString("b")}", "${Trips.hm(start)} $title0\n" + live.joinToString("\n")) { it.setContentIntent(Trips.open(c, nid0 + 100, o.optString("q"))) }
                        else Alerts.notify(c, nid0 + 100, Alerts.CH_COMMUTE, "Good service again on your journey", "$title0: the problems on your lines have cleared.") { it.setContentIntent(Trips.open(c, nid0 + 100, o.optString("q"))) }
                    } else if (was.isEmpty() && live.isEmpty() && !o.has("lk")) { o.put("lk", ""); changed = true }
                }
            }
            if (o.optBoolean("auto")) continue
            val probs = try { Trips.problems(o) } catch (e: Exception) { continue }
            val keys = JSONArray(probs.keys.toList()); val old = o.optJSONArray("keys")
            val title = "${o.getString("a")} → ${o.getString("b")}"; val nid = 600 + (o.getString("id").hashCode() and 0xff)
            if (old == null) { o.put("keys", keys); changed = true }       // first look: remember how it stands
            else {
                val was = (0 until old.length()).map { old.getString(it) }.toSet()
                val added = probs.filterKeys { it !in was }; val gone = was.filter { it !in probs.keys }
                if (added.isNotEmpty() || gone.isNotEmpty()) {
                    o.put("keys", keys); changed = true
                    val txt = (if (added.isNotEmpty()) "New: " + added.values.joinToString("\n") else "") +
                        (if (gone.isNotEmpty()) (if (added.isNotEmpty()) "\n" else "") + "Cleared: " + gone.joinToString(", ") { it.substringBefore(":") } else "")
                    Alerts.notify(c, nid, Alerts.CH_COMMUTE, "Your journey on ${Trips.day(start)} has changed", "$title at ${Trips.hm(start)}\n$txt") { it.setContentIntent(Trips.open(c, nid, o.optString("q"))) }
                }
            }
            // on the day: one look about three hours before, with how it stands now
            if (!o.optBoolean("dayNote") && start - now in 0..(3 * 3_600_000L + 15 * 60_000L)) {
                o.put("dayNote", true); changed = true
                val st = if (probs.isEmpty()) "No planned works or problems found on your lines." else probs.values.joinToString("\n")
                Alerts.notify(c, nid + 300, Alerts.CH_REMIND, "Today ${Trips.hm(start)}: $title", st) { it.setContentIntent(Trips.open(c, nid + 300, o.optString("q"))) }
            }
        }
        if (changed) Trips.save(c, keep)
        if (keep.length() == 0) WorkManager.getInstance(c).cancelUniqueWork("trips")
        Result.success()
    }
}
