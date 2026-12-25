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
        prefs(c).edit().remove("plan:$id").remove("state:$id").apply()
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
    fun state(c:Context,p:AlertPlan,begin:Long):JSONObject{
        val o=runCatching { JSONObject(prefs(c).getString("state:${p.id}",null)?:"{}") }.getOrElse{JSONObject()}
        return if(o.optLong("begin")==begin)o else JSONObject().put("begin",begin)
    }
    fun storeState(c:Context,p:AlertPlan,state:JSONObject){
        prefs(c).edit().putString("state:${p.id}",state.toString()).apply()
    }
}
