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
        views.setTextViewText(R.id.widget_line, "${Prefs.origin(context)} → ${Prefs.destination(context)}")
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
                val legs = json.optJSONArray("legs")
                val firstLeg = legs?.optJSONObject(0)
                val trains = json.optJSONArray("trains")
                val next = trains?.optJSONObject(0)
                if (json.has("minutesUntil") && !json.isNull("minutesUntil"))
                    updated.setTextViewText(R.id.widget_count, json.optInt("minutesUntil").toString())
                updated.setTextViewText(R.id.widget_code, firstLeg?.optString("code", "") ?: "")
                val direction = listOfNotNull(
                    firstLeg?.optString("to")?.takeIf { it.isNotEmpty() },
                    json.optString("label").substringAfter("→ ").takeIf { it.isNotEmpty() }
                ).distinct().joinToString("・")
                updated.setTextViewText(
                    R.id.widget_line,
                    "${firstLeg?.optString("line", "") ?: ""}  ${direction}方面"
                )
                val kindEnd = listOfNotNull(
                    next?.optString("kind")?.takeIf { it.isNotEmpty() },
                    next?.optString("end")?.takeIf { it.isNotEmpty() }?.plus("行き")
                ).joinToString(" ")
                updated.setTextViewText(R.id.widget_main, "$depart発 ${kindEnd}")
                updated.setTextViewText(
                    R.id.widget_detail,
                    when {
                        delayMax > 0 -> "⚠️ 最大${delayMax}分遅れ　$arrive着（目安・所要${json.optInt("duration")}分）"
                        else -> "定刻　$arrive着（目安・所要${json.optInt("duration")}分・乗換${json.optInt("transfers")}回）"
                    }
                )
                val around = json.optJSONArray("around")
                val names = (0 until (around?.length() ?: 0)).map { around!!.optString(it) }
                val loc = next?.optString("loc", "") ?: ""
                val progress = when {
                    names.size == 3 && names[1].isNotEmpty() ->
                        "${names[0]} ── ● ── 【${names[1]}】 ── ○ ── ${names[2]}"
                    loc.isNotEmpty() -> "現在地: ${loc}"
                    else -> ""
                }
                updated.setTextViewText(
                    R.id.widget_progress,
                    if (loc.isNotEmpty() && names.size == 3) "${progress}　(${loc})" else progress
                )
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
