package jp.tacurry.itsumono

import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

internal const val MINUTE=60000L
internal fun japan(ms:Long)=Instant.ofEpochMilli(ms).atZone(tokyo)
internal fun LocalDate.atMinute(m:Int)=atStartOfDay(tokyo).plusMinutes(m.toLong()).toInstant().toEpochMilli()
internal fun dayKey(ms:Long)=japan(ms).toLocalDate().toEpochDay()
internal fun clock(ms:Long)=hm(minute(ms))
internal fun timestamp(ms:Long):String {
    val t=japan(ms)
    return String.format(Locale.US,"%d/%d  %s",t.monthValue,t.dayOfMonth,clock(ms))
}

// Public holiday calendar, including substitute holidays (Cabinet Office, 2026–27).
private val holidays=setOf(20260101,20260112,20260211,20260223,20260320,20260429,20260503,20260504,
    20260505,20260506,20260720,20260811,20260921,20260922,20260923,20261012,20261103,20261123,
    20270101,20270111,20270211,20270223,20270321,20270322,20270429,20270503,20270504,20270505,
    20270719,20270811,20270920,20270923,20271011,20271103,20271123)
internal fun LocalDate.holiday()=year*10000+monthValue*100+dayOfMonth in holidays

enum class AlertKind(val label:String){
    BOARD("発車案内"), WATCH("遅延時のみ"), LEAVE("家を出る時間"), MORNING("朝の見守り")
}
data class AlertPlan @JvmOverloads constructor(
    val id:Int,val label:String,val legs:List<Config>,val widget:Int=0,
    val type:AlertKind=AlertKind.BOARD,val enabled:Boolean=true,val time:Int=460,
    val days:Set<Int> = (1..5).toSet(), val skip:Boolean=true,val pauseThrough:Long=0,
    val duration:Int=30,val threshold:Int=3,val transfer:Int=3,val margin:Int=2,
    val allowDelay:Boolean=false,val alight:Int=1,val vibrationOnly:Boolean=true,
    val route:Boolean=false,val version:Long=System.currentTimeMillis(),
    val morning:Morning=Morning()
){
    val first get()=legs.first()
    val title get()=label.ifBlank {first.station+"駅　"+first.line.name}
    val dayLabel get()=if(days.size==7)"毎日" else days.sorted().joinToString(""){"月火水木金土日"[it-1].toString()}
    fun applies(date:LocalDate)=enabled && date.toEpochDay()>pauseThrough && date.dayOfWeek.value in days && (!skip||!date.holiday())
    // A leave plan's time is the train time. It can produce an alarm on the preceding day.
    fun due(date:LocalDate)=date.atMinute(time-if(type==AlertKind.LEAVE)first.walk+margin else 0)
    fun next(now:Long):Long?{
        if(!enabled||days.isEmpty())return null
        var d=maxOf(japan(now).toLocalDate(),LocalDate.ofEpochDay(pauseThrough+1))
        repeat(32){
            val at=due(d)
            if(at>now && applies(d))return at
            d=d.plusDays(1)
        }
        return null
    }
    fun inWindow(now:Long):Long? {
        val today=japan(now).toLocalDate()
        return listOf(today.plusDays(1),today,today.minusDays(1)).firstNotNullOfOrNull { d->
            val begin=due(d)
            begin.takeIf { applies(d)&&now>=begin&&now<begin+duration*MINUTE }
        }
    }
    fun encode()=JSONObject().put("id",id).put("label",label).put("legs",JSONArray().apply{legs.forEach {put(it.json())}})
        .put("widget",widget).put("type",type.name).put("enabled",enabled).put("time",time)
        .put("days",JSONArray(days.toList())).put("skip",skip).put("pause",pauseThrough)
        .put("duration",duration).put("threshold",threshold).put("transfer",transfer).put("margin",margin)
        .put("allowDelay",allowDelay).put("alight",alight).put("vibrate",vibrationOnly)
        .put("morning",morning.json()).put("route",route).put("version",version).toString()
    companion object {
        fun decode(text:String?):AlertPlan?=text?.let { runCatching {
            val o=JSONObject(it)
            val days=o.getJSONArray("days")
            AlertPlan(o.getInt("id"),o.getString("label"),o.getJSONArray("legs").objects().map{leg->leg.config()},
                o.optInt("widget"),AlertKind.valueOf(o.getString("type")),o.getBoolean("enabled"),o.getInt("time"),
                (0 until days.length()).map {i->days.getInt(i)}.toSet(),o.getBoolean("skip"),o.optLong("pause"),
                o.getInt("duration"),o.getInt("threshold"),o.getInt("transfer"),o.getInt("margin"),
                o.optBoolean("allowDelay"),o.getInt("alight"),o.getBoolean("vibrate"),o.optBoolean("route"),o.getLong("version"),Morning.read(o.optJSONObject("morning")))
        }.getOrNull() }
    }
}

