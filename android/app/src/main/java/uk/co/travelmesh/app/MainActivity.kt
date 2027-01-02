package uk.co.travelmesh.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.browser.customtabs.CustomTabsIntent
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * TravelMesh 2.0: the app shows travelmesh.co.uk in its own built-in browser window (a WebView)
 * instead of opening it inside Chrome. The screens still come from the website, so they stay up to date,
 * while location, the microphone, voice, links and crash recovery are handled by the app itself.
 */
class MainActivity : Activity() {
    companion object {
        const val HOME = "https://travelmesh.co.uk/app/"
        const val HOST = "travelmesh.co.uk"
        private const val REQ_LOC = 11
        private const val REQ_MIC = 12
    }

    private lateinit var frame: FrameLayout
    private var web: WebView? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    @Volatile private var speaking = false
    private var sr: SpeechRecognizer? = null
    private var srSession = 0
    private var pendingGeo: Pair<String, GeolocationPermissions.Callback>? = null
    private var pendingListen: String? = null
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#0b1220")
        frame = FrameLayout(this)
        setContentView(frame)
        tts = TextToSpeech(this) { st ->
            ttsReady = st == TextToSpeech.SUCCESS
            if (ttsReady) tts?.language = Locale.UK
        }
        tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(id: String?) { speaking = true }
            override fun onDone(id: String?) { speaking = false }
            @Deprecated("Deprecated in Java") override fun onError(id: String?) { speaking = false }
        })
        makeWeb(urlFor(intent) ?: HOME)
        handleImport(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (handleImport(intent)) return
        urlFor(intent)?.let { web?.loadUrl(it) }
    }

    /** A notification or link that opens a TravelMesh page opens it here. */
    private fun urlFor(i: Intent?): String? {
        val u = i?.data ?: return null
        return if (u.scheme == "https" && u.host == HOST) u.toString() else null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun makeWeb(url: String) {
        val w = WebView(this)
        w.setBackgroundColor(Color.parseColor("#f3f0ea"))
        with(w.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION") databaseEnabled = true
            setGeolocationEnabled(true)
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = "$userAgentString TravelMeshApp/2.0"
        }
        w.addJavascriptInterface(Bridge(), "TMNative")
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean = route(req.url)
            override fun onPageFinished(view: WebView, u: String?) { injectImport() }
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // the page ran out of memory or crashed: start a fresh one where it was, instead of a frowning face
                val was = view.url ?: HOME
                frame.removeView(view); view.destroy(); web = null
                makeWeb(was)
                return true
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onGeolocationPermissionsShowPrompt(origin: String, cb: GeolocationPermissions.Callback) {
                if (Uri.parse(origin).host != HOST) { cb.invoke(origin, false, false); return }
                if (hasLoc()) cb.invoke(origin, true, false)
                else { pendingGeo = origin to cb; requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOC) }
            }
            override fun onCreateWindow(view: WebView, dialog: Boolean, user: Boolean, msg: android.os.Message): Boolean {
                // window.open (Google Calendar, maps): catch the address and open it in its own app
                val tmp = WebView(this@MainActivity)
                tmp.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean { route(r.url); v.destroy(); return true }
                }
                (msg.obj as WebView.WebViewTransport).webView = tmp
                msg.sendToTarget()
                return true
            }
        }
        w.setDownloadListener { u, _, _, _, _ -> external(Uri.parse(u)) }
        frame.addView(w, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        web = w
        w.loadUrl(url)
    }

    private fun hasLoc() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** TravelMesh pages stay in the app; reminders and alerts go to the app's own handlers; everything else opens outside. */
    private fun route(u: Uri): Boolean {
        val s = u.scheme ?: return true
        if ((s == "https" || s == "http") && u.host == HOST) return false
        when (s) {
            "intent" -> {
                val i = try { Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME) } catch (e: Exception) { return true }
                i.selector = null; i.component = null
                if (i.`package` != null && i.`package` != packageName) i.addCategory(Intent.CATEGORY_BROWSABLE)
                if (i.data?.scheme == "travelmesh") i.`package` = packageName
                try { startActivity(i) } catch (e: ActivityNotFoundException) {
                    i.getStringExtra("browser_fallback_url")?.let { external(Uri.parse(it)) }
                }
            }
            "travelmesh" -> {
                if (u.host == "import") { handleImport(Intent(Intent.ACTION_VIEW, u)); return true }
                try { startActivity(Intent(Intent.ACTION_VIEW, u).setPackage(packageName)) } catch (_: Exception) {}
            }
            else -> external(u)
        }
        return true
    }

    private fun external(u: Uri) {
        try { startActivity(Intent(Intent.ACTION_VIEW, u).addCategory(Intent.CATEGORY_BROWSABLE)) } catch (_: Exception) {}
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val w = web ?: run { @Suppress("DEPRECATION") super.onBackPressed(); return }
        // the page closes its open panel first; then the page history; then the app goes to the background
        w.evaluateJavascript("(window.tmBack&&window.tmBack())?1:0") { r ->
            if (r == "1") return@evaluateJavascript
            if (w.canGoBack()) w.goBack() else moveTaskToBack(true)
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (code == REQ_LOC) { pendingGeo?.let { (o, cb) -> cb.invoke(o, hasLoc(), false) }; pendingGeo = null }
        if (code == REQ_MIC) {
            val lang = pendingListen; pendingListen = null
            if (res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED && lang != null) startListening(lang)
            else toPage(JSONObject().put("type", "error").put("error", "not-allowed"))
        }
    }

    private fun toPage(o: JSONObject) { ui.post { web?.evaluateJavascript("window.__tmSR&&window.__tmSR(${o})", null) } }

    private fun startListening(lang: String) {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { toPage(JSONObject().put("type", "error").put("error", "service-not-allowed")); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingListen = lang; requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC); return
        }
        sr?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(this); sr = r
        val me = ++srSession
        // only the latest listening session talks to the page, so a cancelled one can't end the next
        fun live() = me == srSession
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(t: Int, p: Bundle?) {}
            override fun onError(e: Int) {
                if (!live()) return
                val n = when (e) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "no-speech"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "not-allowed"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "network"
                    else -> "aborted"
                }
                toPage(JSONObject().put("type", "error").put("error", n)); toPage(JSONObject().put("type", "end"))
            }
            override fun onPartialResults(b: Bundle?) { if (live()) send(b, false) }
            override fun onResults(b: Bundle?) { if (!live()) return; send(b, true); toPage(JSONObject().put("type", "end")) }
            private fun send(b: Bundle?, fin: Boolean) {
                val alts = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return
                if (alts.isEmpty()) return
                toPage(JSONObject().put("type", "result").put("final", fin).put("alts", JSONArray(alts.take(5))))
            }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        r.startListening(i)
    }

    /** What the page can ask the app for. Only TravelMesh's own pages are ever loaded in this window. */
    inner class Bridge {
        @JavascriptInterface fun version(): String = "2.0"
        @JavascriptInterface fun listen(lang: String?) { ui.post { startListening(lang?.takeIf { it.matches(Regex("^[a-zA-Z-]{2,10}$")) } ?: "en-GB") } }
        @JavascriptInterface fun stopListening() { ui.post { sr?.stopListening() } }
        @JavascriptInterface fun abortListening() { ui.post { srSession++; sr?.cancel() } }
        @JavascriptInterface fun speak(text: String?) {
            val t = (text ?: "").take(3900); if (t.isBlank()) return
            ui.post { if (ttsReady) { speaking = true; tts?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "tm") } }
        }
        @JavascriptInterface fun stopSpeaking() { ui.post { tts?.stop(); speaking = false } }
        @JavascriptInterface fun isSpeaking(): Boolean = speaking
        @JavascriptInterface fun needImport(): Boolean {
            val p = getSharedPreferences("tm2", 0)
            return !p.getBoolean("imported", false) && !p.getBoolean("importSkip", false)
        }
        @JavascriptInterface fun skipImport() { getSharedPreferences("tm2", 0).edit().putBoolean("importSkip", true).apply() }
        @JavascriptInterface fun openImport() {
            // the old version kept its data in Chrome: open that page in Chrome so it can hand the data over
            ui.post {
                try { CustomTabsIntent.Builder().build().launchUrl(this@MainActivity, Uri.parse("https://travelmesh.co.uk/app/#tm-export")) }
                catch (_: Exception) { external(Uri.parse("https://travelmesh.co.uk/app/#tm-export")) }
            }
        }
    }

    /** travelmesh://import?d=… arrives from Chrome with the old version's saved data. */
    private fun handleImport(i: Intent?): Boolean {
        val u = i?.data ?: return false
        if (u.scheme != "travelmesh" || u.host != "import") return false
        val d = u.getQueryParameter("d") ?: return true
        val json = try { String(Base64.decode(d, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8) } catch (e: Exception) { return true }
        val o = try { JSONObject(json) } catch (e: Exception) { return true }
        getSharedPreferences("tm2", 0).edit().putString("importData", o.toString()).putBoolean("importPending", true).apply()
        injectImport()
        return true
    }

    private fun injectImport() {
        val p = getSharedPreferences("tm2", 0)
        if (!p.getBoolean("importPending", false)) return
        val w = web ?: return
        if (Uri.parse(w.url ?: "").host != HOST) return
        val data = p.getString("importData", null) ?: return
        p.edit().putBoolean("importPending", false).putBoolean("imported", true).remove("importData").apply()
        // the old version's choices are copied over the new app's first-run defaults
        w.evaluateJavascript("(function(d){var n=0;for(var k in d){try{if(k!=='inApp'){localStorage.setItem(k,d[k]);n++}}catch(e){}}" +
            "try{localStorage.setItem('tmImported',String(n))}catch(e){}location.reload()})($data)", null)
    }

    override fun onDestroy() {
        sr?.destroy(); tts?.shutdown(); web?.destroy()
        super.onDestroy()
    }
}
