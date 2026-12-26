package jp.tacurry.itsumono

import org.json.JSONArray
import org.json.JSONObject

internal fun List<Config>.filterRoute(main:List<Config>)=takeIf{
    isNotEmpty()&&first().station==main.first().station&&last().destination()==main.last().destination()&&
        all{it.to!=null}&&map{it.line.id to it.from}!=main.map{it.line.id to it.from}
}.orEmpty()

data class Morning @JvmOverloads constructor(val leave:Int=460,val deadline:Int=-1,val count:Int=5,val step:Int=3,
    val sensitivity:Int=1,val recovery:Boolean=true,val advance:Boolean=true,val urgent:Boolean=true,
    val normal:Boolean=false,val alt:List<Config> = emptyList(),val initial:Boolean=true,val growth:Boolean=true){
    fun json()=JSONObject().put("leave",leave).put("deadline",deadline).put("count",count)
        .put("step",step).put("sensitivity",sensitivity).put("recovery",recovery)
        .put("advance",advance).put("urgent",urgent).put("normal",normal)
        .put("alt",JSONArray(alt.map{it.json()})).put("initial",initial).put("growth",growth)
    companion object{
        fun read(o:JSONObject?)=if(o==null)Morning() else Morning(o.getInt("leave"),o.getInt("deadline"),
            o.getInt("count"),o.getInt("step"),o.getInt("sensitivity"),o.getBoolean("recovery"),
            o.getBoolean("advance"),o.getBoolean("urgent"),o.getBoolean("normal"),
            o.getJSONArray("alt").objects().map{it.config()},o.optBoolean("initial",true),o.optBoolean("growth",true))
    }
}

internal fun AlertPlan.cloudWatch():JSONObject{
    fun path(legs:List<Config>)=JSONArray(legs.map{
        JSONObject().put("line",it.line.id).put("from",it.from).put("to",it.to).put("dir",it.dir)
    })
    return morning.json().put("transfer",transfer).put("onward",path(legs.drop(1)))
        .put("alt",path(morning.alt))
}

internal object MorningCheck {
    // Keep only the most recent observation and the start of each continuous dwell locally.
    private fun sample(p:AlertPlan,b:BoardFeed,now:Long,cut:Int,state:JSONObject):JSONObject{
        val history=state.optJSONObject("observations")?:JSONObject()
        val list=(b.rows+b.riding).filter{it.number.isNotBlank()&&it.validUntil>now&&it.delayKnown&&!it.cancelled}
        for(t in list){
            val prev=history.optJSONObject(t.key)
            if(prev!=null&&prev.optLong("until")>=t.validUntil)continue
            val loc=if(t.validLocation())t.loc else ""
            val same=prev!=null&&loc.isNotEmpty()&&prev.optString("loc")==loc&&now-prev.optLong("at")<5*MINUTE
            val gain=if(prev!=null&&now-prev.optLong("at")<5*MINUTE)t.delayMinutes-prev.optInt("d") else 0
            history.put(t.key,JSONObject().put("time",t.time).put("d",t.delayMinutes).put("at",now)
                .put("until",t.validUntil).put("loc",loc).put("gain",gain)
                .put("start",if(same)prev!!.getLong("start") else now)
                .put("initial",if(same)prev!!.getInt("initial") else t.delayMinutes)
                .put("samples",if(same)prev!!.getInt("samples")+1 else 1))
        }
        history.keys().asSequence().toList().filter{now-history.getJSONObject(it).optLong("at")>60*MINUTE}
            .forEach{history.remove(it)}
        state.put("observations",history)
        val observations=history.keys().asSequence().map{history.getJSONObject(it)}
            .filter{now-it.optLong("at")<15*MINUTE&&it.optInt("time") in minute(now)-45..cut}
            .sortedBy{it.optInt("time")}.toList().takeLast(p.morning.count)
        val live=observations.filter{it.optLong("until")>now}
        val s=JSONObject().put("series",JSONArray())
        if(live.isEmpty())return s
        val stall=live.find{it.optInt("samples")>=3&&now-it.getLong("start")>=3*MINUTE&&it.getInt("d")-it.getInt("initial")>=2}
        val spot=stall?:live.filter{it.optInt("gain")>0}.maxByOrNull{it.optInt("gain")}
        val uneven=observations.zipWithNext().any{(a,b)->
            val gap=b.getInt("time")-a.getInt("time")
            gap>0&&2*kotlin.math.abs(b.getInt("d")-a.getInt("d"))>=maxOf(6,gap)
        }
        return s.put("series",JSONArray(observations.map{it.getInt("d")})).put("stopped",stall!=null)
            .put("spot",spot?.optString("loc").orEmpty()).put("gap",uneven)
    }

