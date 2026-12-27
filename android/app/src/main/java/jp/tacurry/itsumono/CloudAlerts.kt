package jp.tacurry.itsumono

import android.app.Application
import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

class TrainApp:Application(){
    override fun onCreate(){
        super.onCreate()
        RailNotice.createChannels(this)
        CloudAlerts.restore(this)
    }
}

object CloudAlerts{
    private val executor=Executors.newSingleThreadExecutor()
    private fun setup(c:Context,config:JSONObject){
        if(FirebaseApp.getApps(c).isNotEmpty())return
        val opts=FirebaseOptions.Builder()
            .setApplicationId(config.getString("appId")).setApiKey(config.getString("apiKey"))
            .setGcmSenderId(config.getString("senderId")).setProjectId(config.getString("projectId")).build()
        FirebaseApp.initializeApp(c,opts)
    }
    fun restore(c:Context){
        val store=AlertStore.prefs(c)
        if(!store.getBoolean("cloud",false))return
        val raw=store.getString("config",null)?:return
        runCatching{setup(c,JSONObject(raw))}
    }
    fun status(c:Context):String{
        val db=AlertStore.prefs(c)
        return if(!db.getBoolean("cloud",false))"端末で通知" else db.getString("cloudStatus","配信状態を確認中…")!!
    }
    private fun registration(c:Context,token:String,plans:JSONArray,remove:Boolean){
        val db=AlertStore.prefs(c)
        val installation=db.getString("installation",null)?:UUID.randomUUID().toString().also{
            db.edit().putString("installation",it).apply()
        }
        val value=JSONObject().put("installation",installation).put("token",token).put("plans",plans)
        val http=URL("$SITE/api/android/alerts").openConnection() as HttpURLConnection
        try{
            http.requestMethod=if(remove)"DELETE" else "POST"
            http.doOutput=true;http.connectTimeout=5000;http.readTimeout=7000
            http.instanceFollowRedirects=false
            http.setRequestProperty("Content-Type","application/json")
            http.outputStream.use{it.write(value.toString().toByteArray())}
            check(http.responseCode in 200..299)
            check(JSONObject(http.inputStream.bufferedReader().use{it.readText()}).optBoolean("ok"))
        }finally{http.disconnect()}
    }
    fun enable(context:Context,enabled:Boolean){
        val c=context.applicationContext
        val db=AlertStore.prefs(c)
        db.edit().putBoolean("cloud",enabled).remove("cloudStatus").apply()
        if(!enabled){
            db.edit().putBoolean("removePending",db.contains("installation")).apply()
            if(FirebaseApp.getApps(c).isNotEmpty())runCatching{FirebaseMessaging.getInstance().deleteToken()}
        }
        sync(c,true)
    }
    fun sync(context:Context,force:Boolean=false){
        val c=context.applicationContext
        val db=AlertStore.prefs(c)
        if(!db.getBoolean("cloud",false)&&!db.getBoolean("removePending",false))return
        executor.execute{
            if(!db.getBoolean("cloud",false)){
                if(db.getBoolean("removePending",false))runCatching{
                    registration(c,"",JSONArray(),true)
                    db.edit().remove("removePending").remove("config").apply()
                }
                return@execute
            }
            val now=System.currentTimeMillis()
            val plans=JSONArray()
            AlertStore.all(c).filter{it.enabled}.forEach{p->
                val resolved=AlertStore.resolve(c,p,p.inWindow(now)?:p.next(now)?:now)
                val a=resolved.first
                val at=p.time-if(p.type==AlertKind.LEAVE)a.walk+p.margin else 0
                plans.put(JSONObject().put("id",p.id).put("version",p.version)
                    .put("line",a.line.id).put("from",a.from).put("to",a.to).put("dir",a.dir)
                    .put("walk",a.walk).put("kinds",JSONArray(a.kinds.toList())).put("excludePaid",a.noPaid)
                    .put("limit",a.limit).put("start",at).put("days",JSONArray(p.days.toList())).put("skip",p.skip)
                    .put("pause",p.pauseThrough).put("duration",p.duration).put("threshold",p.threshold)
                    .apply{if(p.type==AlertKind.MORNING)put("watch",resolved.cloudWatch())})
            }
            if(!force&&db.getString("uploaded",null)==plans.toString()&&now-db.getLong("synced",0)<21600000)return@execute
            val message=runCatching{
                val cfg=JSONObject(RailApi.get("android/config?app="+c.packageName))
                check(cfg.optBoolean("enabled"))
                db.edit().putString("config",cfg.toString()).apply()
                setup(c,cfg)
                val token=Tasks.await(FirebaseMessaging.getInstance().token,15,TimeUnit.SECONDS)
                if(!db.getBoolean("cloud",false))return@execute
                val limited=cfg.optInt("morning")<1&&plans.objects().any{it.has("watch")}
                val compatible=if(limited)JSONArray(plans.objects().filterNot{it.has("watch")}) else plans
                registration(c,token,compatible,false)
                db.edit().putString("uploaded",plans.toString()).putLong("synced",now).remove("removePending").apply()
                if(limited)"見守りは端末のみ（サーバー更新待ち）" else "端末で通知 ＋ サーバーで遅れを監視"
            }.getOrElse{"端末で通知（サーバー未接続）"}
            db.edit().putString("cloudStatus",message).apply()
        }
    }
}

