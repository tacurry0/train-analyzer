package jp.tacurry.itsumono

/** A single snapshot for the Android shade, compact view and screen readers. */
class RideCard internal constructor(
    val leg:Config, raw:Departure, val aboard:Boolean, val next:Config?,
    connection:Departure?, impact:TripImpact?, now:Long, val offline:Boolean,
    internal val link:RideLink=RideLink(),val minimum:Int=3
){
    val train=if(aboard)raw.onBoardAt(now) else raw.at(now)
    val confirm=link.confirm?.takeUnless{offline||link.unavailable}
    val change=if(offline||link.unavailable||next==null)null else confirm?:connection?.at(now)?.takeUnless{it.cancelled}
    private val arrival=if(offline||link.unavailable||confirm!=null)null else impact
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
    val switching=aboard&&next!=null
    val near=switching&&confirm==null&&!offline&&closeToStop(leg,train,now)
    val gap=change?.depart?.let{d->train.arrival?.let{d-it}}
    val following=(if(confirm!=null)link.target else link.following)?.at(now)?.takeIf{!offline&&!link.unavailable&&!it.cancelled&&it.depart>=(change?.depart?:Int.MAX_VALUE)}
    val changeText=when{
        offline||link.unavailable->"再確認中"
        confirm!=null->"乗換確認"
        gap==null->"接続未確認"
        gap<minimum->if(train.estimated)"乗換に注意" else "接続困難"
        gap<=minimum+1||change!=null&&change.time-(train.arrival?:0)<minimum->"余裕わずか"
        else->"乗換 "+gap+"分"
    }
    val showFinal=next!=null&&arrival!=null
    val showFooter=next!=null||(!aboard&&leg.to!=null&&train.arrival!=null)
    val height=if(switching)182 else 84+(if(track!=null)44 else 0)+(if(showFooter)54 else 0)
    val eta=if(next!=null)arrival?.actual else train.arrival
    val etaLabel=arrival?.target ?: if(next!=null)"目的地" else leg.destination()
    val estimated=if(next!=null)arrival?.estimate==true else train.estimated||!train.delayKnown
    val originalEta=if(next!=null)arrival?.scheduled else eta?.minus(train.delayMinutes)
    val etaText=eta?.let{clockPair(originalEta,it,estimated)+"着"}.orEmpty()
    val departureText=change?.let{clockPair(it.time,it.depart)+"発"}.orEmpty()
    val viaText=station+" "+train.arrivalLabel()
    val title=if(switching)when{
        confirm!=null->transferName+"で乗り換えましたか？"
        near->"まもなく "+viaText
        else->transferName+"　"+departureText+"　"+changeText
    }else station+"　"+when{
        train.cancelled->"運休"
        time==null->action
        train.delayed->hm(time-train.delayMinutes)+" → "+hm(time)+suffix
        else->(if(approx)"≈ " else "")+hm(time)+suffix
    }
    val body=buildList{
        if(switching){
            val board=next!!
            if(confirm!=null)add(hm(confirm.depart)+"発　"+confirm.destination()+" の乗車を確認")
            if(change!=null){
                add(board.line.name+"　"+departureText+"　"+change.destination()+
                    (if(change.platform.isEmpty())"" else "　"+change.platform+"番線"))
                if(change.validLocation())add(change.loc)
            }else add(board.line.name+"　接続未確認")
            following?.let{add("次発　"+it.summary())}
            add(viaText+"　"+changeText)
        }else{
            add(listOf(train.kind,train.destination(),status).joinToString("　"))
            if(next!=null)add(transferName+"　"+train.arrivalLabel()+"　"+(change?.let{departureText+" "+it.destination()}?:"接続未確認"))
        }
        if(location.isNotEmpty())add(leg.line.name+"　"+location)
        if(showFooter&&eta!=null)add(etaLabel+"　"+etaText)
    }.joinToString("\n")
}