    private data class Path(val trains:List<Departure>,val end:Int){
        val first get()=trains.first()
    }
    // Backwards scan so a later express overtaking a local train remains eligible.
    private fun paths(parts:List<BoardFeed>,buffer:Int,now:Long,scheduled:Boolean=false,
                      subject:Departure?=null,lag:Int=0):List<Path>{
        var next=listOf<Path>()
        for(i in parts.indices.reversed()){
            val rows=parts[i].rows.mapNotNull{r->
                val t=if(scheduled)r.at(Long.MAX_VALUE) else r.at(now)
                val eta=t.arrival?:return@mapNotNull null
                if(t.cancelled||t.depart<minute(now))return@mapNotNull null
                t to (eta+if(i==0&&r.key==subject?.key)lag else 0)
            }.sortedByDescending{it.second}
            val pool=next.sortedByDescending{it.first.depart}
            var j=0
            var best:Path?=null
            next=rows.mapNotNull{(t,arr)->
                if(i==parts.lastIndex)Path(listOf(t),arr) else {
                    while(j<pool.size&&pool[j].first.depart>=arr+buffer){
                        val q=pool[j++]
                        if(best==null||q.end<=best!!.end)best=q
                    }
                    best?.let{Path(listOf(t)+it.trains,it.end)}
                }
            }
        }
        return next.sortedBy{it.first.depart}
    }

    fun assess(p:AlertPlan,data:List<BoardFeed>,now:Long,state:JSONObject):JSONObject{
        val w=p.morning
        val m=minute(now)
        val leave=w.leave+if(w.leave<180)1440 else 0
        val cut=maxOf(m,leave)+p.first.walk
        val ready=m+p.first.walk
        val deadline=if(w.deadline<0)null else leave+(w.deadline-w.leave+1440)%1440
        val first=data.first()
        val s=sample(p,first,now,cut,state).put("at",now).put("leave",leave).put("deadline",deadline)
        val target=first.rows.filter{it.time>=cut}.minByOrNull{it.time}?.at(now)?:return s
        val series=s.series()
        val typical=if(series.size>=3)series.takeLast(3).sorted()[1] else 0
        val forecast=!target.delayKnown&&!target.cancelled&&typical>=p.threshold&&series.last()>=p.threshold
        val lag=if(forecast)typical else target.delayMinutes
        s.put("train",target.time).put("known",target.delayKnown).put("cancel",target.cancelled)
            .put("lag",lag).put("projected",forecast).put("loc",if(target.validLocation())target.loc else "")
        if(p.first.to==null)return s
        val main=data.take(p.legs.size)
        val base=paths(main,p.transfer,now,true).find{it.first.key==target.key}?:return s
        val options=paths(main,p.transfer,now,subject=target,lag=if(forecast)lag else 0).filter{it.first.depart>=ready}
        val planned=options.find{it.first.key==target.key}?:options.find{it.first.depart>=cut}?:return s
        // A delayed previous departure can now be caught without leaving earlier.
        val usual=options.filter{it.first.depart>=cut&&it.first.time<target.time&&it.first.delayed&&it.end<planned.end}
            .minByOrNull{it.end}?:planned
        if(usual!==planned)s.put("catch",usual.first.depart).put("projected",false)
        val proof=target.delayKnown||target.cancelled||forecast||usual.trains.any{it.delayed}
        s.put("arrival",usual.end).put("scheduled",base.end).put("evidence",proof)
        val limit=deadline?:base.end
        if(!proof||usual.end<=limit&&usual.end-base.end<5)return s
        val earlier=options.filter{it.first.time<target.time&&it.first.depart<cut&&it.end<usual.end&&
            (!forecast||it.first.delayKnown)}
        val prev=earlier.filter{it.end<=limit}.maxByOrNull{it.first.depart}?:earlier.minByOrNull{it.end}
        val other=paths(data.drop(main.size),p.transfer,now).filter{it.first.depart>=cut&&it.end<usual.end}.minByOrNull{it.end}
        val pick=if(other!=null&&(prev==null||other.end<=maxOf(limit,prev.end)))other else prev
        if(pick!=null)s.put("option",JSONObject().put("early",pick===prev).put("depart",pick.first.depart)
            .put("end",pick.end).put("leave",pick.first.depart-p.first.walk).put("pins",JSONArray(pick.trains.map{it.key})))
        return s
    }

