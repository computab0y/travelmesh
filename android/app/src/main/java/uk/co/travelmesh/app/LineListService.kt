package uk.co.travelmesh.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import android.widget.RemoteViewsService

/** Feeds the widget's scrolling list: colour bar, line name, status, and the reason when there's a problem. */
class LineListService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(applicationContext)

    class Factory(val ctx: Context) : RemoteViewsFactory {
        private var lines: List<Line> = emptyList()
        override fun onCreate() {}
        override fun onDataSetChanged() { lines = LineStatus.load(ctx) }
        override fun onDestroy() {}
        override fun getCount() = lines.size
        override fun getViewTypeCount() = 1
        override fun hasStableIds() = true
        override fun getItemId(position: Int) = lines.getOrNull(position)?.id?.hashCode()?.toLong() ?: position.toLong()
        override fun getLoadingView(): RemoteViews? = null

        override fun getViewAt(position: Int): RemoteViews {
            val l = lines.getOrNull(position) ?: return RemoteViews(ctx.packageName, R.layout.widget_row)
            val v = RemoteViews(ctx.packageName, R.layout.widget_row)
            v.setInt(R.id.bar, "setColorFilter", LineStatus.colour(l.id, LineStatusWidget.isNight(ctx)))
            v.setTextViewText(R.id.name, l.name)
            v.setTextViewText(R.id.status, l.status)
            v.setTextColor(R.id.status, ctx.getColor(if (l.problem) R.color.tm_accent else R.color.tm_soft))
            v.setTextViewText(R.id.reason, l.reason)
            v.setViewVisibility(R.id.reason, if (l.problem && l.reason.isNotEmpty()) android.view.View.VISIBLE else android.view.View.GONE)
            v.setContentDescription(R.id.row, l.name + ", " + l.status)
            // open the app on this line
            v.setOnClickFillInIntent(R.id.row, Intent().setData(Uri.parse("https://travelmesh.co.uk/app/#line=" + l.id)))
            return v
        }
    }
}
