package jp.tacurry.itsumono

import android.app.*
import android.content.*
import android.os.*
import org.json.JSONObject
import java.util.concurrent.Executors

/** A single, explicit trip. Its polling stops when the user ends the trip or the time limit expires. */
class RideService:Service(){
    companion object{
        @Volatile var running=false
            private set
        @Volatile var activePlan:Int?=null
            private set
        fun pending(c:Context,id:Int,cmd:String,firstKey:String="")=PendingIntent.getForegroundService(c,if(firstKey.isBlank())id else -id,
            Intent(c,RideService::class.java).setAction(cmd).putExtra("id",id).putExtra("pick",firstKey),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        fun start(c:Context,p:AlertPlan,pins:List<String> = emptyList()){
            c.startForegroundService(Intent(c,RideService::class.java).setAction("start").putExtra("plan",p.encode())
                .putStringArrayListExtra("pins",ArrayList(pins)))
        }
    }
    private val ui=Handler(Looper.getMainLooper())
    private val io=Executors.newSingleThreadExecutor()
    private val refresh=Runnable{request()}
    private val finish=Runnable{end()}
    @Volatile private var generation=0
    private var plan:AlertPlan?=null
    private var pins=listOf<String>()
    private var index=0
    private var aboard=false
    private var ready=0L
    private var selected:Departure?=null
    private var connecting:Departure?=null
    private var options=listOf<Departure>()
    private var state=JSONObject()
    private var missing=0
    private var impact:TripImpact?=null
    private var aboardAt=0L
    override fun onBind(intent:Intent?)=null

    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        if(intent==null){end();return START_NOT_STICKY}
        val now=System.currentTimeMillis()
        if(intent.action=="start"){
            val id=intent.getIntExtra("id",0)
            val p=AlertPlan.decode(intent.getStringExtra("plan"))?:AlertStore.read(this,id)
            if(p==null||!RailNotice.allowed(this,RailNotice.LIVE)){end();return START_NOT_STICKY}
            generation++
            ui.removeCallbacksAndMessages(null)
            val resolved=AlertStore.resolve(this,p,now)
            plan=resolved
            pins=intent.getStringArrayListExtra("pins")?:listOf(intent.getStringExtra("pick")?:"")
            index=0;ready=now+resolved.first.walk*MINUTE
            impact=null;options=emptyList();selected=null;connecting=null;aboard=false;missing=0;state=JSONObject()
            activePlan=p.id.takeIf{it>0}
            activePlan?.let{p.inWindow(now)?.let{begin->state=AlertStore.state(this,p,begin)}}
            running=true
            val title=resolved.first.boardTitle()
            startForeground(RailNotice.LIVE_ID,RailNotice.live(this,title,"発車時刻を確認中…",false,false,""))
            if(p.id>0)RailNotice.manager(this).cancel(p.id*10)
            ui.postDelayed(finish,120*MINUTE)
            request()
            return START_NOT_STICKY
        }
        val p=plan
        if(p==null){end();return START_NOT_STICKY}
        when(intent.action){
            "end"->end()
            "next"->{
                if(!aboard){
                    val next=options.dropWhile{it.key!=selected?.key}.drop(1).firstOrNull()
                    if(next!=null){
                        impact=null;selected=next;connecting=null;pins=emptyList();missing=0
                        show(now)
                    }else update("次の便を確認できません",selected?.summary()?:"発車時刻を確認中…")
                }
                request()
            }
            "aboard"->{
                if(selected!=null&&!aboard){aboard=true;aboardAt=now;show(now)}
                request()
            }
            "transfer"->{
                if(aboard&&connecting!=null&&index<p.legs.lastIndex){
                    impact=null;selected=connecting;connecting=null;index++;aboardAt=now;missing=0
                    options=emptyList();show(now)
                }
                request()
            }
            else->request()
        }
        return START_NOT_STICKY
    }
    private fun request(){
        val p=plan?:return
        ui.removeCallbacks(refresh)
        val token=++generation
        val pos=index
        val c=p.legs[index]
        val now=System.currentTimeMillis()
        val walk=if(pos==0&&!aboard)((ready/MINUTE-now/MINUTE).toInt().coerceIn(0,60)) else 0
        val query=p.copy(legs=listOf(c.copy(walk=walk,ready=0))+p.legs.drop(pos+1))
        io.execute{
            if(token!=generation)return@execute
            val boards=runCatching{AlertData.fetch(query,aboard)}.getOrNull()
            ui.post{
                if(generation!=token||plan==null)return@post
                if(boards==null)update(c.boardTitle(),"情報を取得できません。再確認中…")
                else process(p,boards,System.currentTimeMillis())
                if(plan!=null)ui.postDelayed(refresh,30000)
            }
        }
    }
    private fun process(p:AlertPlan,feeds:List<BoardFeed>,now:Long){
        val c=p.legs[index]
        val board=feeds[0]
        val threshold=if(index==0)c.copy(ready=ready).cutoff(now) else minute(now)
        options=eligible(c,board,now,threshold)
        val prior=selected
        val pinned=pins.getOrNull(index)
        val match=if(prior==null)options.firstOrNull{it.key==pinned} else board.match(prior,aboard,now)
        if(board.failed&&board.rows.isEmpty()&&board.riding.isEmpty()){
            selected=prior?.at(now)
            if(aboard&&selected!=null){show(now,true);return}
            update(c.boardTitle(),"情報を取得できません。再確認中…")
            return
        }
        if(!aboard && match?.cancelled==true){
            changeFor(match,p.threshold,state)?.let{alarm(it)}
        }
        if(!aboard){
            val due=match?.takeIf{!it.cancelled&&it.depart>=threshold}
            val newer=options.firstOrNull()
            val previousKey=state.optString("first")
            if(due!=null&&newer!=null&&newer.depart<due.depart&&previousKey==due.key){
                alarm(NoticeEvent("発車順が変わりました",newer.summary()))
            }
            if(newer!=null)state.put("first",newer.key)
            if(match!=null && prior!=null && match.depart<threshold && prior.depart>=threshold){
                alarm(NoticeEvent("出発時刻が早まりました",match.summary()+(newer?.let{"\n次の候補　"+it.summary()}?:""),true))
            }
            selected=due?:newer
            if(prior!=null&&prior.key!=selected?.key){
                connecting=null
                if(match==null&&prior.depart>=minute(now)&&newer!=null)alarm(NoticeEvent("表示する便を変更しました",newer.summary()))
            }
        }else selected=match?:prior?.at(now)
        val t=selected
        if(t==null){
            update(c.boardTitle(),"条件に合う列車を確認できません")
            if(++missing>=6)end()
            return
        }
        missing=0
        val delay=changeFor(t,p.threshold,state)
        if(index<p.legs.lastIndex && feeds.size>1 && !feeds[1].failed){
            val next=feeds[1]
            val planned=connecting?:next.rows.firstOrNull{it.key==pins.getOrNull(index+1)}
            val pair=p.copy(legs=p.legs.drop(index).take(2))
            val link=chooseLink(pair,feeds,0,t,planned,now)
            connecting=link?.target
            if(link!=null){
                if(link.warning!=null&&state.optString("miss:$index")!=planned?.key){
                    alarm(link.warning)
                    state.put("miss:$index",planned?.key)
                }
            }
        }
        impact=tripImpact(p.copy(legs=p.legs.drop(index)),feeds,t,now,connecting)
        val arrival=impactChange(impact,t.key,state)
        when{
            delay?.important==true->alarm(delay)
            arrival!=null->alarm(arrival)
            delay!=null&&impact==null->alarm(delay)
        }
        show(now,board.failed)
    }
    private fun alarm(e:NoticeEvent){
        val channel=when{e.important->RailNotice.RISK;e.title.contains("定刻")->RailNotice.BOARD;else->RailNotice.DELAY}
        RailNotice.event(this,if(e.important)42 else 41,e,channel,config=plan?.legs?.getOrNull(index))
    }
    private fun show(now:Long,offline:Boolean=false){
        val p=plan?:return
        val t=selected?:return
        val c=p.legs[index]
        val gap=t.depart-minute(now)
        val loc=if(t.validUntil>now&&t.validLocation())t.loc else ""
        val title=when{
            aboard&&c.to!=null&&t.arrival!=null->c.destination()+"　"+(if(t.estimated||!t.delayKnown)"≈ " else "")+hm(t.arrival)+" 着"
            aboard->c.boardTitle()
            else->c.station+"駅　"+t.timeText()+" 発"
        }
        val eta=t.arrival
        val until=eta?.minus(minute(now))
        val text=buildList{
            if(!aboard){
                add(t.kind+"　"+t.destination())
                add(if(gap<=0)"まもなく発車" else "発車まで ${gap}分")
                if(loc.isNotEmpty())add(loc)
            }else{
                if(c.to!=null&&eta!=null)add(c.line.name+"　"+t.destination())
                else add(t.kind+"　"+t.destination()+"　乗車中")
                if(loc.isNotEmpty())add(loc)
                if(c.to==null&&loc.isEmpty())add("降車駅は経路から指定できます")
            }
            if(!offline&&(!aboard||index<p.legs.lastIndex))impact?.let{add(it.label())}
            if(offline)add("運行情報を再確認中")
            if(index<p.legs.lastIndex&&!offline)connecting?.let{
                add(p.legs[index+1].station+"　"+it.timeText()+" 発　"+it.destination())
            }
        }.joinToString("\n")
        update(title,text,if(!aboard)hm(t.depart) else eta?.let{hm(it)}?:"乗車中",if(aboard&&!offline)journeyProgress(c,t,now) else null)
        if(aboard){
            val transfer=index<p.legs.lastIndex
            if(!state.optBoolean("arrive:$index")&&alightDue(p.alight,c,t,now)){
                val name=c.destination()
                val count=if(t.validUntil>now)stopsLeft(c,loc) else null
                val status=when{
                    count==0->"到着駅付近"
                    count!=null&&p.alight!=5->"あと ${count} 駅"
                    eta!=null->hm(eta)+" 着の見込み"
                    else->"まもなく到着"
                }
                val event=NoticeEvent((if(transfer)"乗り換え　" else "降車　")+name+"駅",status+"　"+c.line.name)
                RailNotice.event(this,43,event,if(p.vibrationOnly)RailNotice.EXIT else RailNotice.SOUND)
                state.put("arrive:$index",true)
            }
            if(!transfer&&until!=null&&until< -2&&(!t.validLocation()||stopsLeft(c,loc)==0))end()
            if(transfer&&connecting!=null&&connecting!!.depart-minute(now)< -5)end()
            if(c.to==null&&now-aboardAt>=30*MINUTE)end()
        }
    }
    private fun update(title:String,body:String,chip:String="",progress:Int?=null){
        val n=RailNotice.live(this,title,body,aboard,connecting!=null,chip,progress)
        RailNotice.manager(this).notify(RailNotice.LIVE_ID,n)
    }
    private fun end(){
        generation++;ui.removeCallbacksAndMessages(null)
        plan=null;running=false;activePlan=null
        stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()
    }
    override fun onTimeout(startId:Int,fgsType:Int)=end()
    override fun onDestroy(){
        running=false;activePlan=null;generation++;ui.removeCallbacksAndMessages(null)
        io.shutdownNow();super.onDestroy()
    }
}