    fun decide(p:AlertPlan,s:JSONObject,state:JSONObject):String?{
        val w=p.morning
        val series=s.series()
        val lag=s.optInt("lag")
        val d=maxOf(lag,series.lastOrNull()?:0)
        val impact=if(s.optBoolean("evidence"))s.optInt("arrival")-s.optInt("scheduled") else 0
        val opt=s.optJSONObject("option")?.takeIf{!it.optBoolean("early")||w.advance}
        val prev=state.optString("kind")
        val severe=w.urgent&&s.optBoolean("evidence")&&s.has("deadline")&&s.optInt("arrival")>s.optInt("deadline")
        val kind=when{
            severe->"deadline"
            s.optBoolean("cancel")->"cancel"
            opt!=null&&!opt.optBoolean("early")->"route"
            opt!=null&&w.advance->"early"
            impact>=10->"impact"
            (w.sensitivity!=2||p.first.to==null)&&(lag>=p.threshold||series.takeLast(3).count{it>=p.threshold}>=2||
                s.optBoolean("stopped")||s.optBoolean("gap")&&w.sensitivity!=2)->"delay"
            series.isEmpty()&&!s.optBoolean("known")->return null
            prev!=""&&prev!="normal"&&prev!="recovery"&&series.size>=2&&series.takeLast(2).all{it<p.threshold}&&
                d<p.threshold&&impact<5&&(!state.optBoolean("affected")||s.optBoolean("known")&&s.has("arrival"))->"recovery"
            w.normal&&prev.isEmpty()&&series.size>=2&&d<p.threshold->"normal"
            else->return null
        }
        val key=opt?.optJSONArray("pins")?.optString(0).orEmpty()
        if(prev==kind&&(kind=="normal"||kind=="recovery"))return null
        if(prev==kind&&key==state.optString("option")&&kotlin.math.abs(d-state.optInt("d"))<w.step&&
            (kind=="delay"||kotlin.math.abs(s.optInt("arrival")-state.optInt("eta"))<5))return null
        val announce=kind!="delay"||if(prev=="delay")w.growth&&d>=state.optInt("d")+w.step else w.initial
        if(kind=="delay"&&prev=="delay"&&d>state.optInt("d")&&!announce)return null
        if(state.has("d"))s.put("previous",state.getInt("d"))
        state.put("kind",kind).put("d",d).put("option",key).put("eta",s.optInt("arrival"))
            .put("affected",severe||impact>=5).put("eventAt",s.optLong("at"))
        if(!announce||kind=="recovery"&&!w.recovery)return null
        return kind
    }
}
internal fun JSONObject.series():List<Int>{
    val a=optJSONArray("series")?:return emptyList()
    return (0 until a.length()).map{a.getInt(it)}
}
