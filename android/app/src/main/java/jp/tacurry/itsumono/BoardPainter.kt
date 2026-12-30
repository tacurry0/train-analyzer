package jp.tacurry.itsumono

import android.graphics.*
import java.util.Locale
import kotlin.math.*

class BoardPainter(private val bitmap:Bitmap,private val config:Config?,private val data:Result,
                   private val w:Float,private val h:Float,private val approach:Boolean,
                   private val opacity:Int,private val busy:Boolean) {
    private val g=Canvas(bitmap).apply { scale(bitmap.width/w,bitmap.height/h) }
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply{
        textLocale=Locale.JAPAN
        fontFeatureSettings="'tnum' 1"
        strokeCap=Paint.Cap.ROUND
    }
    private val strong=Typeface.create("sans-serif",Typeface.BOLD)
    private val normal=Typeface.create("sans-serif",Typeface.NORMAL)
    private val unit=min(w/360f,h/124f)
    // Only the sign uses this palette. Settings and controls use the app theme.
    private val ink=0xfffafbfd.toInt()
    private val gray=0xffc4cdd6.toInt()
    private val statusInk=gray
    private val paper=0xff05080b.toInt()
    private val headColor=0xff272e36.toInt()
    private val footer=0xff121c26.toInt()
    private val rule=0xff47515d.toInt()
    private val delayInk=0xffffdc56.toInt()
    private val critical=0xffff9494.toInt()
    private fun lineColor(c:Config):Int{
        val value=c.line.obj.optString("color")
        return if(value.matches(Regex("#[0-9a-fA-F]{6}"))) Color.parseColor(value) else 0xff99aabd.toInt()
    }
    private fun lineText(c:Config):Int{
        // Use the same minimum brightness for text as the web sign.
        val color=lineColor(c)
        val r=Color.red(color);val g=Color.green(color);val b=Color.blue(color)
        val luma=.2126f*r+.7152f*g+.0722f*b
        val mix=if(luma>=154f) .24f else max(.24f,(154f-luma)/(255f-luma))
        fun lift(v:Int)=(v+(255-v)*mix).roundToInt()
        return Color.rgb(lift(r),lift(g),lift(b))
    }
    private fun symbol(c:Config,x:Float,y:Float,size:Float){
        val inset=size*.115f
        box(x,y,size,size,lineColor(c))
        box(x+inset,y+inset,size-inset*2,size-inset*2,Color.WHITE)
        text(c.line.code,x+inset*1.5f,y,size-inset*3,size,size*.52f,paper)
    }
    private fun box(x:Float,y:Float,width:Float,height:Float,c:Int){
        paint.color=c;paint.style=Paint.Style.FILL
        g.drawRect(x,y,x+width,y+height,paint)
    }
    // Fit the glyphs as a group. Never stretch just the horizontal or vertical axis.
    private fun text(s:String,x:Float,y:Float,width:Float,height:Float,size:Float,c:Int=ink,bold:Boolean=true,align:Int=0){
        if(s.isEmpty()||width<=0||height<=0)return
        paint.color=c;paint.style=Paint.Style.FILL
        paint.typeface=if(bold)strong else normal
        paint.textSize=size*4
        val b=Rect()
        paint.getTextBounds(s,0,s.length,b)
        if(b.isEmpty)return
        val k=minOf(.25f,width/b.width(),height*.9f/b.height())
        g.save()
        g.translate(x+(width-b.width()*k)*(align+1)/2,y+(height-b.height()*k)/2)
        g.scale(k,k)
        g.drawText(s,-b.left.toFloat(),-b.top.toFloat(),paint)
        g.restore()
    }
    private fun stroke(c:Int,width:Float){
        paint.style=Paint.Style.STROKE;paint.strokeWidth=width;paint.color=c
    }
    private fun refresh(x:Float,y:Float,r:Float){
        if(busy)return
        stroke(if(data.failed)critical else ink,r*.22f)
        g.drawArc(x-r,y-r,x+r,y+r,23f,292f,false,paint)
        g.drawLine(x+.78f*r,y-1.24f*r,x+.78f*r,y-.6f*r,paint)
        g.drawLine(x+.78f*r,y-.6f*r,x,y-.6f*r,paint)
        if(data.failed)text("!",x-r/2,y-r*.64f,r,r*1.28f,r*1.5f,critical)
    }
    private fun status(x:Float,y:Float,r:Float,t:Departure){
        if(t.subMinute){
            stroke(delayInk,r*.16f)
            g.drawCircle(x,y,r,paint)
            g.drawLine(x,y-.5f*r,x,y,paint)
            g.drawLine(x,y,x+.4f*r,y+.2f*r,paint)
        }else if(t.onTime){
            stroke(statusInk,r*.22f)
            g.drawLine(x-.47f*r,y,x-.13f*r,y+.35f*r,paint)
            g.drawLine(x-.13f*r,y+.35f*r,x+.5f*r,y-.34f*r,paint)
        }else{
            stroke(gray,r*.23f)
            for(i in 0..7)g.drawArc(x-r,y-r,x+r,y+r,i*45f,15f,false,paint)
        }
    }
    private var notice=false
    fun notification(compact:Boolean,heading:String=""){
        notice=true
        val c=config?:return
        val t=data.trains.firstOrNull()?:return
        if(!compact&&heading.isEmpty()){draw();return}
        box(0f,0f,w,h,paper)
        val row=if(compact)h else 49f
        if(!compact){
            box(0f,0f,w,h-row,headColor)
            text(heading,12f,0f,w-24f,h-row,15f,ink,true,-1)
        }
        val y=h-row
        symbol(c,9f,y+(row-26f)/2,26f)
        text(c.station,43f,y,71f,row,18f,ink,true,-1)
        if(t.delayed)text(hm(t.time)+" →",115f,y,61f,row,14f,gray)
        else if(!t.cancelled)status(161f,y+row/2,7f,t)
        text(if(t.cancelled)"運休" else hm(t.depart),180f,y,79f,row,26f,
            when{t.cancelled->critical;t.delayed->delayInk;else->ink})
        text(t.destination(),264f,y,w-274f,row,17f,ink,true,1)
    }
    // Logical width is always 360. The OS supplies the notification header and actions.
    private fun pair(old:Int?,value:Int,x:Float,y:Float,width:Float,height:Float,size:Float,suffix:String,estimate:Boolean=false){
        val changed=old!=null&&old!=value
        val left=if(changed)width*.43f else 0f
        if(changed)text(hm(old!!)+" →",x,y+1,left-4,height,size*.64f,gray,false,1)
        text((if(estimate&&!changed)"≈ " else "")+hm(value)+suffix,x+left,y,width-left,height,size,
            if(changed)delayInk else ink,true,1)
    }
    private fun connectionBoard(r:RideCard,compact:Boolean){
        val c=r.next!!
        val t=r.change
        val gap=r.gap
        val tone=when{
            r.offline||r.link.unavailable->gray
            r.confirm!=null->ink
            gap==null||gap<r.minimum->critical
            gap<=r.minimum+1->delayInk
            else->ink
        }
        val head=if(compact)48f else 33f
        box(0f,0f,w,head,headColor)
        symbol(c,10f,(head-22f)/2f,22f)
        val station=r.transferName.orEmpty()
        if(compact){
            text(if(r.near)"まもなく "+r.station else station,40f,0f,90f,head,18f,ink,true,-1)
            if(r.near&&r.train.arrival!=null)pair(r.train.arrival-r.train.delayMinutes,r.train.arrival,131f,0f,138f,head,23f,"着")
            else if(t!=null)pair(t.time,t.depart,131f,0f,138f,head,23f,"発")
            else text(c.line.name,131f,0f,138f,head,15f)
            text(r.changeText,275f,0f,75f,head,16f,tone,true,1)
            return
        }
        val first=when{
            r.confirm!=null->"乗り換えましたか？"
            r.near->"まもなく "+r.station
            else->station+"駅"
        }
        val span=min(143f,first.length*17f)
        text(first,40f,0f,span,head,17f,ink,true,-1)
        text(c.line.name,49f+span,0f,207f-span,head,14f,gray,true,-1)
        text(r.changeText,260f,0f,89f,head,17f,tone,true,1)
        if(t==null)text(if(r.offline)"運行情報を再確認中" else "次の便を確認できません",12f,34f,336f,70f,18f,gray)
        else{
            text(t.kind,12f,34f,82f,42f,18f,lineText(c),true,-1)
            pair(t.time,t.depart,96f,33f,152f,43f,28f,"発",!t.delayKnown)
            text(t.destination(),255f,34f,94f,42f,20f,ink,true,1)
            box(12f,76f,336f,1f,rule)
            val missed=r.link.missed
            val later=r.following
            val hint=when{
                r.confirm!=null->hm(r.confirm.depart)+"発 "+r.confirm.destination()+" に乗車しましたか？"
                missed!=null->hm(missed.depart)+"発 "+(if(missed.cancelled)"運休" else "接続困難")+" → "+hm(t.depart)+"発に変更"
                later!=null->"次発　"+clockPair(later.time,later.depart)+"　"+later.destination()
                else->""
            }
            text(hint,12f,78f,336f,23f,15f,if(missed!=null)critical else gray,true,-1)
            val where=if(t.validLocation())"乗換先　"+t.loc else ""
            text(where,12f,101f,336f,21f,13f,gray,false,-1)
        }
        box(0f,126f,w,56f,footer)
        box(0f,126f,w,1f,rule)
        box(180f,132f,1f,44f,rule)
        text(r.station,12f,128f,158f,21f,15f,ink,true,-1)
        text(r.etaLabel,191f,128f,157f,21f,15f,ink,true,-1)
        val a=r.train.arrival
        if(a!=null)pair(a-r.train.delayMinutes,a,12f,149f,157f,29f,21f,"着",!r.train.delayKnown||r.train.estimated)
        else text("到着未確認",12f,149f,157f,29f,15f,gray)
        if(r.eta!=null)pair(r.originalEta,r.eta,191f,149f,157f,29f,21f,"着",r.estimated)
        else text("到着未確認",191f,149f,157f,29f,15f,gray)
    }
    internal fun ride(r:RideCard,compact:Boolean){
        val c=r.leg
        val t=r.train
        box(0f,0f,w,h,paper)
        if(r.switching){connectionBoard(r,compact);return}
        val head=if(compact)48f else 36f
        if(!compact)box(0f,0f,w,head,headColor)
        val s=if(compact)26f else 23f
        symbol(c,10f,(head-s)/2f,s)
        val name=if(!compact&&!r.aboard)r.station+"駅" else r.station
        if(compact)text(name,44f,0f,71f,head,19f,ink,true,-1)
        else{
            val heading=if(r.aboard)c.line.name else name
            val span=min(135f,heading.length*17f)
            text(heading,42f,0f,span,head,16.5f,ink,true,-1)
            text(if(r.aboard)t.destination() else c.line.name,54f+span,0f,192f-span,head,14f,gray,true,-1)
            text(r.status,252f,0f,95f,head,17f,if(r.offline||t.delayed)delayInk else statusInk,true,1)
        }
        val y=if(compact)0f else head
        val row=48f
        val left=if(compact)116f else 12f
        val right=if(compact)270f else 250f
        val time=r.time
        if(!compact)text(if(r.aboard)r.station else t.kind,left,y,if(t.delayed)82f else 102f,row,
            if(r.aboard)22f else 19f,if(r.aboard)ink else lineText(c),true,-1)
        val x=if(compact)172f else 150f
        val width=if(compact)75f else 80f
        if(t.cancelled)text("運休",x-20f,y,width+22f,row,23f,critical)
        else if(time!=null){
            when{
                t.delayed->text(hm(time-t.delayMinutes)+" →",x-55f,y,52f,row,13f,gray)
                r.approx->text("≈",x-21f,y,17f,row,17f,gray)
                else->status(x-13f,y+row/2,6.6f,t)
            }
            text(hm(time),x,y,width,row,if(compact)26f else 29f,if(t.delayed)delayInk else ink)
            text(r.suffix,x+width+4f,y+4f,15f,row,15f,gray)
        }else text("乗車中",x-24f,y,width+34f,row,18f,statusInk)
        text(r.action,right,y,w-right-12f,row,if(compact)17f else 21f,if(r.aboard)statusInk else ink,true,1)
        if(compact)return
        r.track?.let{
            box(12f,84f,w-24f,1f,rule)
            drawTrack(it,r.location,85f,42f)
        }
        if(!r.showFooter)return
        val top=h-54f
        box(0f,top,w,54f,footer)
        box(0f,top,w,1f,rule)
        val n=r.next
        if(n!=null){
            val bound=if(r.showFinal)210f else w
            val next=r.change
            val cap="乗換　"+r.transferName
            val a=if(r.aboard)null else t.arrival
            val dest=next?.destination().orEmpty()
            val d=min(78f,dest.length*13f)
            text(cap,12f,top+3f,bound-30f-d,21f,14f,statusInk,true,-1)
            text(dest,bound-12f-d,top+3f,d,21f,13f,gray,true,1)
            val tight=next!=null&&t.arrival!=null&&next.depart-t.arrival<=4
            val x2=if(a==null)12f else 124f
            if(a!=null)pair(a-t.delayMinutes,a,12f,top+22f,106f,28f,16f,"着",t.estimated||!t.delayKnown)
            if(next!=null)text(hm(next.depart)+"発",x2,top+22f,bound-x2-12f,28f,19f,
                if(tight||next.delayed)delayInk else ink,true,-1)
            else text("接続未確認",x2,top+22f,bound-x2-12f,28f,15f,gray,true,-1)
            if(!r.showFinal)return
            box(bound,top+9f,1f,36f,rule)
        }
        val eta=r.eta?:return
        val changed=r.originalEta!=null&&r.originalEta!=eta
        val label=if(r.estimated)"到着見込" else "到着"
        if(n==null){
            text(r.etaLabel,12f,top,118f,54f,19f,ink,true,-1)
            if(changed)text(hm(r.originalEta!!)+" →",133f,top,86f,54f,16f,gray,true,1)
            text((if(r.estimated)"≈ " else "")+hm(eta)+"着",222f,top,125f,54f,24f,if(changed)delayInk else ink,true,1)
        }else{
            text(r.etaLabel,223f,top+3f,67f,21f,14f,ink,true,-1)
            text(label,291f,top+3f,56f,21f,12f,gray,true,1)
            if(changed)text(hm(r.originalEta!!)+" →",223f,top+22f,57f,28f,13f,gray,true,-1)
            text(hm(eta),if(changed)284f else 223f,top+22f,if(changed)63f else 124f,28f,21f,
                if(changed)delayInk else ink,true,if(changed)1 else -1)
        }
    }
    internal fun morning(r:MorningReport,compact:Boolean){
        val c=r.plan.first
        val tone=when{
            r.risk->critical
            r.kind in listOf("normal","recovery")->statusInk
            r.kind=="missing"->gray
            else->delayInk
        }
        box(0f,0f,w,h,paper)
        val head=if(compact)48f else 34f
        box(0f,0f,w,head,headColor)
        symbol(c,10f,(head-22f)/2f,22f)
        if(compact){
            text(c.station,40f,0f,66f,head,17f,ink,true,-1)
            text(r.heading,113f,0f,235f,head,19f,tone,true,1)
            return
        }
        text(c.station+"駅　"+c.line.name,40f,0f,214f,head,15f,ink,true,-1)
        text(if(r.projected)"先行便から試算" else r.trend,258f,0f,90f,head,12f,tone,true,1)
        text(r.heading,12f,35f,336f,34f,21f,tone,true,-1)
        if(r.better!=null){
            text(r.better,12f,73f,336f,39f,21f,ink,true,-1)
            box(0f,119f,w,h-119f,footer)
            val label=if(r.data.has("arrival"))"いつも通りなら　"+r.target+" "+hm(r.data.getInt("arrival"))+" 着見込み" else r.summary
            text(label,12f,120f,336f,45f,16f,gray,true,-1)
            return
        }
        text(r.delayText,12f,69f,209f,22f,15f,ink,true,-1)
        text(r.detail,12f,91f,209f,20f,13f,gray,true,-1)
        val v=r.values
        if(v.size>1){
            val high=max(4,v.max())
            val step=105f/v.size
            v.indices.forEach{
                val height=max(2f,24f*v[it]/high)
                box(237f+it*step,97f-height,step-4f,height,if(v[it]>0)tone else gray)
            }
            text("直近 "+v.size+" 本の遅れ",237f,98f,105f,16f,11f,gray,false)
        }
        if(r.data.has("arrival")){
            box(0f,116f,w,h-116f,footer)
            text(r.summary,12f,117f,336f,28f,15f,ink,true,-1)

        }
    }
    var guideLine:String?=null
    fun draw(){
        val u=unit
        val c=config
        val head=if(notice)39*u else min(h*.29f,43*u)
        val pad=13*u
        val alpha=opacity.coerceIn(35,100)*255/100
        box(0f,0f,w,head,Color.argb(alpha,39,46,54))
        box(0f,head,w,h-head,Color.argb(alpha,5,8,11))
        box(0f,head-u,w,u,rule)
        if(c==null){
            text("Train Analyzer",pad,0f,w-2*pad,head,17*u,ink,true,-1)
            text("タップして駅・路線・方面を設定",pad,head,w-2*pad,h-head,18*u)
            return
        }
        val rail=lineText(c)
        val badge=min(head*.66f,26*u)
        val station=c.station+"駅"
        val direction=guideLine?:c.line.direction(c.from,c.dir)
        val button=if(notice)7*u else min(22f,w*.06f)
        val avail=w-2*button-pad-badge-35*u
        val fs=min(16.5f*u,min(head*.5f,avail/(station.length+.88f*c.line.name.length+.85f*direction.length)))
        val sw=station.length*fs
        val bx=pad+sw+18*u
        val lx=bx+badge+6*u
        val end=w-2*button
        val dw=direction.length*fs*.85f
        text(station,pad,0f,sw,head,fs,ink,true,-1)
        box(bx-10*u,head*.29f,u,head*.42f,rule)
        symbol(c,bx,(head-badge)/2,badge)
        text(c.line.name,lx,0f,end-lx-dw-5*u,head,fs*.89f,ink,true,-1)
        text(direction,end-dw,0f,dw,head,fs*.85f,gray,true,1)
        if(!notice)refresh(w-button,head/2,min(head*.2f,7.7f*u))
        if(data.trains.isEmpty()){
            text(when{busy->"更新中…";data.error.isNotEmpty()->data.error;else->"条件に合う列車がありません"},
                pad,head,w-pad*2,h-head,16*u,if(data.failed)critical else ink)
            return
        }
        val rows=if(approach&&!notice)listOf(data.trains.first()) else data.trains
        val changed=rows.any { it.delayed }
        val showUpdate=!notice&&h>w*.46f && !approach && rows.size<=2
        val tail=if(showUpdate)17*u else 0f
        val rh=(h-head-tail)/(rows.size+if(approach)1 else 0)
        val f=min(rh/39f,w/355f)
        val large=min(1.16f*f,rh/42f)
        val timeWidth=min((if(changed).21f else .25f)*w,85*large)
        val tx=(if(changed).57f else .527f)*w-timeWidth/2
        val gap=8*f
        val right=tx+timeWidth+gap
        val locations=!notice&&!approach&&c.limit==2&&rows.size==2
        val now=System.currentTimeMillis()
        rows.forEachIndexed { index,t->
            val y=head+rh*index
            val sub=if(locations)rh*.345f else 0f
            val main=rh-sub-if(locations)2*f else 0f
            val cy=y+main/2
            val scale=if(locations)min(large,main/29f) else large
            if(locations&&!t.cancelled){
                val valid=t.validLocation()&&t.validUntil>now&&!data.failed
                val location=if(valid)t.loc else "位置未確認"
                val pos=if(c.clockMode!=0&&t.delayed)
                    location+"　"+departureLabel(t,c.clockMode,c.walk,c.ready,now) else location
                box(pad,y+main+sub*.27f,3*f,sub*.46f,if(valid)rail else rule)
                text(pos,pad+8*f,y+main, (if(c.to==null)w-pad else right-10*f)-pad-8*f,
                    sub,min(13*f,sub*.83f),if(valid)statusInk else gray,false,-1)
            }
            if(index!=0)box(pad,y-.5f*u,w-pad*2,.9f*u,rule)
            val leftEnd=if(changed)w*.25f else tx-gap-23*f
            text(t.kind,pad,y,leftEnd-pad,main,18.5f*scale,rail,true,-1)
            when{
                t.cancelled->text("運休",tx,y,timeWidth,main,20*scale,critical)
                t.delayed->{
                    text(hm(t.time),leftEnd+4*f,y,tx-leftEnd-28*f,main,15.5f*scale,gray,false,1)
                    text("→",tx-19*f,y,14*f,main,16*f,gray,false)
                }
                else->status(tx-15*f,cy,7.2f*f,t)
            }
            val display=if(notice||approach)0 else c.clockMode
            val label=if(t.delayed)hm(t.depart) else departureLabel(t,display,c.walk,c.ready,now)
            if(!t.cancelled)text(label,tx,y,timeWidth,main,if(display==0||t.delayed)30*scale else 22*scale,
                if(t.delayed||t.subMinute)delayInk else ink)
            val arrival=c.to!=null && t.arrival!=null&&!t.cancelled
            val destHeight=if(locations)main else if(arrival)rh*.63f else rh
            val dest=t.end.removeSuffix(" 行")
            val suffix=!(dest.endsWith("方面")||dest.endsWith("行")||dest.endsWith("行き")||dest.endsWith("回り")||dest=="行先不明")
            val dw=w-pad-right
            val size=min(20.3f*scale,dw/(dest.length+if(suffix).88f else 0f))
            val small=if(suffix)size*.88f else 0f
            text(dest,right,y,dw-small,destHeight,size,ink,true,1)
            if(suffix)text("行",w-pad-size*.68f,y+size*.1f,size*.68f,destHeight,size*.68f,gray)
            if(arrival)text(c.line.stops[c.to!!]+(if(t.estimated)" ≈ " else " ")+hm(t.arrival!!)+" 着",
                right-(if(locations)8 else 15)*f,y+destHeight,w-pad-right+(if(locations)8 else 15)*f,rh*.31f,12*f,if(t.delayed)delayInk else gray,false,1)
        }
        if(approach){
            box(pad,head+rh*rows.size,w-2*pad,.8f*u,rule)
            drawTrack(c,rows.first().loc,head+rh*rows.size,rh)
        }
        if(showUpdate)text(hm(minute(data.stamp))+" 更新",pad,h-tail-2*u,w-2*pad,tail,10.8f*u,gray,false,1)
    }
    private fun drawTrack(c:Config,loc:String,y:Float,rh:Float){
        if(loc.isBlank() || loc=="位置未確認"){
            for(i in 0..15)box(w*(.11f+.05f*i),y+rh*.3f,w*.025f,1.5f*unit,rule)
            text("位置未確認",w*.12f,y+rh*.39f,w*.76f,rh*.48f,13.5f*unit,gray)
            return
        }
        val rail=lineText(c)
        val parts=loc.split(" → ")
        val near=loc.endsWith("付近")
        val index=c.line.stops.indexOf(parts[0].removeSuffix("付近"))
        val before=listOf(c.from)+c.line.ahead(c.from,-c.dir)
        val distance=before.indexOf(index)
        if(distance<0 || (!near && (parts.size!=2||distance==0||c.line.stops[before[distance-1]]!=parts[1]))){
            text(loc,10f,y,w-20,rh,15*unit);return
        }
        val names=before.take(distance+1).reversed().map { c.line.stops[it] }
        val shown=if(names.size<=4)names else names.take(2)+listOf("…",names.last())
        val cy=y+rh*.31f
        val step=(w*.78f)/max(1,shown.size-1)
        val sx=if(shown.size==1)w*.5f else w*.11f
        val f=min(rh/42,w/360)
        if(shown.size>1)box(sx,cy-f,w*.78f,2*f,gray)
        if(!near)box(sx,cy-1.6f*f,step,3.2f*f,rail)
        shown.forEachIndexed {i,name->
            val x=sx+i*step
            val last=i==shown.lastIndex
            if(i>0 && (near||i>1)){
                val mid=x-step*.5f
                stroke(gray,1.8f*f)
                g.drawLine(mid-3*f,cy-4*f,mid+2*f,cy,paint)
                g.drawLine(mid+2*f,cy,mid-3*f,cy+4*f,paint)
                paint.style=Paint.Style.FILL
            }
            if(name!="…"){
                g.drawCircle(x,cy,5.5f*f,paint.apply{color=ink})
                g.drawCircle(x,cy,3.5f*f,paint.apply{color=if(last)rail else paper})
            }
            text(name,x-w*.078f,y+rh*.51f,w*.156f,rh*.38f,13.5f*f,if(last)rail else ink)
        }
        val x=sx+if(near)0f else step*.5f
        box(x-16*f,cy-10*f,32*f,17*f,ink)
        for(i in 0..3)box(x+(i*7-13)*f,cy-7*f,5.5f*f,7*f,paper)
        box(x-16*f,cy+f,32*f,3.5f*f,rail)
        for(d in listOf(-10,10))g.drawCircle(x+d*f,cy+7*f,2.5f*f,paint.apply{color=gray})
    }
}
