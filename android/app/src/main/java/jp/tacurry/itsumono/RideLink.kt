package jp.tacurry.itsumono

/** The chosen service, other boardable trains and a separate, explicit boarding confirmation. */
internal data class RideLink(
    val options:List<Departure> = emptyList(), val missed:Departure?=null,
    val confirm:Departure?=null, val unavailable:Boolean=false
){
    val target get()=options.firstOrNull()
    val following get()=options.getOrNull(1)
    fun advance()=if(options.size<2)this else copy(options=options.drop(1),missed=null,confirm=null)
}
internal fun rideLink(c:Config,board:BoardFeed,incoming:Departure,prior:RideLink,minimum:Int,now:Long,
                      aboard:Boolean,pin:String?):RideLink{
    val arrival=incoming.arrival?:return RideLink(unavailable=true)
    val clock=minute(now)
    if(board.failed)return prior.copy(unavailable=true)
    val options=eligible(c,board,now,maxOf(clock,arrival+minimum)).sortedBy{it.depart}
    val previous=prior.target?:board.rows.firstOrNull{it.key==pin}
        ?:board.rows.filter{it.time>=arrival-incoming.delayMinutes+minimum&&it.time>=clock}.minByOrNull{it.time}
            ?.takeIf{it.time<arrival+minimum}
    // A train that already left can only be selected by confirming the actual transfer.
    fun observed(t:Departure):Departure{
        val updated=board.match(t,true,now)
        return updated?.takeIf{it.cancelled||it.delayKnown||it.validLocation()}?:t.onBoardAt(now)
    }
    val original=previous?.let(::observed)
    val tight=original!=null&&(original.cancelled||original.depart<arrival+minimum)
    val alreadyLeft=original!=null&&(original.depart<clock||board.riding.any{it.key==original.key})
    val confirm=if(!aboard)null else prior.confirm?.let(::observed)?.takeUnless{it.cancelled}
        ?:original?.takeIf{!tight&&alreadyLeft&&arrival<=clock&&prior.target!=null}
    val dropped=if(tight)original else prior.missed
    val match=options.indexOfFirst{it.key==original?.key}
    val ordered=if(match>=0)options.drop(match) else options
    // Drop obsolete warnings when the original train has become the selected service again.
    if(dropped!=null&&dropped.key==ordered.firstOrNull()?.key)return RideLink(ordered,confirm=confirm)
    return RideLink(ordered,dropped,confirm,board.failed)
}

internal fun Departure.arrivalLabel():String{
    val end=arrival?:return "到着未確認"
    return clockPair(end-delayMinutes,end,estimated||!delayKnown)+"着"
}

internal fun clockPair(old:Int?,current:Int,estimated:Boolean=false)=
    (if(old!=null&&old!=current)hm(old)+" → " else if(estimated)"≈ " else "")+hm(current)

internal fun closeToStop(c:Config,t:Departure,now:Long):Boolean{
    val stops=if(t.validUntil>now)t.stopsRemaining?:stopsLeft(c,t.loc) else null
    return stops?.let{it<=1}?: (t.arrival?.minus(minute(now))?.let{it in 0..2}==true)
}
