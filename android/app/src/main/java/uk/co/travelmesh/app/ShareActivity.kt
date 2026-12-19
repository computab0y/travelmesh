package uk.co.travelmesh.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast

/**
 * Opened by the web app (travelmesh://share or travelmesh://stop). Asks for location and notification
 * permission if needed, starts or stops the background sharing service, then gets out of the way.
 */
class ShareActivity : Activity() {
    private var pending: Intent? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val i = intent
        if (i?.data?.host == "stop") { ShareService.stop(this); finish(); return }
        val t = i?.getStringExtra("t"); val k = i?.getStringExtra("k")
        if (t == null || k == null || !t.matches(Regex("^tm[a-z0-9]{20,}$"))) { finish(); return }
        pending = Intent(this, ShareService::class.java).setAction(ShareService.ACTION_START)
            .putExtra("t", t).putExtra("k", k).putExtra("n", i.getStringExtra("n") ?: "").putExtra("exp", i.getLongExtra("exp", 0L))
        val need = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            need += Manifest.permission.ACCESS_FINE_LOCATION; need += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) need += Manifest.permission.POST_NOTIFICATIONS
        if (need.isEmpty()) go() else requestPermissions(need.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        val ok = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (ok) go() else { Toast.makeText(this, "TravelMesh needs location access to keep sharing when your screen is locked.", Toast.LENGTH_LONG).show(); finish() }
    }

    private fun go() {
        val p = pending ?: return finish()
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(p) else startService(p)
        Toast.makeText(this, "Sharing will keep going when your screen is locked. Stop it from the notification or in TravelMesh.", Toast.LENGTH_LONG).show()
        finish()
    }
}
