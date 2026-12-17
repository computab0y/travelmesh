package uk.co.travelmesh.app

import android.appwidget.AppWidgetManager
import android.content.Context
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetTest {
    @Test fun fetchAndRender() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val lines = LineStatus.refresh(ctx)
        println("lines: " + lines.size + " first: " + lines.take(4).joinToString { it.name + "=" + it.status })
        assertTrue(lines.size >= 20)
        assertTrue(LineStatus.load(ctx).size == lines.size)
        val f = LineListService.Factory(ctx)
        f.onDataSetChanged()
        val parent = FrameLayout(ctx)
        for (i in 0 until minOf(3, f.count)) {
            val v = f.getViewAt(i).apply(ctx, parent)
            println("row $i: " + v.findViewById<TextView>(R.id.name).text + " / " + v.findViewById<TextView>(R.id.status).text +
                " / reason shown=" + (v.findViewById<TextView>(R.id.reason).visibility == android.view.View.VISIBLE))
        }
        val w = RemoteViews(ctx.packageName, R.layout.widget).apply(ctx, parent)
        println("widget ok: " + (w != null))
    }
}
