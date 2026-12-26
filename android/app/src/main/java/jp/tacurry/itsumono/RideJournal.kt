package jp.tacurry.itsumono

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal fun Departure.onBoardAt(now:Long):Departure =
    if(validUntil>now||depart>minute(now)||depart==time)at(now)
    else copy(delayKnown=false,estimated=true,loc="",cancelled=false,subMinute=false,validUntil=0,stopsRemaining=null)

internal fun rideDay(now:Long)=japan(now-180*MINUTE).toLocalDate().toEpochDay()

// Store observed delays separately. An expired observation must never be a new "on time" signal.
internal fun Departure.record()=JSONObject().put("time",time).put("depart",depart)
    .put("arrival",arrival).put("kind",kind).put("end",end).put("loc",loc)
    .put("estimated",estimated).put("known",delayKnown).put("until",validUntil)
    .put("cancelled",cancelled).put("sub",subMinute).put("number",number)
    .put("platform",platform).put("arrivalPlatform",arrivalPlatform).put("left",stopsRemaining)

internal fun JSONObject.departure()=Departure(getInt("time"),getInt("depart"),optInt("arrival",-1).takeIf{it>=0},
    optString("kind"),optString("end"),optString("loc"),optBoolean("estimated"),optBoolean("known"),optLong("until"),
    optBoolean("cancelled"),optBoolean("sub"),optString("number"),optString("platform"),optString("arrivalPlatform"),
    optInt("left",-1).takeIf{it>=0})

internal fun Config.section():String{
    val a=if(line.loop&&from==0&&dir<0)line.stops.lastIndex else from
    val b=if(line.loop&&to==0&&dir>0)line.stops.lastIndex else to
    return line.id+"/"+a+"/"+(b?.toString()?:"dir"+dir)
}

internal fun railKey(x:JSONObject)=x.optInt("time").toString()+"/"+x.optString("number")+"/"+x.optString("end")

internal fun mergeCalls(saved:List<JSONObject>,fresh:JSONObject,now:Long):List<JSONObject>{
    val times=linkedMapOf<String,JSONObject>()
    val minute=minute(now)
    val cutoff=now-180*MINUTE
    fun add(t:JSONObject){
        val whenSeen=t.optLong("seen")
        if(whenSeen !in cutoff..now || rideDay(whenSeen)!=rideDay(now))return
        val time=t.optInt("time",-1)
        if(time !in 180..1619 || time>minute+180||time+t.optInt("pastDelay",0)<minute-180)return
        times[railKey(t)]=t
    }
    saved.forEach(::add)
    val stamp=fresh.optLong("ts",now)
    if(rideDay(stamp)!=rideDay(now)||stamp<cutoff||stamp>now+60000)return times.values.toList()
    for(field in listOf("past","rows","inTransit")){
        for(row in fresh.optJSONArray(field)?.objects().orEmpty()){
            val prev=times[railKey(row)]
            val x=JSONObject(row.toString()).put("seen",minOf(stamp,now))
            val log=JSONArray()
            val from=prev?.optJSONArray("log")?.objects().orEmpty().filter{it.optLong("at")>=cutoff}.takeLast(89)
            from.forEach{log.put(it)}
            val live=row.optLong("until")>now&&row.optLong("at") in cutoff..(now+10000)
            if(live&&row.optLong("at")>(from.lastOrNull()?.optLong("at")?:0)){
                log.put(JSONObject().put("at",row.getLong("at")).put("delay",row.opt("delay")).put("loc",row.optString("loc")))
            }
            if(log.length()>0)x.put("log",log)
            val previous=from.lastOrNull{it.optInt("delay",-1)>=0}
            val lag=if(live&&row.optInt("delay",-1)>=0)row.optInt("delay") else previous?.optInt("delay")
            if(lag!=null)x.put("pastDelay",lag)
            val last=log.optJSONObject(log.length()-1)
            val at=last?.optLong("at")?:0
            if(at>x.optLong("historyAt")&&last!=null){
                x.put("historyAt",at).put("historyLoc",last.optString("loc"))
            }
            if(!live&&prev!=null&&field=="past"&&prev.optBoolean("leftStation"))x.put("leftStation",true)
            if(live&&row.optBoolean("cancelled")||!live&&prev?.optBoolean("wasCancelled")==true)x.put("wasCancelled",true)
            if(field=="inTransit")x.put("leftStation",true)
            if(!live&&prev!=null&&prev.optLong("until")>now&&field=="past")continue
            if(!live){x.remove("delay");x.remove("at");x.remove("until");x.remove("loc");x.remove("remainingStops")}
            add(x)
        }
    }
    return times.values.sortedBy{it.optInt("time")}
}