data class RouteOption @JvmOverloads constructor(val title:String,val legs:List<Config>,val pins:List<String>,val alternate:List<Config> = emptyList(),val deadline:Int = -1)
object RouteChoices {
    var favorites:List<String> = emptyList()
    @Volatile var available:List<RouteOption> = emptyList()
    var minimum=3
    var hasCurrent=true
    fun update(raw:String){
        available=emptyList()
        if(raw.length>1500000)return
        runCatching {
            val o=JSONObject(raw)
            favorites=o.optJSONArray("stations")?.strings().orEmpty()
            val lines=o.getJSONObject("lines")
            hasCurrent=o.optBoolean("hasCurrent",true)
            minimum=o.optInt("transfer",3).coerceIn(0,30)
            available=o.getJSONArray("routes").objects().take(40).mapNotNull{ r->
                runCatching {
                    val rows=r.getJSONArray("legs").objects()
                    require(rows.size in 1..6)
                    fun configs(items:List<JSONObject>)=items.map{ leg->
                        val line=Line(lines.getJSONObject(leg.getString("line")))
                        require(line.id.matches(Regex("[A-Za-z0-9._-]{1,90}")))
                        val a=leg.getInt("from");val b=leg.getInt("to")
                        require(a in line.stops.indices&&b in line.stops.indices&&a!=b)
                        var dir=if(b>a)1 else -1
                        if(line.loop&&kotlin.math.abs(a-b)>line.size/2)dir*=-1
                        Config(line,a,dir,to=b,limit=2)
                    }
                    val legs=configs(rows).mapIndexed{i,c->if(i==0)c.copy(walk=r.optInt("walk").coerceIn(0,60)) else c}
                    val alt=configs(r.optJSONArray("alternate")?.objects()?.take(6).orEmpty())
                    RouteOption(r.getString("title").take(60),legs,rows.map{it.optString("pin").take(120)},
                        alt.filterRoute(legs),r.optInt("deadline",-1).takeIf{it in 0..1439}?:-1)
                }.getOrNull()
            }
        }
    }
}

internal val Departure.key get()="$time/$number/$end"
internal val Departure.delayMinutes get()=depart-time
internal fun Departure.validLocation()=loc.isNotBlank() && loc!="位置未確認" && loc!="位置不明"
internal fun Departure.destination()=if(end.endsWith("行")||end.endsWith("方面")||end=="行先不明")end else end+"行"
internal fun Departure.timeText()=when{
    cancelled->hm(time)+" 運休"
    delayed->hm(time)+" → "+hm(depart)
    subMinute->"◷ "+hm(depart)
    onTime->"✓ "+hm(depart)
    else->"◌ "+hm(time)
}
internal fun Departure.summary()=timeText()+"　"+kind+"　"+destination()
internal fun Config.boardTitle()=station+"駅　"+line.name
internal fun Config.destination()=to?.let{line.stops[it]}?:line.direction(from,dir)
internal fun Config.legTitle()=station+" → "+destination()

data class NoticeEvent(val title:String,val body:String,val important:Boolean=false,val train:Departure?=null)

// Keep an independent baseline per service. Missing observations never mean “recovered”.
internal fun changeFor(t:Departure,threshold:Int,memory:JSONObject):NoticeEvent?{
    val k=t.key
    if(t.cancelled){
        if(memory.optInt(k)==-1)return null
        memory.put(k,-1)
        return NoticeEvent("運休が確認されました",t.summary(),true,t)
    }
    if(!t.delayKnown||t.subMinute)return null
    val d=t.delayMinutes
    val prev=if(memory.has(k))memory.getInt(k) else null
    val title=when{
        prev==-1 -> "運行を再確認しました"
        prev!=null&&prev>0&&d==0 -> "定刻に戻りました"
        d>=threshold&&(prev==null||prev<threshold) -> "遅れが発生しています"
        prev!=null&&prev>=threshold&&d>prev&&d-prev>=3 -> "遅れが拡大しました"
        prev!=null&&prev>=threshold&&d<prev -> "遅れが縮小しました"
        else -> null
    }
    if(title!=null||prev==null||prev<threshold)memory.put(k,d)
    if(title==null || (title=="定刻に戻りました"&&!memory.optBoolean("warn:$k")))return null
    memory.put("warn:$k",d>0)
    return NoticeEvent(title,t.summary(),d>=10,t)
}

internal fun transferWarning(arrive:Int,planned:Departure,next:Departure?,minimum:Int,station:String):NoticeEvent?{
    val left=planned.depart-arrive
    if(left>=minimum&&!planned.cancelled)return null
    val detail=hm(arrive)+"着 → "+hm(planned.depart)+"発　"+when{
        planned.cancelled->"運休"
        left<0->"接続できません"
        else->"残り${left}分"
    }
    return NoticeEvent(station+"での乗り換えに注意",detail+(next?.let{"\n次の候補　"+it.summary()}?:""),true)
}

// Only a reported segment is used for station-count alarms. No interpolation between stops.
internal fun stopsLeft(c:Config,loc:String):Int?{
    val to=c.to?:return null
    val a=loc.split(" → ")
    val at=c.line.stops.indexOf(a.first().removeSuffix("付近"))
    if(at<0||(!loc.endsWith("付近")&&a.size!=2))return null
    val stops=(listOf(c.from)+c.line.ahead(c.from,c.dir)).map{it%c.line.size}
    val now=stops.indexOf(at%c.line.size)
    val end=stops.indexOf(to%c.line.size)
    if(now<0||end<now)return null
    if(a.size==2 && stops.getOrNull(now+1)?.let{c.line.stops[it]}!=a[1])return null
    return end-now
}
