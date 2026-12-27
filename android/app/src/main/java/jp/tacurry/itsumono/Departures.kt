package jp.tacurry.itsumono

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

const val SITE = "https://train-analyzer.tacurry.workers.dev"
internal val tokyo = ZoneId.of("Asia/Tokyo")
fun minute(ms: Long): Int {
    val t = Instant.ofEpochMilli(ms).atZone(tokyo)
    return (if (t.hour < 3) t.hour + 24 else t.hour) * 60 + t.minute
}
fun hm(n: Int) = String.format(Locale.US, "%02d:%02d", n / 60 % 24, n % 60)
fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
fun JSONArray.strings() = (0 until length()).map { getString(it) }

data class Line(val obj: JSONObject) {
    val id = obj.getString("id")
    val name = obj.getString("name")
    val code = obj.optString("code","")
    val stops = obj.getJSONArray("stops").let { s -> (0 until s.length()).map { s.getJSONArray(it).getString(1) } }
    val loop = id == "JR-East.Yamanote"
    val size = stops.size - if(loop && stops.first()==stops.last()) 1 else 0
    fun ahead(from:Int,dir:Int):List<Int> = (1 until size).map { from+dir*it }
        .map { if(loop) (it+size)%size else it }.filter { it in 0 until size }
    fun direction(from:Int,dir:Int):String {
        val list = ahead(from,dir).map { stops[it] }
        val major = list.filter { it in hubs }
        val key=if(id=="JR-East.ChuoRapid"&&"新宿" in list)"新宿" else major.firstOrNull()
        val names = if(loop) major.filter { it!="高田馬場" }.take(2) else listOfNotNull(key,list.lastOrNull()).distinct()
        return names.ifEmpty { list.take(1) }.joinToString("・")+"方面"
    }
}
private val hubs = setOf("池袋","新宿","渋谷","東京","品川","上野","大宮","大崎","立川","八王子","高田馬場","所沢","横浜","川崎","北千住","秋葉原","浅草","練馬","調布","三鷹","中野","日本橋","大手町","千葉","町田","赤羽")

fun isPremium(id:String,kind:String)=Regex("ライナー|有料|指定席|S-TRAIN|THトレイン").containsMatchIn(kind) ||
    (kind=="特急" && id.substringBefore('.') in setOf("JR-East","Seibu","Tobu"))

data class Config @JvmOverloads constructor(val line:Line,val from:Int,val dir:Int,val walk:Int=0,val ready:Long=0,
    val to:Int?=null,val mode:Int=2,val kinds:Set<String> = emptySet(),val noPaid:Boolean=false,val limit:Int=2,val clockMode:Int=0) {
    val station get() = line.stops[from]
    fun cutoff(now:Long):Int = minute(now)+if(ready>0) (ready/60000-now/60000).toInt().coerceIn(0,60) else walk
    fun query():String = buildString {
        append("line=${line.id}&from=$from&dir=$dir&walk=$walk&ready=$ready&limit=$limit")
        if(to!=null)append("&to=$to")
        if(noPaid)append("&paid=0")
        kinds.forEach { append("&kind="+URLEncoder.encode(it,"UTF-8")) }
    }
}
data class Departure(val time:Int,val depart:Int,val arrival:Int?,val kind:String,val end:String,
                     val loc:String,val estimated:Boolean,val delayKnown:Boolean=false,
                     val validUntil:Long=0,val cancelled:Boolean=false,val subMinute:Boolean=false,val number:String="",
                     val platform:String="",val arrivalPlatform:String="",val stopsRemaining:Int?=null) {
    val onTime get()=delayKnown && time==depart && !cancelled && !subMinute
    val delayed get()=delayKnown && time!=depart && !cancelled
    fun at(now:Long):Departure = if(validUntil>now) this else copy(
        depart=time,arrival=arrival?.minus(depart-time),delayKnown=false,loc="",cancelled=false,subMinute=false,validUntil=0,stopsRemaining=null)
}
data class Result(val trains:List<Departure>,val kinds:List<String>,val fallback:Boolean=false,val error:String="",val stamp:Long=System.currentTimeMillis(),val failed:Boolean=false)
private fun JSONObject.trackNumber(key:String)=optString(key).takeIf{it.matches(Regex("[0-9０-９]{1,2}[A-Za-z]?"))}.orEmpty()
fun select(c:Config,raw:List<JSONObject>,now:Long,minimum:Int=c.cutoff(now)):List<Departure> {
    val threshold = minimum
    return raw.mapNotNull { t ->
        if(c.to!=null&&(t.optBoolean("approx")||!t.optBoolean("stopVerified",true)))return@mapNotNull null
        val live = t.optLong("until",0)>now && t.optLong("at",0) in 1L..now+10000L
        val time = t.getInt("time")
        val rawDelay=(t.opt("delay") as? Number)?.toDouble()
        val delayKnown = live && rawDelay!=null && rawDelay>=0 && rawDelay%1==0.0
        val delay = if(delayKnown) t.getInt("delay") else 0
        val kind = t.optString("kind","")
        val end = t.optString("end","").ifBlank { "行先不明" }
        val arrival = if(t.isNull("arrival")) null else t.getInt("arrival")+delay
        if(time+delay<threshold || (c.to!=null && arrival==null) ||
            (c.kinds.isNotEmpty() && kind !in c.kinds) ||
            (c.noPaid && (isPremium(c.line.id,kind)||t.optBoolean("paid")))) null
        else Departure(time,time+delay,arrival,kind,end,if(live)t.optString("loc","") else "",
            t.optBoolean("approx")||t.optBoolean("departureProxy"),delayKnown,
            if(live)t.getLong("until") else 0,live&&t.optBoolean("cancelled"),delayKnown&&delay==0&&t.optInt("seconds") in 1..59,t.optString("number",""),
            t.trackNumber("platform"),t.trackNumber("destinationPlatform"),
            t.optInt("remainingStops",-1).takeIf{live&&it in 0..300})
    }.sortedWith(compareBy<Departure>{ if(c.to!=null)it.arrival else it.depart }.thenBy{it.depart}).take(c.limit)
}

