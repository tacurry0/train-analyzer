package jp.tacurry.itsumono

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

internal fun Config.json()=JSONObject().put("line",line.obj).put("from",from).put("dir",dir)
    .put("walk",walk).put("ready",ready).put("to",to?:-1).put("mode",mode)
    .put("kinds",JSONArray(kinds.toList())).put("noPaid",noPaid).put("limit",limit).put("clockMode",clockMode)

internal fun JSONObject.config()=Config(Line(getJSONObject("line")),getInt("from"),getInt("dir"),
    optInt("walk"),optLong("ready"),optInt("to",-1).takeIf { it>=0 },optInt("mode",2),
    optJSONArray("kinds")?.strings()?.toSet()?:emptySet(),optBoolean("noPaid"),optInt("limit",2),optInt("clockMode").coerceIn(0,2))

data class Profile(val main:Config,val label:String="",val opacity:Int=100,val alt:Config?=null,
                   val days:Set<Int> = (1..5).toSet(),val start:Int=1020,val end:Int=1320,val follow:Boolean=false) {
    fun alternate(now:Long):Boolean {
        if(alt==null)return false
        val t=Instant.ofEpochMilli(now).atZone(tokyo)
        val m=t.hour*60+t.minute
        val d=t.dayOfWeek.value
        return if(start<end) d in days && m in start until end
            else (d in days && m>=start)||((d+5)%7+1 in days && m<end)
    }
    fun active(now:Long):Config {
        val c=if(alternate(now))alt!! else main
        return if(c.ready>0 && now-c.ready>=3600000L)c.copy(ready=0) else c
    }
    fun change(now:Long,c:Config)=if(alternate(now))copy(alt=c) else copy(main=c)
    fun duplicate()=copy(label="",
        main=main.copy(ready=0),alt=alt?.copy(ready=0))
    fun encode()=JSONObject().put("main",main.json()).put("label",label).put("opacity",opacity)
        .put("alt",alt?.json()).put("days",JSONArray(days.toList())).put("start",start).put("end",end).put("follow",follow).toString()
    companion object {
        fun decode(s:String?)=s?.let { runCatching {
            val o=JSONObject(it)
            val d=o.getJSONArray("days")
            Profile(o.getJSONObject("main").config(),o.optString("label"),o.optInt("opacity",100),
                o.optJSONObject("alt")?.config(),(0 until d.length()).map{n->d.getInt(n)}.toSet(),
                o.getInt("start"),o.getInt("end"),o.optBoolean("follow"))
        }.getOrNull() }
    }
}

// Store only the visible candidates. Recheck their observation deadlines whenever re-rendered.
fun Result.encode()=JSONObject().put("stamp",stamp).put("fallback",fallback).put("failed",failed)
    .put("error",error).put("trains",JSONArray().also { a -> trains.forEach {
        a.put(JSONObject().put("time",it.time).put("dep",it.depart).put("arr",it.arrival?:-1)
            .put("kind",it.kind).put("end",it.end).put("loc",it.loc).put("est",it.estimated)
            .put("known",it.delayKnown).put("until",it.validUntil).put("cancelled",it.cancelled).put("subMinute",it.subMinute))
    }}).toString()

fun cachedResult(s:String?,c:Config,now:Long):Result?=s?.let { runCatching {
    val o=JSONObject(it)
    val stamp=o.getLong("stamp")
    if(now-stamp !in 0..900000L||minute(stamp)>minute(now))return null
    val rows=o.getJSONArray("trains").objects().map { t ->
        Departure(t.getInt("time"),t.getInt("dep"),t.getInt("arr").takeIf { v->v>=0 },
            t.getString("kind"),t.getString("end"),t.getString("loc"),t.getBoolean("est"),
            t.getBoolean("known"),t.getLong("until"),t.optBoolean("cancelled"),t.optBoolean("subMinute")).at(now)
    }.filter { t->t.depart>=c.cutoff(now) }
        .sortedBy { t->if(c.to!=null)t.arrival?:Int.MAX_VALUE else t.depart }
    Result(rows,emptyList(),o.optBoolean("fallback"),o.optString("error"),stamp,o.optBoolean("failed"))
}.getOrNull() }

fun automatic(c:Config,d:Result,now:Long):Boolean {
    val t=d.trains.firstOrNull()?:return false
    return t.depart-minute(now) in 0..5 && t.loc.isNotBlank() && t.loc!="位置未確認" && t.loc!="位置不明" && !t.cancelled && t.validUntil>now
}

fun Config.cacheKey()=query()+"-"+station+"-"+line.stops.size
