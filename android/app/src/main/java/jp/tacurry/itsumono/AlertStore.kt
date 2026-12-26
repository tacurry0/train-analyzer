package jp.tacurry.itsumono

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object AlertStore {
    fun prefs(c:Context)=c.getSharedPreferences("train-alerts-v1",Context.MODE_PRIVATE)
    @Synchronized fun newId(c:Context):Int{
        val db=prefs(c)
        val id=db.getInt("lastId",100)+1
        db.edit().putInt("lastId",id).apply()
        return id
    }
    fun read(c:Context,id:Int)=AlertPlan.decode(prefs(c).getString("plan:$id",null))
    fun all(c:Context)=prefs(c).all.filterKeys {it.startsWith("plan:")}.values
        .mapNotNull{AlertPlan.decode(it as? String)}.sortedBy{it.time}
    fun resolve(c:Context,plan:AlertPlan,now:Long):AlertPlan{
        if(plan.widget==0)return plan
        val conf=Boards.profile(c,plan.widget)?.active(now)?:return plan
        return plan.copy(legs=listOf(conf.copy(ready=0,walk=plan.first.walk,limit=plan.first.limit)))
    }
    @Synchronized fun put(c:Context,p:AlertPlan){
        val copy=p.copy(version=System.currentTimeMillis())
        prefs(c).edit().putString("plan:${p.id}",copy.encode()).remove("state:${p.id}").apply()
        if(!p.enabled||p.pauseThrough>=dayKey(System.currentTimeMillis()))RailNotice.cancel(c,p.id)
        AlertTimer.schedule(c,copy)
        CloudAlerts.sync(c)
    }
    @Synchronized fun remove(c:Context,id:Int){
        prefs(c).edit().remove("typical:$id").remove("plan:$id").remove("state:$id").apply()
        AlertTimer.cancel(c,id)
        RailNotice.cancel(c,id)
        CloudAlerts.sync(c)
    }
    fun todayOff(c:Context,id:Int){
        read(c,id)?.let{put(c,it.copy(pauseThrough=dayKey(System.currentTimeMillis())))}
    }
    @Synchronized fun history(c:Context,title:String,body:String){
        val store=prefs(c)
        val recent=history(c).take(49)
        val now=System.currentTimeMillis()
        val entry=JSONObject().put("at",now).put("title",title).put("body",body)
        store.edit().putString("history",JSONArray(listOf(entry)+recent).toString()).putLong("lastPost",now).apply()
    }
    fun history(c:Context)=runCatching { JSONArray(prefs(c).getString("history","[]")).objects() }.getOrDefault(emptyList())
    // Only daily averages are retained on this device, never a long-term train trace.
    fun compare(c:Context,p:AlertPlan,s:JSONObject,now:Long){
        val series=s.series()
        if(series.size<3)return
        val db=prefs(c)
        val key="typical:"+p.id
        val stamp=japan(now)
        val today=stamp.toLocalDate().toEpochDay()
        val bucket=listOf(p.first.line.id,p.first.from,p.first.dir,stamp.dayOfWeek.value,stamp.hour).joinToString("/")
        val entries=JSONArray(db.getString(key,"[]")).objects().filter{today-it.getLong("day") in 0L..56L}.toMutableList()
        val past=entries.filter{it.getString("bucket")==bucket&&it.getLong("day")<today}
        if(past.size>=3)s.put("typical",past.map{it.getDouble("sum")/it.getInt("count")}.average().toInt())
        val row=entries.find{it.getString("bucket")==bucket&&it.getLong("day")==today}
            ?:JSONObject().put("bucket",bucket).put("day",today).also{entries.add(it)}
        row.put("count",row.optInt("count")+1).put("sum",row.optDouble("sum",0.0)+series.average())
        db.edit().putString(key,JSONArray(entries).toString()).apply()
    }
    fun state(c:Context,p:AlertPlan,begin:Long):JSONObject{
        val o=runCatching { JSONObject(prefs(c).getString("state:${p.id}",null)?:"{}") }.getOrElse{JSONObject()}
        return if(o.optLong("begin")==begin)o else JSONObject().put("begin",begin)
    }
    fun storeState(c:Context,p:AlertPlan,state:JSONObject){
        prefs(c).edit().putString("state:${p.id}",state.toString()).apply()
    }
}
