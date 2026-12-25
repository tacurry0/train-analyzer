package jp.tacurry.itsumono

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

object Prefs {
    const val SITE = "https://train-analyzer.tacurry.workers.dev/route.html"
    fun origin(context: Context): String =
        context.getSharedPreferences("route", Context.MODE_PRIVATE).getString("origin", "国分寺") ?: "国分寺"
    fun destination(context: Context): String =
        context.getSharedPreferences("route", Context.MODE_PRIVATE).getString("destination", "渋谷") ?: "渋谷"
    fun save(context: Context, origin: String, destination: String) {
        context.getSharedPreferences("route", Context.MODE_PRIVATE).edit()
            .putString("origin", origin).putString("destination", destination).apply()
    }
}

class TrainWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { updateWidget(context, manager, it) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, TrainWidgetProvider::class.java))
            ids.forEach { updateWidget(context, manager, it) }
        }
    }

    companion object {
        const val ACTION_REFRESH = "jp.tacurry.itsumono.REFRESH"

        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, TrainWidgetProvider::class.java))
            val provider = TrainWidgetProvider()
            ids.forEach { provider.updateWidget(context, manager, it) }
        }
    }

    private fun baseViews(context: Context): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_train)
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.widget_root, open)
        val refresh = PendingIntent.getBroadcast(
            context, 1, Intent(context, TrainWidgetProvider::class.java).setAction(ACTION_REFRESH),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.widget_refresh, refresh)
        views.setTextViewText(R.id.widget_label, "${Prefs.origin(context)} → ${Prefs.destination(context)}")
        return views
    }

    fun updateWidget(context: Context, manager: AppWidgetManager, id: Int) {
        val views = baseViews(context)
        views.setTextViewText(R.id.widget_main, "読み込み中…")
        manager.updateAppWidget(id, views)
        thread {
            val result = runCatching { fetchSummary(context) }
            val updated = baseViews(context)
            result.onSuccess { json ->
                val depart = json.optString("depart", "--:--")
                val arrive = json.optString("arrive", "--:--")
                val delayMax = json.optInt("delayMax", 0)
                updated.setTextViewText(R.id.widget_label, json.optString("label", "いつもの電車"))
                updated.setTextViewText(
                    R.id.widget_main,
                    if (delayMax > 0) "${depart}発 ⚠️最大${delayMax}分遅れ" else "${depart}発 定刻"
                )
                val trains = json.optJSONArray("trains")
                val lines = mutableListOf<String>()
                if (json.has("duration") && !json.isNull("duration")) {
                    lines.add("${arrive}着（目安・所要${json.optInt("duration")}分・乗換${json.optInt("transfers")}回）")
                }
                if (trains != null) {
                    for (i in 0 until minOf(2, trains.length())) {
                        val t = trains.getJSONObject(i)
                        val delay = if (t.isNull("delay")) "遅れ不明"
                            else if (t.optInt("delay") > 0) "約${t.optInt("delay")}分遅れ" else "定刻"
                        lines.add("${t.optString("depart")} ${t.optString("kind")} ${t.optString("end")}行き $delay")
                    }
                }
                updated.setTextViewText(R.id.widget_detail, lines.joinToString("\n"))
            }.onFailure {
                updated.setTextViewText(R.id.widget_main, "取得できません")
                updated.setTextViewText(R.id.widget_detail, "↻を押して再試行してください")
            }
            val time = SimpleDateFormat("HH:mm", Locale.JAPAN).format(Date())
            updated.setTextViewText(R.id.widget_updated, "$time 更新")
            manager.updateAppWidget(id, updated)
        }
    }

    private fun fetchSummary(context: Context): JSONObject {
        val a = URLEncoder.encode(Prefs.origin(context), "UTF-8")
        val b = URLEncoder.encode(Prefs.destination(context), "UTF-8")
        val url = URL("https://train-analyzer.tacurry.workers.dev/api/summary?a=$a&b=$b")
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        conn.setRequestProperty("User-Agent", "itsumono-android/1.0")
        try {
            val text = conn.inputStream.bufferedReader().readText()
            if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }
}
