package jp.tacurry.itsumono

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.*
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject
import java.util.concurrent.*

object AlertTimer{
    fun pending(c:Context,id:Int,what:String)=PendingIntent.getBroadcast(c,id,
        Intent(c,AlertReceiver::class.java).setAction(what).putExtra("id",id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    fun exact(c:Context)=Build.VERSION.SDK_INT<31||c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
    fun cancel(c:Context,id:Int){
        c.getSystemService(AlarmManager::class.java).cancel(pending(c,id,"tick"))
        AlertStore.prefs(c).edit().remove("alarm:$id").apply()
    }
    private fun arm(c:Context,stamp:Long,what:PendingIntent,exactTime:Boolean){
        val alarm=c.getSystemService(AlarmManager::class.java)
        if(exactTime&&exact(c)){
            try{alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,stamp,what);return}
            catch(_:SecurityException){ /* Permission changed while scheduling. */ }
        }
        alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,stamp,what)
    }
    fun test(c:Context)=arm(c,System.currentTimeMillis()+30000,pending(c,0,"test"),true)
    fun reschedule(c:Context){
        AlertStore.all(c).forEach{schedule(c,it)}
    }
    fun schedule(c:Context,p:AlertPlan,following:Boolean=false){
        val now=System.currentTimeMillis()
        val window=p.inWindow(now)
        val state=window?.let{AlertStore.state(c,p,it)}
        var target=p.next(now)
        var punctual=true
        if(window!=null && state!=null&&!state.optBoolean("departed")){
            val end=window+p.duration*MINUTE
            val check=when{
                !following&&state.optLong("checked")==0L->now+1500
                state.optLong("later")>now->minOf(state.getLong("later"),now+MINUTE)
                else->maxOf(now+3000,state.optLong("checked",now)+2*MINUTE)
            }
            if(check<end&&check<(target?:Long.MAX_VALUE)){
                target=check
                punctual=state.optLong("later")==check
            }
        }
        if(target==null){cancel(c,p.id);return}
        AlertStore.prefs(c).edit().putLong("alarm:${p.id}",target).apply()
        arm(c,target,pending(c,p.id,"tick"),punctual)
    }
}

