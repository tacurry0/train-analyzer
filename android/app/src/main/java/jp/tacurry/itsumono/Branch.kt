package jp.tacurry.itsumono

/** Compare a through train with a real, still reachable transfer on the same run. */
internal data class Branch(val incoming:Departure,val next:Departure,val via:String,val until:Long){
    val label get()=via+"で乗換　"+hm(requireNotNull(next.arrival))+"着見込み"
}
internal fun branchAt(plan:AlertPlan,current:Departure,boards:List<BoardFeed>,now:Long,minimum:Int):Branch?{
    val alt=plan.morning.alt
    if(plan.legs.size!=1||alt.size!=2||boards.size!=2||boards.any{it.failed})return null
    val (first,second)=alt
    if(first.line.id!=plan.first.line.id||first.from!=plan.first.from||first.dir!=plan.first.dir||
        first.destination()!=second.station||second.destination()!=plan.first.destination()||
        first.line.id.substringBefore('.')!=second.line.id.substringBefore('.'))return null
    fun credible(t:Departure)=t.validUntil>now&&t.delayKnown&&!t.estimated&&!t.cancelled&&t.arrival!=null
    if(!credible(current)||current.number.isBlank()||!current.validLocation()||
        (stopsLeft(first,current.loc)?:0)<1)return null
    val same=(boards[0].riding+boards[0].rows).singleOrNull{it.key==current.key}?:return null
    if(!credible(same)||same.depart!=current.depart||same.loc!=current.loc)return null
    val via=same.arrival?:return null
    if(via-minute(now) !in 1..12)return null
    val next=boards[1].rows.filter{credible(it)&&!isPremium(second.line.id,it.kind)&&it.kind!="特急"&&
        it.time>=via+minimum&&it.depart>=via+minimum+2}.minByOrNull{it.arrival!!}?:return null
    val limit=plan.morning.deadline.let{if(it in 0..179)it+1440 else it}
    if(current.arrival!!-next.arrival!!<5&&!(limit>=0&&next.arrival<=limit&&current.arrival>limit))return null
    return Branch(same,next,second.station,minOf(now+45000,current.validUntil,same.validUntil,next.validUntil))
}
