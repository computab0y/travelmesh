package uk.co.travelmesh.app

import android.content.Context
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** One line's state, problems first. Fetched straight from TfL's open API, no key needed. */
data class Line(val id: String, val name: String, val sev: Int, val status: String, val reason: String) {
    val problem get() = sev < 10
}

object LineStatus {
    private const val API = "https://api.tfl.gov.uk/Line/"
    private val FEEDS = listOf(
        "Mode/tube,elizabeth-line,dlr,overground,tram/Status",
        "south-western-railway,thameslink/Status",
    )
    private const val PREFS = "line_status"

    private val SHORT = mapOf("south-western-railway" to "SWR", "hammersmith-city" to "H&C", "waterloo-city" to "W&C", "elizabeth" to "Elizabeth")

    /** Each line's own colour; Northern and Piccadilly lighten in dark mode so they show. */
    fun colour(id: String, night: Boolean): Int = Color.parseColor(
        when (id) {
            "bakerloo" -> "#B36305"; "central" -> "#E32017"; "circle" -> "#FFD300"; "district" -> "#00782A"
            "dlr" -> "#00A4A7"; "elizabeth" -> "#6950A1"; "hammersmith-city" -> "#F3A9BB"; "jubilee" -> "#A0A5A9"
            "metropolitan" -> "#9B0056"; "northern" -> if (night) "#C9CDD1" else "#000000"
            "piccadilly" -> if (night) "#5B7FD6" else "#003688"; "victoria" -> "#0098D4"; "waterloo-city" -> "#95CDBA"
            "tram" -> "#84B817"; "liberty" -> "#5D6061"; "lioness" -> "#FAA61A"; "mildmay" -> "#437EC1"
            "suffragette" -> "#59C274"; "weaver" -> "#823A62"; "windrush" -> "#ED1B00"
            "south-western-railway" -> "#24398C"; "thameslink" -> "#E9438D"; else -> "#7A8A8C"
        }
    )

    private fun rank(sev: Int) = if (sev < 10) sev else if (sev == 10) 30 else 20

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 15000
        c.setRequestProperty("User-Agent", "TravelMesh-Android/1.0")
        try {
            if (c.responseCode !in 200..299) throw RuntimeException("HTTP " + c.responseCode)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    /** Fetch every line's status from TfL and save it. Throws if TfL can't be reached. */
    fun refresh(ctx: Context): List<Line> {
        val seen = HashSet<String>()
        val out = ArrayList<Line>()
        for (f in FEEDS) {
            val arr = JSONArray(get(API + f))
            for (i in 0 until arr.length()) {
                val l = arr.getJSONObject(i)
                val id = l.optString("id"); if (id.isEmpty() || !seen.add(id)) continue
                val st = l.optJSONArray("lineStatuses") ?: JSONArray()
                var worst: JSONObject? = null
                for (k in 0 until st.length()) {
                    val s = st.getJSONObject(k)
                    if (worst == null || rank(s.optInt("statusSeverity", 10)) < rank(worst.optInt("statusSeverity", 10))) worst = s
                }
                val sev = worst?.optInt("statusSeverity", 10) ?: 10
                val name = SHORT[id] ?: l.optString("name", id)
                val reason = (worst?.optString("reason") ?: "").replace(Regex("\\s+"), " ").trim()
                    .replace(Regex("^" + Regex.escape(l.optString("name", id)) + "( line)?:\\s*", RegexOption.IGNORE_CASE), "")
                out.add(Line(id, name, sev, worst?.optString("statusSeverityDescription", "Good Service") ?: "Good Service", reason))
            }
        }
        if (out.isEmpty()) throw RuntimeException("no lines")
        out.sortWith(compareBy<Line>({ rank(it.sev) }, { it.name }))
        save(ctx, out)
        return out
    }

    private fun save(ctx: Context, lines: List<Line>) {
        val a = JSONArray()
        for (l in lines) a.put(JSONObject().put("id", l.id).put("name", l.name).put("sev", l.sev).put("status", l.status).put("reason", l.reason))
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("lines", a.toString()).putLong("at", System.currentTimeMillis()).putBoolean("failed", false).apply()
    }

    fun markFailed(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("failed", true).apply()
    fun failed(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("failed", false)
    fun updatedAt(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("at", 0L)

    fun load(ctx: Context): List<Line> {
        val s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("lines", null) ?: return emptyList()
        return try {
            val a = JSONArray(s)
            (0 until a.length()).map { val o = a.getJSONObject(it); Line(o.getString("id"), o.getString("name"), o.getInt("sev"), o.getString("status"), o.optString("reason")) }
        } catch (e: Exception) { emptyList() }
    }
}
