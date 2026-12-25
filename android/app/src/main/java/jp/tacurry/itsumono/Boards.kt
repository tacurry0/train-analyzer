package jp.tacurry.itsumono

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import org.json.JSONObject

object Boards {
    private fun db(c:Context)=c.getSharedPreferences("widgets-v3",0)
    fun component(c:Context)=ComponentName(c,TrainWidgetProvider::class.java)
    fun ids(c:Context)=AppWidgetManager.getInstance(c).getAppWidgetIds(component(c))
    fun profile(c:Context,id:Int)=Profile.decode(db(c).getString("profile:$id",null))
    fun save(c:Context,id:Int,p:Profile) {
        db(c).edit().putString("profile:$id",p.encode()).remove("cache:$id")
            .remove("mode:$id").remove("until:$id").apply()
    }
    fun delete(c:Context,id:Int) {
        val edit=db(c).edit()
        for(key in listOf("profile","cache","key","mode","until","active","train","modeKey"))edit.remove("$key:$id")
        edit.apply()
    }
    fun draft(c:Context)=profile(c,0)
    // Old releases had a single shared preference. Copy it once, never share subsequent edits.
    @Synchronized fun migrate(c:Context) {
        if(db(c).getBoolean("migrated",false))return
        val old=c.getSharedPreferences("board-v2",0)
        val legacy=runCatching {
            val obj=old.getString("line",null)?:return@runCatching null
            Profile(Config(Line(JSONObject(obj)),old.getInt("from",0),old.getInt("dir",1),
                old.getInt("walk",0),old.getLong("ready",0L),old.getInt("to",-1).takeIf { it>=0 },old.getInt("mode",2),
                old.getStringSet("kinds",emptySet())!!.toSet(),old.getBoolean("paid",false),old.getInt("limit",2)))
        }.getOrNull()
        if(legacy!=null){
            for(id in ids(c))if(profile(c,id)==null)save(c,id,legacy)
            if(draft(c)==null)save(c,0,legacy)
        }
        db(c).edit().putBoolean("migrated",true).apply()
    }
    fun cache(c:Context,id:Int,s:Config,d:Result){
        db(c).edit().putString("key:$id",s.cacheKey()).putString("cache:$id",d.encode()).apply()
    }
    fun cached(c:Context,id:Int,s:Config,now:Long):Result? {
        val p=db(c)
        if(p.getString("key:$id",null)!=s.cacheKey())return null
        return cachedResult(p.getString("cache:$id",null),s,now)
    }
    fun near(c:Context,id:Int,s:Config,d:Result,now:Long):Boolean {
        if(s.mode!=2)return s.mode==1
        val p=db(c)
        if(p.getLong("until:$id",0)>now && p.getString("modeKey:$id",null)==s.cacheKey() &&
            (p.getInt("train:$id",-1)==-1||p.getInt("train:$id",-1)==d.trains.firstOrNull()?.time))
            return p.getBoolean("mode:$id",false)
        return automatic(s,d,now)
    }
    fun toggle(c:Context,id:Int,p:Profile,d:Result,now:Long){
        val s=p.active(now)
        val next=!near(c,id,s,d,now)
        val edit=db(c).edit()
        if(s.mode==2){
            edit.putLong("until:$id",now+600000L).putInt("train:$id",d.trains.firstOrNull()?.time?:-1)
                .putString("modeKey:$id",s.cacheKey()).putBoolean("mode:$id",next)
        }else edit.putString("profile:$id",p.change(now,s.copy(mode=if(next)1 else 0)).encode())
        edit.apply()
    }
    fun touch(c:Context,id:Int){ db(c).edit().putLong("active:$id",System.currentTimeMillis()+600000).apply() }
    fun active(c:Context,id:Int,now:Long)=db(c).getLong("active:$id",0)>now
    fun stage(c:Context,token:String,p:Profile){
        save(c,0,p)
        val store=db(c)
        val edit=store.edit()
        store.all.keys.filter { it.startsWith("pending:") && (it.substringAfter(':').toLongOrNull()?:0)<System.currentTimeMillis()-86400000 }.forEach { edit.remove(it) }
        edit.putString("pending:$token",p.encode()).apply()
    }
    fun consume(c:Context,token:String):Profile? {
        val result=Profile.decode(db(c).getString("pending:$token",null))
        db(c).edit().remove("pending:$token").apply()
        return result
    }
}
