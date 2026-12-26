package jp.tacurry.itsumono

import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.max

data class BoardFeed(val rows:List<Departure>,val riding:List<Departure> = emptyList(),
                     val failed:Boolean=false,val positions:List<JSONObject> = emptyList()){
    fun match(t:Departure,aboard:Boolean,now:Long):Departure?{
        val same=(if(aboard)riding+rows else rows).firstOrNull { it.key==t.key }?.at(now)
        if(same!=null&&(same.validLocation()||same.delayKnown||same.cancelled||!aboard))return same
        if(t.number.isBlank())return same
        val pos=positions.singleOrNull { it.optString("no")==t.number && it.optLong("until")>now }?:return same
        val d=pos.optInt("delay",-1)
        val add=max(d,0)
        return t.copy(loc=pos.optString("loc"),stopsRemaining=null,validUntil=pos.optLong("until"),delayKnown=d>=0,subMinute=false,
            arrival=t.arrival?.let{it-t.delayMinutes+add},depart=t.time+add)
    }
}
object AlertData {
    private val requests=Executors.newFixedThreadPool(6)
    fun fetch(plan:AlertPlan,live:Boolean=false,journal:android.content.Context?=null):List<BoardFeed> {
        val watch=plan.type==AlertKind.MORNING&&!live
        val legs=if(watch)plan.legs+plan.morning.alt else plan.legs
        fun direction(c:Config):BoardFeed{
            val path="station?line="+c.line.id+"&from="+c.from+"&dir="+c.dir
            val board=runCatching{JSONObject(RailApi.get(path))}.getOrNull()
            if(board==null){
                val d=RailApi.load(c.copy(ready=0,walk=0,limit=Int.MAX_VALUE))
                return BoardFeed(d.trains,failed=d.failed)
            }
            val now=System.currentTimeMillis()
            fun list(key:String)=select(c.copy(limit=Int.MAX_VALUE),board.optJSONArray(key)?.objects().orEmpty(),now,0)
            return BoardFeed(list("rows"),list("inTransit"),board.optString("unavailable")=="table")
        }
        val jobs=legs.map{c->requests.submit<BoardFeed> {
            if(watch&&c.to==null)direction(c) else if(c.to==null){
                val d=RailApi.load(c.copy(ready=0,walk=if(live)0 else c.walk,limit=3),journal)
                BoardFeed(d.trains,failed=d.failed)
            }else{
                val from=if(c.line.loop&&c.from==0&&c.dir<0)c.line.stops.lastIndex else c.from
                val to=if(c.line.loop&&c.to==0&&c.dir>0)c.line.stops.lastIndex else c.to
                val root=JSONObject(RailApi.get("departures?line=${c.line.id}&from=$from&to=$to"+if(journal!=null)"&history=180" else ""))
                if(journal!=null)RideJournal.observe(journal,c.section(),root)
                val now=System.currentTimeMillis()
                check(root.optString("unavailable")!="table" && root.optLong("ts",now)>now-900000)
                fun list(field:String):List<Departure>{
                    val raw=root.optJSONArray(field)?.objects()?:return emptyList()
                    val filtered=select(c.copy(limit=Int.MAX_VALUE),raw,now,0)
                    return if(plan.route)filtered.sortedBy {it.depart} else filtered
                }
                BoardFeed(list("rows"),list("inTransit"),root.optString("unavailable")=="live",
                    root.optJSONArray("positions")?.objects()?:emptyList())
            }
        }}
        val deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(7800)
        return jobs.map { job->
            runCatching{job.get(max(1L,deadline-System.nanoTime()),TimeUnit.NANOSECONDS)}
                .getOrElse{job.cancel(true);BoardFeed(emptyList(),failed=true)}
        }
    }
}
internal fun eligible(c:Config,feed:BoardFeed,now:Long,minimum:Int=c.cutoff(now)):List<Departure> =
    feed.rows.map{it.at(now)}.filter{ !it.cancelled && it.depart>=minimum }

internal fun AlertPlan.boardText(rows:List<Departure>):String=
    rows.take(first.limit).joinToString("\n"){it.summary()}

