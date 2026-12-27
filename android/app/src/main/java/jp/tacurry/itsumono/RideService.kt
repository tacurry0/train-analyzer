package jp.tacurry.itsumono

import android.app.*
import android.content.*
import android.os.*
import org.json.JSONObject
import org.json.JSONArray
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
    private var branch:Branch?=null
    private var baseline:Int?=null
    private var lastFeeds=listOf<BoardFeed>()
    private val records=mutableMapOf<Int,Departure>()
    private var quickStart=false
    private val undo=mutableListOf<JSONObject>()
    private fun frame()=JSONObject().put("index",index).put("aboard",aboard).put("at",aboardAt)
        .put("train",selected?.record()).put("base",baseline).put("pins",JSONArray(pins))
        .put("choices",JSONArray(link.options.take(5).map{it.record()})).put("confirm",link.confirm?.record())
        .put("rides",JSONObject().apply{records.forEach{(i,t)->put(i.toString(),t.record())}})
    private fun checkpoint(){
        undo.add(frame())
        if(undo.size>60)undo.removeAt(0)
    }
    private fun applyFrame(f:JSONObject,now:Long){
        branch=null
        AlertPlan.decode(f.optString("restoreRoute"))?.let{plan=it}
        index=f.getInt("index")
        aboard=f.getBoolean("aboard")
        aboardAt=f.optLong("at",now)
        pins=f.optJSONArray("pins")?.strings().orEmpty()
        selected=f.optJSONObject("train")?.departure()
        records.clear()
        f.optJSONObject("rides")?.let{r->r.keys().forEach{i->records[i.toInt()]=r.getJSONObject(i).departure()}}
        baseline=f.optInt("base",-1).takeIf{it>=0}
        link=RideLink(f.optJSONArray("choices")?.objects().orEmpty().map{it.departure()},confirm=f.optJSONObject("confirm")?.departure())
        options=emptyList();lastFeeds=emptyList();impact=null;missing=0
    }
    private fun persist(now:Long){
        val p=plan?:return
        if(aboard)selected?.let{records[index]=it}
        RideJournal.save(this,JSONObject().put("ts",now).put("plan",p.encode()).put("frame",frame())
            .put("state",state).put("quickStart",quickStart).put("undo",JSONArray(undo)))
    }
    private fun choose(intent:Intent,now:Long){
        val p=plan?:return
        val pos=intent.getIntExtra("leg",-1)
        if(pos !in p.legs.indices)return
        val t=runCatching{JSONObject(intent.getStringExtra("train")!!).departure()}.getOrNull()?:return
        if(t.cancelled||t.time !in 180..1619||t.depart<minute(now)-180)return
        if(selected!=null)checkpoint()
        if(aboard&&pos==index+1&&!intent.getBooleanExtra("boarded",false)&&t.depart>=minute(now)){
            link=RideLink(listOf(t)+link.options.filter{it.depart>t.depart})
            pins=List(p.legs.size){i->if(i==pos)t.key else pins.getOrNull(i).orEmpty()}
            baseline=null
            selected?.let{estimate(p,it,now)}
            show(now)
            return
        }
        if(aboard&&pos>index)selected?.let{records[index]=it}
        records.keys.removeAll{it>=pos}
        index=pos
        selected=t
        aboard=intent.getBooleanExtra("boarded",false)
        if(aboard)records[index]=t
        aboardAt=now
        pins=List(p.legs.size){i->if(i==index)t.key else ""}
        baseline=null;impact=null;ready=now;options=emptyList();missing=0;resetLink()
        for(i in pos..p.legs.lastIndex){state.remove("arrive:$i");state.remove("miss:$i")}
        state.remove("eta:trip")
        RailNotice.manager(this).cancel(43)
        show(now)
    }
    private fun resetLink(){branch=null;link=RideLink();lastFeeds=emptyList()}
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
        val now=System.currentTimeMillis()
        if(intent==null||intent.action=="resume"||plan==null&&intent.action!="start"){
            val saved=RideJournal.active(this,now)
            val previous=saved?.let{AlertPlan.decode(it.optString("plan"))}
            if(previous==null||!RailNotice.allowed(this,RailNotice.LIVE)){stopSelf();return START_NOT_STICKY}
            plan=previous
            state=saved.optJSONObject("state")?:JSONObject()
            quickStart=saved.optBoolean("quickStart")
            undo.clear();undo.addAll(saved.optJSONArray("undo")?.objects().orEmpty())
            applyFrame(saved.getJSONObject("frame"),now)
            ready=now;running=true;activePlan=previous.id.takeIf{it>0}
            startForeground(RailNotice.LIVE_ID,RailNotice.live(this,previous.title,"案内を再開中…",aboard,false,""))
            ui.removeCallbacksAndMessages(null);ui.postDelayed(finish,180*MINUTE)
            show(now)
            if(intent==null||intent.action=="resume"){request();return START_STICKY}
        }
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
            RideJournal.finish(this)
            plan=resolved
            pins=intent.getStringArrayListExtra("pins")?:listOf(intent.getStringExtra("pick")?:"")
            index=0;ready=now+resolved.first.walk*MINUTE
            impact=null;options=emptyList();selected=null;resetLink();records.clear();undo.clear();baseline=null;aboard=false;missing=0;state=JSONObject()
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
            ui.postDelayed(finish,180*MINUTE)
            quickStart=intent.hasExtra("train")
            if(quickStart)choose(intent,now)
            persist(now)
            request()
            return START_STICKY
        }
        val p=plan
        if(p==null){end();return START_NOT_STICKY}
        when(intent.action){
            "end"->{end();return START_NOT_STICKY}
            "branch","stay"->{
                val offer=branch
                if(offer!=null&&offer.until>now&&aboard&&index==0&&p.morning.alt.size==2&&
                    selected?.key==offer.incoming.key&&offer.incoming.arrival!!>minute(now)){
                    state.put("skipBranch",true)
                    RailNotice.manager(this).cancel(44)
                    if(intent.action=="branch"){
                        checkpoint()
                        undo.last().put("restoreRoute",p.encode())
                        plan=p.copy(legs=p.morning.alt,morning=p.morning.copy(alt=emptyList()))
                        selected=offer.incoming
                        pins=listOf(offer.incoming.key,offer.next.key)
                        baseline=impact?.scheduled
                        impact=null
                        resetLink()
                        link=RideLink(listOf(offer.next))
                    }
                }
                branch=null
                show(now)
                request()
            }
            "choose"->{choose(intent,now);request()}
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
                    checkpoint()
                    link=if(link.confirm!=null)link.copy(confirm=null,missed=null) else link.advance()
                    estimate(p,selected!!,now)
                    show(now)
                }else if(!aboard){
                    val next=options.dropWhile{it.key!=selected?.key}.drop(1).firstOrNull()
                    if(next!=null){
                        checkpoint();impact=null;selected=next;resetLink();baseline=null;pins=emptyList();missing=0
                        show(now)
                    }else update("次の便を確認できません",selected?.summary()?:"発車時刻を確認中…")
                }
                request()
            }
            "aboard"->{
                if(selected!=null&&!aboard){checkpoint();aboard=true;aboardAt=now;show(now)}
                request()
            }
            "transfer"->{
                val target=link.confirm?:connecting?.takeUnless{link.unavailable}
                val current=selected
                if(aboard&&target!=null&&current!=null&&index<p.legs.lastIndex&&!link.unavailable){
                    RailNotice.manager(this).cancel(43)
                    checkpoint();records[index]=current
                    selected=target.onBoardAt(now);link=RideLink();index++;aboardAt=now;missing=0
                    options=emptyList()
                    lastFeeds=lastFeeds.drop(1)
                    if(lastFeeds.size>1)link=rideLink(p.legs[index+1],lastFeeds[1],selected!!,link,minimum(p.legs[index+1]),now,true,pins.getOrNull(index+1))
                    estimate(p,selected!!,now)
                    show(now)
                }
                request()
            }
            "undo"->{
                if(undo.isEmpty()&&quickStart){
                    RideJournal.discard(this)
                    end()
                    return START_NOT_STICKY
                }
                if(undo.isNotEmpty()){
                    applyFrame(undo.removeAt(undo.lastIndex),now)
                    ready=now
                    state.remove("arrive:$index")
                    RailNotice.manager(this).cancel(43)
                    show(now)
                }
                request()
            }
            else->request()
        }
        return START_STICKY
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
        val lookAhead=live&&pos==0&&p.legs.size==1&&p.morning.alt.size==2&&
            !state.optBoolean("skipBranch")&&p.morning.alt[0].line.id==c.line.id&&
            selected?.let{it.delayKnown&&it.validLocation()&&(stopsLeft(p.morning.alt[0],it.loc)?:0)>0}==true
        val fetchPlan=if(lookAhead)query.copy(legs=query.legs+p.morning.alt) else query
        io.execute{
            if(token!=generation)return@execute
            val boards=runCatching{AlertData.fetch(fetchPlan,live,this)}.getOrNull()
            ui.post{
                if(generation!=token||plan==null)return@post
                if(boards==null)update(c.boardTitle(),"情報を取得できません。再確認中…")
                else {
                    val at=System.currentTimeMillis()
                    val main=boards.take(query.legs.size)
                    val actual=selected?.let{main.first().match(it,true,at)}
                    branch=if(lookAhead&&actual!=null&&!main.first().failed)
                        branchAt(p,actual,boards.drop(1),at,minimum(p.morning.alt.last())) else null
                    process(p,main,at)
                    val offer=branch
                    if(offer!=null&&!state.optBoolean("branchNotified")){
                        state.put("branchNotified",true)
                        RailNotice.event(this,44,NoticeEvent(offer.label,p.morning.alt.last().line.name+
                            " "+hm(offer.next.depart)+"発　案内で切替"),RailNotice.DELAY,offer.until-at)
                    }
                }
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
            selected=if(aboard)prior?.onBoardAt(now) else prior?.at(now)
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
        }else selected=match?.takeIf{it.delayKnown||it.cancelled||it.validLocation()}?:prior?.onBoardAt(now)?:match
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
            if(!offline&&!transfer&&now-aboardAt>2*MINUTE&&until!=null&&until< -2&&(!card.train.validLocation()||stopsLeft(c,loc)==0))end()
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
            val guide=when{
                !aboard->hm(c.train.depart)+" 発"
                c.confirm!=null->c.station+" 乗換確認"
                c.change!=null->c.station+" "+hm(c.change.depart)+"発"
                c.train.arrival!=null->c.station+" "+hm(c.train.arrival)+"着"
                else->""
            }
            info.put("guide",if(c.offline)"" else guide).put("freshThrough",System.currentTimeMillis()+75000L)
            info.put("legs",org.json.JSONArray().apply{
                p.legs.forEach{leg->put(JSONObject().put("id",leg.line.id).put("from",leg.from).put("to",leg.to)
                    .put("dir",leg.dir).put("text",leg.legTitle()))}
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
        persist(System.currentTimeMillis())
        info.put("undo",undo.isNotEmpty()||quickStart)
        if(p!=null)info.optJSONArray("legs")?.objects()?.forEachIndexed{i,leg->
            records[i]?.let{leg.put("taken",it.timeText()+"　"+it.destination())}
        }
        branch?.takeIf{it.until>System.currentTimeMillis()}?.let{
            info.put("branch",it.label).put("branchUntil",it.until)
        }
        val changed=snapshot?.optString("guide")!=info.optString("guide")
        snapshot=info
        if(changed)refreshLinked()
        val n=RailNotice.live(this,title,body,aboard,c?.change!=null||c?.confirm!=null,
            if(c?.switching==true)c.change?.let{hm(it.depart)}.orEmpty() else chip,progress,card)
        RailNotice.manager(this).notify(RailNotice.LIVE_ID,n)
    }
    private fun refreshLinked(){
        Boards.ids(this).filter{Boards.profile(this,it)?.follow==true}.forEach{TrainWidgetProvider.refresh(this,it)}
    }
    private fun end(){
        branch=null
        RailNotice.manager(this).cancel(44)
        generation++;ui.removeCallbacksAndMessages(null)
        RideJournal.finish(this)
        plan=null;running=false;snapshot=null;activePlan=null;refreshLinked()
        RailNotice.manager(this).cancel(43)
        stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()
    }
    override fun onTimeout(startId:Int,fgsType:Int)=end()
    override fun onDestroy(){
        running=false;snapshot=null;activePlan=null;generation++;ui.removeCallbacksAndMessages(null)
        io.shutdownNow();super.onDestroy()
    }
}
