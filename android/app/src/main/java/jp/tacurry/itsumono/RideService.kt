package jp.tacurry.itsumono

import android.app.*
import android.content.*
import android.os.*
import org.json.JSONObject
import java.util.concurrent.Executors

/** A single, explicit trip. Its polling stops when the user ends the trip or the time limit expires. */
class RideService:Service(){
    companion object{
        @Volatile var snapshot:JSONObject?=null
            private set
        @Volatile var running=false
            private set
        @Volatile var activePlan:Int?=null
            private set
        fun pending(c:Context,id:Int,cmd:String,firstKey:String="")=PendingIntent.getForegroundService(c,if(firstKey.isBlank())id else -id,
            Intent(c,RideService::class.java).setAction(cmd).putExtra("id",id).putExtra("pick",firstKey),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        internal fun suggested(c:Context,r:MorningReport,expires:Long):PendingIntent{
            val p=r.plan
            val i=Intent(c,RideService::class.java).setAction("start").putExtra("id",p.id)
                .putExtra("expires",expires).putExtra("version",p.version).putExtra("alternate",r.alternative)
                .putStringArrayListExtra("pins",ArrayList(r.suggestion!!.getJSONArray("pins").strings()))
            return PendingIntent.getForegroundService(c,30000000+p.id,i,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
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
    private var link=RideLink()
    private val connecting get()=link.target
    private var baseline:Int?=null
    private var lastFeeds=listOf<BoardFeed>()
    private data class Step(val train:Departure,val link:RideLink,val at:Long)
    private val history=mutableListOf<Step>()
    private fun resetLink(){link=RideLink();lastFeeds=emptyList()}
    private fun minimum(c:Config)=AlertStore.prefs(this).getInt("transfer:"+c.station,plan?.transfer?:3)
    private fun estimate(p:AlertPlan,t:Departure,now:Long){
        val value=tripImpact(p.copy(legs=p.legs.drop(index)),lastFeeds,t,now,connecting,::minimum)
        if(baseline==null&&value!=null)baseline=value.scheduled
        impact=value?.copy(scheduled=baseline?:value.scheduled)
    }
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
            val suggestion=intent.hasExtra("expires")
            if(suggestion&&(intent.getLongExtra("expires",0)<now||intent.getLongExtra("version",0)!=p.version)){
                end();return START_NOT_STICKY
            }
            val resolved=if(suggestion&&intent.getBooleanExtra("alternate",false)&&p.morning.alt.isNotEmpty())
                p.copy(legs=p.morning.alt,widget=0,route=true) else AlertStore.resolve(this,p,now)
            plan=resolved
            pins=intent.getStringArrayListExtra("pins")?:listOf(intent.getStringExtra("pick")?:"")
            index=0;ready=now+resolved.first.walk*MINUTE
            impact=null;options=emptyList();selected=null;resetLink();history.clear();baseline=null;aboard=false;missing=0;state=JSONObject()
            // Once this commute has started, stop suggesting when to leave home.
            // Include journeys started from the route screen (they have no saved plan id).
            synchronized(AlertStore){
                for(watch in AlertStore.all(this).filter{it.type==AlertKind.MORNING}){
                    val window=watch.inWindow(now)?:continue
                    val first=AlertStore.resolve(this,watch,now).first
                    if(watch.id!=p.id&&(first.line.id!=resolved.first.line.id||
                        first.station!=resolved.first.station||first.dir!=resolved.first.dir))continue
                    val saved=AlertStore.state(this,watch,window)
                    saved.put("departed",true).put("status","追跡に切り替えました").put("checked",now)
                    AlertStore.storeState(this,watch,saved)
                    RailNotice.manager(this).cancel(watch.id*10)
                    AlertTimer.schedule(this,watch,true)
                }
            }
            activePlan=p.id.takeIf{it>0}
            activePlan?.let{p.inWindow(now)?.let{begin->state=AlertStore.state(this,p,begin)}}
            running=true
            snapshot=JSONObject().put("title",resolved.title).put("short","発車時刻を確認中…")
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
            "buffer"->{
                val station=p.legs.getOrNull(index+1)?.station?:return START_NOT_STICKY
                val buffer=intent.getIntExtra("mode",-1)
                val edit=AlertStore.prefs(this).edit()
                if(buffer in 0..30)edit.putInt("transfer:"+station,buffer) else edit.remove("transfer:"+station)
                edit.apply()
                link=RideLink()
                request()
            }
            "alarm"->{
                plan=p.copy(alight=intent.getIntExtra("mode",1).takeIf{it in listOf(0,1,2,5)}?:1)
                show(now)
            }
            "next"->{
                if(aboard&&selected!=null&&!link.unavailable){
                    link=if(link.confirm!=null)link.copy(confirm=null,missed=null) else link.advance()
                    estimate(p,selected!!,now)
                    show(now)
                }else if(!aboard){
                    val next=options.dropWhile{it.key!=selected?.key}.drop(1).firstOrNull()
                    if(next!=null){
                        impact=null;selected=next;resetLink();baseline=null;pins=emptyList();missing=0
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
                val target=link.confirm?:connecting?.takeUnless{link.unavailable}
                val current=selected
                if(aboard&&target!=null&&current!=null&&index<p.legs.lastIndex&&!link.unavailable){
                    RailNotice.manager(this).cancel(43)
                    history.add(Step(current,link,aboardAt))
                    selected=target.at(now);link=RideLink();index++;aboardAt=now;missing=0
                    options=emptyList()
                    lastFeeds=lastFeeds.drop(1)
                    if(lastFeeds.size>1)link=rideLink(p.legs[index+1],lastFeeds[1],selected!!,link,minimum(p.legs[index+1]),now,true,pins.getOrNull(index+1))
                    estimate(p,selected!!,now)
                    show(now)
                }
                request()
            }
            "undo"->{
                if(aboard){
                    if(history.isEmpty()){aboard=false;ready=now}
                    else{
                        val step=history.removeAt(history.lastIndex)
                        index--;selected=step.train.at(now);link=step.link;aboardAt=step.at
                        impact=null;lastFeeds=emptyList()
                    }
                    state.remove("arrive:$index")
                    RailNotice.manager(this).cancel(43)
                    show(now)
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
        val query=p.copy(type=AlertKind.BOARD,legs=listOf(c.copy(walk=walk,ready=0))+p.legs.drop(pos+1))
        val live=aboard
        io.execute{
            if(token!=generation)return@execute
            val boards=runCatching{AlertData.fetch(query,live)}.getOrNull()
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
            link=link.copy(unavailable=true)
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
                resetLink();baseline=null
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
        lastFeeds=feeds
        val old=link
        if(index<p.legs.lastIndex&&feeds.size>1){
            link=rideLink(p.legs[index+1],feeds[1],t,old,minimum(p.legs[index+1]),now,aboard,pins.getOrNull(index+1))
        }
        estimate(p,t,now)
        val value=impact?.takeUnless{board.failed||link.unavailable||link.confirm!=null}
        val arrival=impactChange(value,"trip",state,p.morning.deadline.takeIf{p.type==AlertKind.MORNING})
        val lost=link.missed
        val warning=aboard&&link.confirm==null&&!board.failed&&!link.unavailable&&lost!=null&&
            state.optString("miss:$index")!=lost.key&&(lost.cancelled||value==null||value.actual>value.scheduled)
        when{
            delay?.important==true&&(t.cancelled||(!aboard&&value==null))->alarm(delay)
            arrival!=null->alarm(arrival)
            warning->{
                val alt=connecting?.let{hm(it.depart)+"発　"+it.destination()}?:"後続を確認できません"
                RailNotice.event(this,41,NoticeEvent(c.destination()+"での乗り換えを変更",alt+
                    (value?.let{"\n"+it.label()}.orEmpty())),RailNotice.DELAY)
            }
        }
        if(lost!=null&&!board.failed&&!link.unavailable)state.put("miss:$index",lost.key)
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
        val card=RideCard(c,t,aboard,p.legs.getOrNull(index+1),connecting,impact,now,offline,link,p.legs.getOrNull(index+1)?.let(::minimum)?:p.transfer)
        val loc=card.location
        val eta=card.train.arrival
        val until=eta?.minus(minute(now))
        update(card.title,card.body,card.time?.let{hm(it)}?:"乗車中",
            if(aboard&&!offline)journeyProgress(c,t,now) else null,card)
        if(aboard){
            val transfer=index<p.legs.lastIndex
            if(!offline&&!state.optBoolean("arrive:$index")&&alightDue(p.alight,c,t,now)){
                val name=c.destination()
                val count=if(t.validUntil>now)t.stopsRemaining?:stopsLeft(c,loc) else null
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
            if(!offline&&!transfer&&until!=null&&until< -2&&(!card.train.validLocation()||stopsLeft(c,loc)==0))end()
            // A missed tap must not end guidance or silently mark the rider aboard.
            if(c.to==null&&now-aboardAt>=30*MINUTE)end()
        }
    }
    private fun update(title:String,body:String,chip:String="",progress:Int?=null,card:RideCard?=null){
        val p=plan
        val c=card
        val line=if(c?.switching==true)c.title else c?.let{it.title+"　"+it.status}?:body.lineSequence().first()
        val eta=c?.eta?.let{"　"+c.etaText}.orEmpty()
        val info=JSONObject().put("title",(p?.title?:title)+eta).put("short",line)
            .put("details",title+"\n"+body).put("aboard",aboard).put("transfer",c?.change!=null)
            .put("index",index).put("confirm",c?.confirm!=null).put("next",if(aboard)c?.following!=null else options.lastOrNull()?.key!=selected?.key)
            .put("alarm",p?.alight?:0).put("target",p?.legs?.getOrNull(index)?.to!=null)
        if(c!=null&&p!=null){
            info.put("legs",org.json.JSONArray().apply{
                p.legs.forEach{leg->put(JSONObject().put("id",leg.line.id).put("from",leg.from).put("to",leg.to)
                    .put("text",leg.legTitle()))}
            }).put("location",c.location).put("via",c.viaText).put("viaName",c.station)
                .put("viaOld",c.train.arrival?.minus(c.train.delayMinutes)).put("viaTime",c.train.arrival)
                .put("eta",c.eta).put("originalEta",c.originalEta).put("destination",c.etaLabel)
                .put("changeAt",c.next?.station).put("minimum",c.minimum).put("gap",c.changeText).put("near",c.near).put("changeLine",c.next?.line?.name)
                .put("platform",c.change?.platform).put("arrivalPlatform",c.train.arrivalPlatform)
                .put("changeTime",c.change?.depart).put("changeOld",c.change?.time)
                .put("changeEnd",c.change?.destination()).put("changeLoc",c.change?.loc)
                .put("later",c.following?.summary()).put("currentLine",c.leg.line.name)
                .put("ask",c.confirm?.summary()).put("missed",link.missed?.timeText())
                .put("estimate",c.estimated).put("viaEstimate",!c.train.delayKnown||c.train.estimated)
        }
        snapshot=info
        val n=RailNotice.live(this,title,body,aboard,c?.change!=null||c?.confirm!=null,
            if(c?.switching==true)c.change?.let{hm(it.depart)}.orEmpty() else chip,progress,card)
        RailNotice.manager(this).notify(RailNotice.LIVE_ID,n)
    }
    private fun end(){
        generation++;ui.removeCallbacksAndMessages(null)
        plan=null;running=false;snapshot=null;activePlan=null
        RailNotice.manager(this).cancel(43)
        stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()
    }
    override fun onTimeout(startId:Int,fgsType:Int)=end()
    override fun onDestroy(){
        running=false;snapshot=null;activePlan=null;generation++;ui.removeCallbacksAndMessages(null)
        io.shutdownNow();super.onDestroy()
    }
}