object RailApi {
    fun get(path:String):String {
        val connection = URL("$SITE/api/$path").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout=2600
            connection.readTimeout=4200
            connection.useCaches=false
            connection.setRequestProperty("User-Agent","TrainAnalyzer-Android/4.0")
            if(connection.responseCode!=200)throw java.io.IOException("HTTP "+connection.responseCode)
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally { connection.disconnect() }
    }
    @Volatile private var retryNewApiAt=0L
    @Volatile private var retryStationAt=0L
    fun load(c:Config,journal:android.content.Context?=null):Result {
        fun observe(feed:JSONObject){
            if(journal!=null)runCatching{RideJournal.observe(journal,c.section(),feed)}
        }
        val root=if(c.limit>3||System.currentTimeMillis()<retryNewApiAt)null else try {
            JSONObject(get("widget?"+c.query()))
        } catch(e:java.io.IOException) {
            if(e.message=="HTTP 400")throw e
            if(e.message=="HTTP 404")retryNewApiAt=System.currentTimeMillis()+300000
            null
        }
        if(root!=null && root.has("threshold") && root.has("rows") && root.has("kinds")) {
            observe(root)
            return Result(select(c,root.getJSONArray("rows").objects(),System.currentTimeMillis()),
                root.getJSONArray("kinds").strings(),failed=root.optString("unavailable")=="live")
        }
        if(c.to==null&&System.currentTimeMillis()>=retryStationAt){
            val station=runCatching{JSONObject(get("station?line="+c.line.id+"&from="+c.from+"&dir="+c.dir))}
                .onFailure{if(it.message=="HTTP 404")retryStationAt=System.currentTimeMillis()+300000}.getOrNull()
            if(station?.has("rows")==true&&station.optString("unavailable")!="table"){
                observe(station)
                val rows=station.getJSONArray("rows").objects()
                return Result(select(c,rows,System.currentTimeMillis()),rows.map{it.optString("kind")}.distinct(),
                    failed=station.optString("unavailable")=="live")
            }
        }
        // Older Workers serve stop pairs only. Merge local and express stopping points.
        val ahead=c.line.ahead(c.from,c.dir)
        val stops=if(c.to!=null) listOf(c.to) else if(c.line.loop)ahead.take(1) else listOfNotNull(ahead.firstOrNull(),
            ahead.firstOrNull { c.line.stops[it] in hubs && it!=ahead.first() },ahead.drop(1).firstOrNull(),ahead.lastOrNull()).distinct()
        if(c.line.loop && c.to!=null && ahead.indexOf(c.to)>=c.line.size/2)
            return Result(emptyList(), emptyList(),true,"この方面の到着順は専用APIが必要です")
        val pool=java.util.concurrent.Executors.newFixedThreadPool(3)
        val bodies=try {
            val jobs=stops.map { to -> pool.submit<JSONObject> {
                val from=if(c.line.loop && c.from==0 && c.dir<0)c.line.stops.lastIndex else c.from
                val target=if(c.line.loop && to==0 && c.dir>0)c.line.stops.lastIndex else to
                JSONObject(get("departures?line=${c.line.id}&from=$from&to=$target"))
            } }
            jobs.mapNotNull { runCatching { it.get() }.getOrNull() }.filter { it.optString("unavailable")!="table" }
        } finally { pool.shutdownNow() }
        check(bodies.isNotEmpty())
        bodies.forEach(::observe)
        val rows=bodies.flatMap { it.getJSONArray("rows").objects() }
            .filter { c.to==null || !it.optBoolean("approx") }
            .distinctBy { listOf(it.optString("number"),it.optString("time"),it.optString("kind"),it.optString("end")) }
        return Result(select(c,rows,System.currentTimeMillis()),rows.map{it.getString("kind")}.distinct(),true,failed=bodies.size<stops.size||bodies.any{it.optString("unavailable")=="live"})
    }
}

internal fun departureLabel(t:Departure,mode:Int,walk:Int,ready:Long,now:Long):String {
    if(mode==0||t.cancelled)return hm(t.depart)
    val home=mode==2&&ready==0L
    val left=t.depart-minute(now)-if(home)walk else 0
    return when{
        home&&left<=1->"今出発"
        home->"出発まで"+left+"分"
        left<=0->"まもなく"
        else->"あと"+left+"分"
    }
}