internal object RideJournal{
    private fun db(c:Context)=c.getSharedPreferences("ride-journal-v1",0)
    private fun calls(c:Context)=c.getSharedPreferences("recent-calls-v1",0)
    private fun read(c:Context,key:String)=runCatching{JSONArray(calls(c).getString("rows:"+key,"[]")).objects()}.getOrDefault(emptyList())
    @Synchronized fun observe(c:Context,key:String,feed:JSONObject,now:Long=System.currentTimeMillis()):JSONObject{
        if(!feed.has("rows")||feed.optString("unavailable")=="table")return feed
        val entries=mergeCalls(read(c,key),feed,now)
        val store=calls(c)
        val edit=store.edit()
        val stamps=store.all.filterKeys{it.startsWith("stamp:")&&it!="stamp:"+key}
            .entries.sortedByDescending{it.value as Long}
        stamps.forEachIndexed{i,e->
            if(i>=39||now-(e.value as Long)>180*MINUTE||rideDay(e.value as Long)!=rideDay(now))
                edit.remove(e.key).remove("rows:"+e.key.substringAfter(':'))
        }
        edit.putLong("stamp:"+key,now).putString("rows:"+key,JSONArray(entries).toString()).apply()
        val past=JSONArray()
        entries.filter{it.optInt("time")+it.optInt("pastDelay")<minute(now)||it.optBoolean("leftStation")}.forEach{
            past.put(JSONObject(it.toString()).apply{remove("log")})
        }
        return feed.put("past",past)
    }
    fun candidates(c:Context,leg:Config,now:Long):List<Pair<Departure,JSONObject>>{
        val data=mergeCalls(read(c,leg.section()),JSONObject(),now)
        return data.mapNotNull{x->
            if(x.optBoolean("wasCancelled"))return@mapNotNull null
            val row=select(leg.copy(limit=1),listOf(x),now,0).firstOrNull()?:return@mapNotNull null
            val lag=x.optInt("pastDelay",-1)
            val t=if(!row.delayKnown&&lag>=0&&row.time+lag<=minute(now))
                row.copy(depart=row.time+lag,arrival=row.arrival?.plus(lag),estimated=true) else row
            if(t.cancelled)null else t to x
        }.sortedBy{it.first.depart}
    }
    fun active(c:Context,now:Long=System.currentTimeMillis()):JSONObject?{
        val raw=db(c).getString("active",null)?:return null
        val saved=runCatching{JSONObject(raw)}.getOrNull()?:return null
        val stamp=saved.optLong("ts")
        if(rideDay(stamp)!=rideDay(now)||now-stamp !in 0..180*MINUTE){finish(c);return null}
        return saved
    }
    fun save(c:Context,value:JSONObject){db(c).edit().putString("active",value.toString()).apply()}
    fun archive(c:Context):List<JSONObject>{
        val store=db(c)
        val all=runCatching{JSONArray(store.getString("archive","[]")).objects()}.getOrDefault(emptyList())
        val keep=all.filter{System.currentTimeMillis()-it.optLong("ts") in 0..7*1440*MINUTE}
        if(keep.size!=all.size)store.edit().putString("archive",JSONArray(keep).toString()).apply()
        return keep
    }
    fun discard(c:Context){db(c).edit().remove("active").apply()}
    fun finish(c:Context){
        val raw=db(c).getString("active",null)?:return
        val saved=runCatching{JSONObject(raw)}.getOrNull()?:return
        saved.remove("undo");saved.remove("state")
        val items=(listOf(saved)+archive(c)).filter{System.currentTimeMillis()-it.optLong("ts") in 0..7*1440*MINUTE}
        db(c).edit().remove("active").putString("archive",JSONArray(items).toString()).apply()
    }
    fun reopen(c:Context,x:JSONObject){
        val items=archive(c).filterNot{it.optLong("ts")==x.optLong("ts")&&it.optString("plan")==x.optString("plan")}
        db(c).edit().putString("active",x.toString()).putString("archive",JSONArray(items).toString()).apply()
    }
    @Synchronized fun prune(c:Context){
        archive(c)
        val now=System.currentTimeMillis()
        val store=calls(c)
        val edit=store.edit()
        for((k,v)in store.all)if(k.startsWith("stamp:")&&v is Long&&(rideDay(now)!=rideDay(v)||now-v !in 0..180*MINUTE))
            edit.remove(k).remove("rows:"+k.substringAfter(':'))
        edit.apply()
    }
    @Synchronized fun clear(c:Context){db(c).edit().remove("archive").apply();calls(c).edit().clear().apply()}
}
