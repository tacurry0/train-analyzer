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
    private val white=0xfff5f8fc.toInt()
    private val gray=0xffadbdcd.toInt()
    private val yellow=0xffffde50.toInt()
    private val mint=0xff5ee5c0.toInt()
    private val black=0xff070c12.toInt()
    private val red=0xffff6872.toInt()
    private val rule=0xff3a4958.toInt()
    private val color=runCatching { Color.parseColor(config!!.line.obj.getString("color")) }.getOrDefault(mint)
    private val accent=when(config?.line?.code){
        "JA"->0xff39ddbb.toInt()
        "JC"->0xffff994d.toInt()
        "JY"->0xffb6eb58.toInt()
        else->Color.rgb(89+Color.red(color)*166/255,89+Color.green(color)*166/255,89+Color.blue(color)*166/255)
    }
    private fun box(x:Float,y:Float,width:Float,height:Float,c:Int,r:Float=0f){
        paint.color=c;paint.style=Paint.Style.FILL
        g.drawRoundRect(x,y,x+width,y+height,r,r,paint)
    }
    // Fit the glyphs as a group. Never stretch just the horizontal or vertical axis.
    private fun text(s:String,x:Float,y:Float,width:Float,height:Float,size:Float,c:Int=white,bold:Boolean=true,align:Int=0){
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
        stroke(if(data.failed)yellow else white,r*.22f)
        g.drawArc(x-r,y-r,x+r,y+r,23f,292f,false,paint)
        g.drawLine(x+.78f*r,y-1.24f*r,x+.78f*r,y-.6f*r,paint)
        g.drawLine(x+.78f*r,y-.6f*r,x,y-.6f*r,paint)
        if(data.failed)text("!",x-r/2,y-r*.64f,r,r*1.28f,r*1.5f,yellow)
    }
    private fun status(x:Float,y:Float,r:Float,t:Departure){
        if(t.subMinute){
            paint.color=yellow;paint.style=Paint.Style.FILL
            g.drawCircle(x,y,r,paint)
            stroke(black,r*.22f)
            g.drawLine(x,y-.5f*r,x,y,paint)
            g.drawLine(x,y,x+.4f*r,y+.2f*r,paint)
        }else if(t.onTime){
            paint.color=mint;paint.style=Paint.Style.FILL
            g.drawCircle(x,y,r,paint)
            stroke(black,r*.26f)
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
        box(0f,0f,w,h,black,9f)
        val row=if(compact)h else 49f
        if(!compact)text(heading,12f,0f,w-24f,h-row,15f,if(t.cancelled)red else yellow,true,-1)
        val y=h-row
        box(9f,y+(row-27f)/2,27f,27f,color,5f)
        box(12f,y+(row-21f)/2,21f,21f,white,3f)
        text(c.line.code,13f,y,19f,row,13f,black)
        text(c.station,43f,y,71f,row,18f,white,true,-1)
        if(t.delayed)text(hm(t.time)+" →",115f,y,61f,row,14f,gray)
        else if(!t.cancelled)status(161f,y+row/2,7f,t)
        text(if(t.cancelled)"運休" else hm(t.depart),180f,y,79f,row,26f,
            if(t.cancelled)red else if(t.delayed)yellow else if(t.delayKnown)white else gray)
        text(t.destination(),264f,y,w-274f,row,17f,white,true,1)
    }
    fun draw(){
        val u=unit
        val c=config
        val head=if(notice)39*u else min(h*.29f,43*u)
        val pad=13*u
        val rect=RectF(.5f*u,.5f*u,w-.5f*u,h-.5f*u)
        val rad=13*u
        g.clipPath(Path().apply{addRoundRect(rect,rad,rad,Path.Direction.CW)})
        val alpha=opacity.coerceIn(35,100)*255/100
        val fill=Paint().apply{
            shader=LinearGradient(0f,0f,0f,head,0xff303c4a.toInt(),0xff1e2835.toInt(),Shader.TileMode.CLAMP)
            this.alpha=alpha
        }
        g.drawRect(0f,0f,w,head,fill)
        box(0f,head,w,h-head,Color.argb(alpha,7,12,18))
        stroke(0xff495968.toInt(),u*1.65f)
        g.drawRoundRect(rect,rad,rad,paint)
        box(0f,head-u,w,u,0xff4c5a6b.toInt())
        if(c==null){
            text("Train Analyzer",pad,0f,w-2*pad,head,17*u,white,true,-1)
            text("タップして駅・路線・方面を設定",pad,head,w-2*pad,h-head,18*u)
            return
        }
        val badge=min(head*.66f,26*u)
        val station=c.station+"駅"
        val direction=c.line.direction(c.from,c.dir)
        val button=if(notice)7*u else min(22f,w*.06f)
        val avail=w-2*button-pad-badge-35*u
        val fs=min(16.5f*u,min(head*.5f,avail/(station.length+.88f*c.line.name.length+.85f*direction.length)))
        val sw=station.length*fs
        val bx=pad+sw+18*u
        val lx=bx+badge+6*u
        val end=w-2*button
        val dw=direction.length*fs*.85f
        text(station,pad,0f,sw,head,fs,white,true,-1)
        box(bx-10*u,head*.29f,u,head*.42f,0xff697483.toInt())
        box(bx,(head-badge)/2,badge,badge,color,4.5f*u)
        box(bx+2.4f*u,(head-badge)/2+2.4f*u,badge-4.8f*u,badge-4.8f*u,white,2.5f*u)
        text(c.line.code,bx+4*u,0f,badge-8*u,head,badge*.56f,black)
        text(c.line.name,lx,0f,end-lx-dw-5*u,head,fs*.89f,white,true,-1)
        text(direction,end-dw,0f,dw,head,fs*.85f,0xffdbe5ef.toInt(),true,1)
        if(!notice)refresh(w-button,head/2,min(head*.2f,7.7f*u))
        if(data.trains.isEmpty()){
            text(when{busy->"更新中…";data.error.isNotEmpty()->data.error;else->"条件に合う列車がありません"},
                pad,head,w-pad*2,h-head,16*u,if(data.failed)yellow else white)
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
        rows.forEachIndexed { index,t->
            val y=head+rh*index
            val cy=y+rh/2
            if(index!=0)box(pad,y-.5f*u,w-pad*2,.9f*u,rule)
            val leftEnd=if(changed)w*.25f else tx-gap-23*f
            text(t.kind,pad,y,leftEnd-pad,rh,18.5f*large,accent,true,-1)
            when{
                t.cancelled->text("運休",tx,y,timeWidth,rh,20*large,red)
                t.delayed->{
                    text(hm(t.time),leftEnd+4*f,y,tx-leftEnd-28*f,rh,15.5f*large,gray,false,1)
                    text("→",tx-19*f,y,14*f,rh,16*f,gray,false)
                }
                else->status(tx-15*f,cy,7.2f*f,t)
            }
            if(!t.cancelled)text(hm(t.depart),tx,y,timeWidth,rh,30*large,
                when{t.delayed||t.subMinute->yellow;t.onTime->white;else->0xffc1cdd9.toInt()})
            val arrival=c.to!=null && t.arrival!=null&&!t.cancelled
            val destHeight=if(arrival)rh*.63f else rh
            val dest=t.end.removeSuffix(" 行")
            val suffix=!(dest.endsWith("方面")||dest.endsWith("行")||dest.endsWith("行き")||dest.endsWith("回り")||dest=="行先不明")
            val dw=w-pad-right
            val size=min(20.3f*large,dw/(dest.length+if(suffix).88f else 0f))
            val small=if(suffix)size*.88f else 0f
            text(dest,right,y,dw-small,destHeight,size,white,true,1)
            if(suffix)text("行",w-pad-size*.68f,y+size*.1f,size*.68f,destHeight,size*.68f,0xffd7e0ea.toInt())
            if(arrival)text(c.line.stops[c.to!!]+(if(t.estimated)" ≈ " else " ")+hm(t.arrival!!)+" 着",
                right-15*f,y+destHeight,w-pad-right+15*f,rh*.31f,12*f,gray,false,1)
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
        if(!near)box(sx,cy-1.6f*f,step,3.2f*f,color)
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
                g.drawCircle(x,cy,5.5f*f,paint.apply{color=white})
                g.drawCircle(x,cy,3.5f*f,paint.apply{color=if(last)0xffed3b46.toInt() else black})
            }
            if(last)box(x-w*.084f,y+rh*.51f,w*.168f,rh*.38f,0xffd33140.toInt(),3*f)
            text(name,x-w*.078f,y+rh*.51f,w*.156f,rh*.38f,13.5f*f)
        }
        val x=sx+if(near)0f else step*.5f
        box(x-16*f,cy-10*f,32*f,17*f,white,4*f)
        for(i in 0..3)box(x+(i*7-13)*f,cy-7*f,5.5f*f,7*f,0xff1d2b37.toInt())
        box(x-16*f,cy+f,32*f,3.5f*f,color)
        for(d in listOf(-10,10))g.drawCircle(x+d*f,cy+7*f,2.5f*f,paint.apply{color=gray})
    }
}