class TrainMessages:FirebaseMessagingService(){
    override fun onNewToken(token:String){CloudAlerts.sync(this,true)}
    override fun onMessageReceived(message:RemoteMessage){
        val db=AlertStore.prefs(this)
        if(!db.getBoolean("cloud",false))return
        val d=message.data
        val now=System.currentTimeMillis()
        val until=d["until"]?.toLongOrNull()?:return
        if(until-now !in 1..180000L)return
        val p=AlertStore.read(this,d["id"]?.toIntOrNull()?:return)?:return
        if(p.version!=d["version"]?.toLongOrNull())return
        val begin=p.inWindow(now)?:return
        val rule=AlertStore.resolve(this,p,now)
        if(d["line"]!=rule.first.line.id || d["stationIndex"]!=rule.first.from.toString())return
        if(p.type==AlertKind.MORNING){
            val info=runCatching{JSONObject(d["morning"]?:return)}.getOrNull()?:return
            if(now-info.optLong("at") !in -10000L..120000L)return
            synchronized(AlertStore){
                if(!db.getBoolean("cloud",false)||RideService.activePlan==p.id||AlertStore.read(this,p.id)?.version!=p.version)return
                val state=AlertStore.state(this,p,begin)
                if(state.optBoolean("departed")||info.optLong("at")<=state.optLong("eventAt"))return
                db.edit().putLong("received",now).apply()
                AlertStore.compare(this,p,info,now)
                val kind=MorningCheck.decide(rule,info,state)
                if(kind!=null){
                    val r=MorningReport(rule,info,kind)
                    RailNotice.morning(this,r,begin+p.duration*MINUTE)
                    state.put("status",r.heading).put("report",info.put("event",kind))
                }
                AlertStore.storeState(this,p,state)
            }
            return
        }
        if(p.route&&p.type!=AlertKind.WATCH){
            // Legacy pushes contain one leg only. Verify the full trip before warning.
            AlertReceiver.run(this,p)
            return
        }
        val row=runCatching{JSONObject(d["row"]?:return)}.getOrNull()?:return
        val t=select(rule.first,listOf(row),now,minute(now)).firstOrNull()?:return
        if(t.validUntil<=now)return
        db.edit().putLong("received",now).apply()
        synchronized(AlertStore){
            if(!db.getBoolean("cloud",false)||RideService.activePlan==p.id||AlertStore.read(this,p.id)?.version!=p.version)return
            val state=AlertStore.state(this,p,begin)
            val event=changeFor(t,p.threshold,state)?:return
            val channel=when{event.important->RailNotice.RISK;t.onTime->RailNotice.BOARD;else->RailNotice.DELAY}
            if(RailNotice.event(this,p.id*10+1,event.copy(title=rule.first.station+"駅　"+event.title),channel,until-now,p.id,rule.first))
                AlertStore.storeState(this,p,state)
        }
    }
}
