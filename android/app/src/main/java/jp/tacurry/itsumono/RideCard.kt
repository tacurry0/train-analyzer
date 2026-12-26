package jp.tacurry.itsumono

/** A single snapshot for the Android shade, compact view and screen readers. */
class RideCard internal constructor(
    val leg:Config, raw:Departure, val aboard:Boolean, val next:Config?,
    connection:Departure?, impact:TripImpact?, now:Long, val offline:Boolean
){
    val train=raw.at(now)
    val change=if(offline||next==null)null else connection?.at(now)?.takeUnless{it.cancelled}
    private val arrival=if(offline)null else impact
    val location=train.loc.takeIf{!offline&&train.validLocation()}.orEmpty()
    val target=if(aboard)leg.to else leg.from
    val station=target?.let{leg.line.stops[it]}?:leg.line.name
    val time=if(aboard)train.arrival else train.depart
    val approx=aboard&&(train.estimated||!train.delayKnown)
    val suffix=if(aboard)"着" else "発"
    val action=if(!aboard)train.destination() else if(next!=null)"乗換" else if(target!=null)"降車" else train.destination()
    val track=if(location.isNotEmpty()&&target!=null)leg.copy(from=target) else null
    val status=when{
        offline->"再確認中"
        train.cancelled->"運休"
        time==null->"乗車中"
        time<minute(now)->if(aboard)"到着時刻経過" else "発車時刻経過"
        time==minute(now)->"まもなく"
        else->"あと"+(time-minute(now))+"分"
    }
    val transferName=next?.let{
        if(leg.to!=null&&leg.destination()!=it.station)leg.destination()+" → "+it.station else it.station
    }
    val showFinal=next!=null&&arrival!=null
    val showFooter=next!=null||(!aboard&&leg.to!=null&&train.arrival!=null)
    val height=84+(if(track!=null)44 else 0)+(if(showFooter)54 else 0)
    val eta=if(next!=null)arrival?.actual else train.arrival
    val etaLabel=arrival?.target ?: leg.destination()
    val estimated=if(next!=null)arrival?.estimate==true else train.estimated||!train.delayKnown
    val originalEta=if(next!=null)arrival?.scheduled else eta?.minus(train.delayMinutes)
    val title=station+"　"+when{
        train.cancelled->"運休"
        time==null->action
        train.delayed->hm(time-train.delayMinutes)+" → "+hm(time)+suffix
        else->(if(approx)"≈ " else "")+hm(time)+suffix
    }
    val body=buildList{
        add(listOf(train.kind,train.destination(),status).joinToString("　"))
        if(location.isNotEmpty())add(location)
        if(next!=null)add(transferName+"で乗換　"+(change?.let{hm(it.depart)+"発 "+it.destination()}?:"接続未確認"))
        if(showFooter&&eta!=null)add(etaLabel+"　"+(if(estimated)"≈ " else "")+hm(eta)+"着")
    }.joinToString("\n")
}
