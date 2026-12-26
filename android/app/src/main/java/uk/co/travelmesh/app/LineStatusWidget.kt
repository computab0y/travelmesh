package uk.co.travelmesh.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.widget.RemoteViews
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.concurrent.TimeUnit

class LineStatusWidget : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        schedule(ctx)
        for (id in ids) draw(ctx, mgr, id)
        // first placement, or data older than 10 minutes: fetch now
        if (System.currentTimeMillis() - LineStatus.updatedAt(ctx) > 10 * 60_000) refreshNow(ctx)
    }

    override fun onEnabled(ctx: Context) { schedule(ctx); refreshNow(ctx) }

    override fun onDisabled(ctx: Context) { WorkManager.getInstance(ctx).cancelUniqueWork(PERIODIC) }

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, options: Bundle) = draw(ctx, mgr, id)

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == ACTION_REFRESH) {
            ctx.getSharedPreferences("line_status", Context.MODE_PRIVATE).edit().putBoolean("busy", true).apply()
            drawAll(ctx)
            refreshNow(ctx)
        }
    }

    companion object {
        const val ACTION_REFRESH = "uk.co.travelmesh.app.REFRESH"
        private const val PERIODIC = "line-status-periodic"
        private const val NOW = "line-status-now"

        private fun net() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        /** Every 15 minutes (Android's shortest interval for background work), only when online. */
        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<StatusWorker>(15, TimeUnit.MINUTES).setConstraints(net()).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun refreshNow(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<StatusWorker>().setConstraints(net()).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, req)
        }

        fun drawAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            for (id in mgr.getAppWidgetIds(ComponentName(ctx, LineStatusWidget::class.java))) draw(ctx, mgr, id)
        }

        fun count(n: Int, one: String) = "$n $one" + if (n == 1) "" else "s"

        fun draw(ctx: Context, mgr: AppWidgetManager, id: Int) {
            val lines = LineStatus.load(ctx)
            val bad = lines.count { it.problem }
            val width = mgr.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
            val narrow = width < 250
            val v = RemoteViews(ctx.packageName, R.layout.widget)

            v.setTextViewText(R.id.label, if (narrow) "Lines" else "Line status")
            v.setTextViewText(R.id.hero, when {
                lines.isEmpty() -> if (LineStatus.failed(ctx)) "No status" else "Loading"
                bad == 0 -> if (narrow) "All good" else "Good service"
                else -> count(bad, "problem")
            })
            val at = LineStatus.updatedAt(ctx)
            val prefs = ctx.getSharedPreferences("line_status", Context.MODE_PRIVATE)
            val busy = prefs.getBoolean("busy", false)
            v.setTextViewText(R.id.updated, when {
                busy -> "Updating…"
                at == 0L -> ""
                System.currentTimeMillis() - at > 45 * 60_000 -> "From " + DateFormat.getTimeFormat(ctx).format(Date(at)) + (if (LineStatus.failed(ctx)) " · offline" else "")
                else -> DateFormat.getTimeFormat(ctx).format(Date(at))
            })

            // refresh button
            val r = Intent(ctx, LineStatusWidget::class.java).setAction(ACTION_REFRESH)
            v.setOnClickPendingIntent(R.id.refresh, PendingIntent.getBroadcast(ctx, 0, r, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))

            // header opens the app
            val open = Intent(Intent.ACTION_VIEW, Uri.parse("https://travelmesh.co.uk/app/")).setPackage(ctx.packageName)
            v.setOnClickPendingIntent(R.id.head, PendingIntent.getActivity(ctx, 1, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))

            // the list, one row per line; a tap opens that line in the app
            val svc = Intent(ctx, LineListService::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            svc.data = Uri.parse(svc.toUri(Intent.URI_INTENT_SCHEME))
            v.setRemoteAdapter(R.id.list, svc)
            v.setEmptyView(R.id.list, R.id.empty)
            v.setTextViewText(R.id.empty, if (LineStatus.failed(ctx) && lines.isEmpty()) "Can’t reach TfL right now" else "One moment…")
            val tpl = Intent(Intent.ACTION_VIEW).setPackage(ctx.packageName)
            v.setPendingIntentTemplate(R.id.list, PendingIntent.getActivity(ctx, 2, tpl, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))

            mgr.updateAppWidget(id, v)
            mgr.notifyAppWidgetViewDataChanged(id, R.id.list)
        }

        fun isNight(ctx: Context) = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }
}

/** Background job: fetch from TfL, save, redraw every placed widget. */
class StatusWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val ctx = applicationContext
        val res = try { LineStatus.refresh(ctx); Result.success() } catch (e: Exception) {
            LineStatus.markFailed(ctx); if (runAttemptCount < 2) Result.retry() else Result.success()
        }
        ctx.getSharedPreferences("line_status", Context.MODE_PRIVATE).edit().putBoolean("busy", false).apply()
        LineStatusWidget.drawAll(ctx)
        res
    }
}