class AlertReceiver:BroadcastReceiver(){
    companion object{
        val work=Executors.newFixedThreadPool(5)
        private val running=ConcurrentHashMap.newKeySet<Int>()
        fun run(c:Context,p:AlertPlan,manual:Boolean=false){
            if(!running.add(p.id))return
            try{
                val now=System.currentTimeMillis()
                val begin=p.inWindow(now)?:if(manual)now else return
                if(!RailNotice.enabled(c)||(!manual&&RideService.activePlan==p.id))return
                val plan=AlertStore.resolve(c,p,now)
                val data=AlertData.fetch(plan)
                // Push can arrive while the HTTP request is running. Read the latest baseline here.
                synchronized(AlertStore){
                    val latest=AlertStore.read(c,p.id)?:return
                    if(latest.version!=p.version||(!manual&&RideService.activePlan==p.id))return
                    val whenDone=System.currentTimeMillis()
                    if(!manual && p.inWindow(whenDone)!=begin)return
                    val state=AlertStore.state(c,p,begin)
                    if(!manual&&state.optBoolean("departed"))return
                    render(c,plan,data,begin,state,whenDone,manual)
                    if(!manual)AlertStore.storeState(c,p,state)
                }
            }finally{running.remove(p.id)}
        }
        internal fun render(c:Context,p:AlertPlan,data:List<BoardFeed>,begin:Long,state:JSONObject,now:Long,manual:Boolean){
            val feed=data.first()
            val rows=eligible(p.first,feed,now)
            state.put("checked",now).remove("later")
            val end=begin+p.duration*MINUTE
            if(p.type==AlertKind.MORNING){
                val info=MorningCheck.assess(p,data,now,state)
                if(!manual)AlertStore.compare(c,p,info,now)
                val kind=MorningCheck.decide(p,info,state)
                val observed=info.series().isNotEmpty()||info.optBoolean("known")
                val report=MorningReport(p,info,kind?:when{
                    info.optBoolean("cancel")->"cancel"
                    info.has("deadline")&&info.optInt("arrival")>info.optInt("deadline")&&info.optBoolean("evidence")->"deadline"
                    !observed->"missing"
                    info.optBoolean("gap")||info.optBoolean("bunched")||info.optBoolean("stopped")||info.optInt("lag")>=p.threshold||info.series().count{it>=p.threshold}>=2->"delay"
                    else->"normal"
                })
                state.put("report",info.put("event",report.kind))
                state.put("status",if(kind!=null||report.suggestion!=null||report.risk)report.heading else if(observed)report.delayText else "遅れ未確認")
                if(info.has("typical"))state.put("status",state.getString("status")+"　平常 "+info.getInt("typical")+"分")
                if(manual||kind!=null)RailNotice.morning(c,report,if(manual)now+3*MINUTE else end)
                return
            }
            val first=if(p.type==AlertKind.LEAVE&&!manual)p.leaveTarget(begin,feed,now) else rows.firstOrNull()
            val heading=p.first.boardTitle()
            val lateNotice=p.type==AlertKind.LEAVE && !manual && first!=null && p.leaveDue(begin,first)>now+1000
            if(lateNotice)state.put("later",p.leaveDue(begin,first!!))
            val visible=if(p.type==AlertKind.LEAVE&&!manual)listOfNotNull(first) else rows.take(p.first.limit)
            val sent=state.optBoolean("sent")
            if(manual||(!sent&&!lateNotice&&p.type!=AlertKind.WATCH)){
                val text=when{
                    first==null&&feed.failed->"運行情報を取得できません。更新してください。"
                    first==null->"条件に合う列車がありません"
                    p.type==AlertKind.LEAVE&&!manual->first.summary()
                    else->p.boardText(rows)
                }
                val title=if(p.type==AlertKind.LEAVE&&!manual)"出発の時間です　"+p.first.station+"駅" else heading
                val expiry=if(first!=null)minOf(end,now-now%MINUTE+(first.depart-minute(now)+1)*MINUTE) else now+3*MINUTE
                val shown=RailNotice.board(c,p,title,text,expiry,first?.key?:"",manual,visible)
                if(shown&&first!=null)state.put("sent",true).put("display",first.key)
                if(first==null&&shown)state.put("sent",true).put("unavailable",true)
            }else if(sent&&p.type!=AlertKind.WATCH&&first!=null&&!lateNotice&&
                (p.type==AlertKind.BOARD||state.optString("display")==first.key||state.optBoolean("unavailable"))){
                if(RailNotice.manager(c).activeNotifications.any{it.id==p.id*10}){
                    RailNotice.board(c,p,if(p.type==AlertKind.LEAVE)"出発の時間です　"+p.first.station+"駅" else heading,
                        if(p.type==AlertKind.LEAVE)first.summary() else p.boardText(rows),
                        minOf(end,now-now%MINUTE+(first.depart-minute(now)+1)*MINUTE),first.key,true,visible)
                }
                state.put("display",first.key).put("unavailable",false)
            }
            if(manual)return
            val previous=state.optString("key")
            val original=feed.rows.firstOrNull {it.key==previous}
            val watch=if(p.type==AlertKind.LEAVE)listOfNotNull(first,original) else
                (listOfNotNull(original)+feed.rows.filter{it.depart>=p.first.cutoff(now)}.take(p.first.limit))
            val candidates=watch.distinctBy {it.key}
            val events=candidates.mapNotNull{t->changeFor(t.at(now),p.threshold,state)}
            val order=if(first!=null&&original!=null&&!original.cancelled&&original.depart>first.depart)
                NoticeEvent("発車順が変わりました",first.summary()) else null
            val impact=first?.let{tripImpact(p,data,it,now)}
            val changed=if(first!=null&&p.type!=AlertKind.WATCH)impactChange(impact,first.key,state) else null
            val event=events.firstOrNull{it.important}?:changed?:order?:events.firstOrNull{
                p.type==AlertKind.WATCH||impact==null||it.train?.key!=first?.key||(!p.route&&it.train!=null)
            }
            if(event!=null){
                val channel=when{event.important->RailNotice.RISK;event.title.contains("定刻")->RailNotice.BOARD;else->RailNotice.DELAY}
                RailNotice.event(c,p.id*10+1,event.copy(title=p.first.station+"駅　"+event.title),channel,minOf(end-now,5*MINUTE),p.id,p.first)
            }
            if(first!=null)state.put("key",first.key)
            if(first!=null && p.legs.size>1){
                var from=first
                for(index in 0 until p.legs.lastIndex){
                    val saved=state.optString("connecting:$index")
                    val prev=data[index+1].rows.firstOrNull{it.key==saved}
                    val link=chooseLink(p,data,index,from?:break,prev,now)?:break
                    if(link.warning!=null&&link.target==null&&state.optString("warned:$index")!=saved){
                        RailNotice.event(c,p.id*10+2,link.warning)
                        state.put("warned:$index",saved)
                    }
                    val next=link.target?:break
                    state.put("connecting:$index",next.key)
                    from=next
                }
            }
        }
    }
    override fun onReceive(c:Context,i:Intent){
        val id=i.getIntExtra("id",0)
        when(i.action){
            "test"->{RailNotice.test(c);return}
            "pause"->{AlertStore.todayOff(c,id);return}
            "tick","manual"->Unit
            else->{AlertTimer.reschedule(c);CloudAlerts.sync(c);return}
        }
        val p=AlertStore.read(c,id)?:return
        val manual=i.action=="manual"
        if(!manual)AlertTimer.schedule(c,p,true)
        val done=goAsync()
        val finished=AtomicBoolean(false)
        val handler=Handler(Looper.getMainLooper())
        val timeout=Runnable{if(finished.compareAndSet(false,true))done?.finish()}
        handler.postDelayed(timeout,8800)
        work.execute{
            try{runCatching{run(c,p,manual)}.onFailure{AlertStore.prefs(c).edit().putLong("failedAt",System.currentTimeMillis()).apply()}}
            finally{
                if(!manual)AlertStore.read(c,id)?.let{AlertTimer.schedule(c,it,true)}
                handler.removeCallbacks(timeout)
                timeout.run()
            }
        }
    }
}