internal fun AlertPlan.leaveTarget(begin:Long,feed:BoardFeed,now:Long):Departure? {
    val target=minute(begin+(first.walk+margin)*MINUTE)
    return feed.rows.map { it.at(now) }.filter { it.time>=target&&!it.cancelled }.minByOrNull { it.time }
}
internal fun AlertPlan.leaveDue(begin:Long,t:Departure):Long{
    val scheduled=minute(begin+(first.walk+margin)*MINUTE)
    return begin+(t.time-scheduled+(if(allowDelay)t.delayMinutes else 0))*MINUTE
}

internal data class Link(val index:Int,val target:Departure?,val warning:NoticeEvent?)
internal fun chooseLink(plan:AlertPlan,feeds:List<BoardFeed>,i:Int,cur:Departure,planned:Departure?,now:Long):Link?{
    val arrival=cur.arrival?:return null
    val j=i+1
    val next=feeds.getOrNull(j)?:return null
    val connections=eligible(plan.legs[j],next,now,max(minute(now),arrival+plan.transfer))
    val original=planned?.let{next.match(it,false,now)?:it.at(now)}
    val chosen=original?.takeIf{!it.cancelled && it.depart>=arrival+plan.transfer && it.depart>=minute(now)}
        ?:connections.firstOrNull()
    val warning=original?.let{transferWarning(arrival,it,chosen,plan.transfer,plan.legs[j].station)}
    return if(chosen==null && warning==null)null else Link(j,chosen,warning)
}

internal fun alightDue(mode:Int,leg:Config,t:Departure,now:Long):Boolean {
    if(mode==0||leg.to==null)return false
    val remaining=t.arrival?.minus(minute(now))
    if(mode==5)return remaining!=null&&remaining in 0..5
    val stops=if(t.validUntil>now)t.stopsRemaining?:stopsLeft(leg,t.loc) else null
    return stops?.let{it in 0..mode}?: (remaining!=null&&remaining in 0..(mode*2))
}

// Compare the same first train's scheduled and actual connections, through the last leg.
internal data class TripImpact(val target:String,val scheduled:Int,val actual:Int,val estimate:Boolean){
    val affected get()=actual!=scheduled
    fun label()=target+"　"+(if(estimate)"≈ " else "")+(if(affected)hm(scheduled)+" → " else "")+hm(actual)+" 着"
}
internal fun tripImpact(plan:AlertPlan,data:List<BoardFeed>,start:Departure,now:Long,
                        firstConnection:Departure?=null,minimum:(Config)->Int={plan.transfer}):TripImpact?{
    if(!plan.route||data.size!=plan.legs.size)return null
    var original=start.arrival?.minus(start.delayMinutes)?:return null
    var actual:Int=start.arrival
    var approx=start.estimated||!start.delayKnown
    for(i in 1 until data.size){
        val feed=data[i]
        val buffer=minimum(plan.legs[i])
        if(feed.failed)return null
        val scheduled=feed.rows.filter{it.time>=original+buffer}.minByOrNull{it.time}?:return null
        val earliest=max(minute(now),actual+buffer)
        val current=if(i==1&&firstConnection!=null) firstConnection.takeIf{!it.cancelled&&it.depart>=earliest}
            else eligible(plan.legs[i],feed,now,earliest).firstOrNull()
        original=scheduled.arrival?.minus(scheduled.delayMinutes)?:return null
        actual=current?.arrival?:return null
        approx=approx||scheduled.estimated||current.estimated||!current.delayKnown
    }
    return TripImpact(plan.legs.last().destination(),original,actual,approx)
}
internal fun impactChange(impact:TripImpact?,key:String,memory:JSONObject,deadline:Int?=null):NoticeEvent?{
    if(impact==null)return null
    val slot="eta:"+key
    val prior=memory.optInt(slot,impact.scheduled)
    if(prior==impact.actual)return null
    val limit=deadline?.takeIf{it>=0}?.let{it+if(it<180)1440 else 0}
    val crossing=limit!=null&&prior<=limit&&impact.actual>limit
    if(impact.actual-prior<10&&!crossing)return null
    memory.put(slot,impact.actual)
    return NoticeEvent(impact.target+"の到着見込みが変わりました",
        (if(impact.estimate)"≈ " else "")+hm(prior)+" → "+hm(impact.actual)+" 着",true)
}
internal fun journeyProgress(c:Config,t:Departure,now:Long):Int?{
    val total=stopsLeft(c,c.station+"付近")?:return null
    val remaining=if(t.validUntil>now)stopsLeft(c,t.loc) else null
    if(total<=0||remaining==null)return null
    return (100*(total-remaining)/total).coerceIn(0,100)
}
