package jp.tacurry.itsumono

import android.graphics.*
import kotlin.math.*

class BoardPainter(private val bitmap:Bitmap,private val config:Config?,private val data:Result,
                   private val w:Float,private val h:Float) {
    private val g=Canvas(bitmap).apply { scale(bitmap.width/w,bitmap.height/h) }
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val unit=min(w/360f,h/132f)
    private val white=0xfff8fafc.toInt()
    private val gray=0xffb2bfcc.toInt()
    private val yellow=0xffffdf52.toInt()
    private val black=0xff090c10.toInt()
    private val color=runCatching { Color.parseColor(config!!.line.obj.getString("color")) }.getOrDefault(0xff75bfa7.toInt())
    private val accent=Color.rgb(78+Color.red(color)*177/255,78+Color.green(color)*177/255,78+Color.blue(color)*177/255)
    private fun box(x:Float,y:Float,width:Float,height:Float,c:Int,r:Float=0f){
        paint.color=c;paint.style=Paint.Style.FILL
        g.drawRoundRect(x,y,x+width,y+height,r,r,paint)
    }
    private fun text(s:String,x:Float,y:Float,width:Float,height:Float,size:Float,c:Int=white,bold:Boolean=true,align:Int=0){
        if(s.isEmpty()||width<=0||height<=0)return
        paint.color=c;paint.style=Paint.Style.FILL
        paint.typeface=if(bold)Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        paint.textSize=min(size,height*.92f)*4
        val b=Rect()
        paint.getTextBounds(s,0,s.length,b)
        if(b.isEmpty)return
        val sx=min(.25f,width/b.width())
        val sy=minOf(.25f,height*.9f/b.height(),sx/.74f)
        g.save()
        g.clipRect(x,y,x+width,y+height)
        g.translate(x+(width-b.width()*sx)*(align+1)/2,y+(height-b.height()*sy)/2)
        g.scale(sx,sy)
        g.drawText(s,-b.left.toFloat(),-b.top.toFloat(),paint)
        g.restore()
    }
    private fun refresh(x:Float,y:Float,r:Float){
        paint.style=Paint.Style.STROKE;paint.strokeWidth=r*.27f;paint.color=white
        paint.strokeCap=Paint.Cap.ROUND
        g.drawArc(x-r,y-r,x+r,y+r,15f,295f,false,paint)
        g.drawLine(x+.7f*r,y-1.3f*r,x+.7f*r,y-.65f*r,paint)
        g.drawLine(x+.7f*r,y-.65f*r,x,y-.65f*r,paint)
        paint.style=Paint.Style.FILL
    }
    fun draw(){
        val u=unit
        box(0f,0f,w,h,0xff606c76.toInt(),15*u)
        box(u,u,w-2*u,h-2*u,0xff20262c.toInt(),14*u)
        box(5*u,5*u,w-10*u,h-10*u,black,10*u)
        val c=config
        val head=min(33*u,h*.28f)
        val top=5*u
        val pad=14*u
        box(5*u,top,w-10*u,head,0xff303840.toInt(),6*u)
        refresh(w-21*u,top+head*.5f,head*.22f)
        if(c==null){
            text("Train Analyzer",pad,top,w-3*pad,head,16*u,white,true,-1)
            text("タップして駅・路線・方面を設定",pad,top+head,w-2*pad,h-head-10*u,18*u)
            return
        }
        val size=head*.68f
        val end=w-38*u
        val area=end-pad-size-11*u
        val badgeX=pad+area*.255f
        text(c.station+"駅",pad,top,area*.255f-7*u,head,16*u,white,true,-1)
        box(badgeX,top+(head-size)/2,size,size,color,3*u)
        box(badgeX+2*u,top+(head-size)/2+2*u,size-4*u,size-4*u,white,1.5f*u)
        text(c.line.code,badgeX+3*u,top,size-6*u,head,12*u,black)
        val routeX=badgeX+size+5*u
        text(c.line.name,routeX,top,area*.35f,head,15*u,white,true,-1)
        text(c.line.direction(c.from,c.dir),routeX+area*.35f+5*u,top,area*.395f,head,14*u,white,true,1)
        val start=top+head
        if(data.trains.isEmpty()){
            text(data.error.ifBlank{"条件に合う列車がありません"},pad,start,w-pad*2,(h-start)*.66f,17*u)
            text(if(data.error.isEmpty())"タップして表示条件を確認" else "右上の矢印で再試行",pad,start+(h-start)*.6f,w-pad*2,(h-start)*.32f,12*u,gray)
            return
        }
        val now=System.currentTimeMillis()
        val first=data.trains.first()
        val loc=first.loc
        val near=(c.mode==1||(c.mode==2&&first.depart-minute(now) in 0..5)) &&
                loc.isNotBlank() && loc!="位置未確認"
        val visible=if(near)listOf(first) else data.trains
        val tail=if(h>=96)15*u else 0f
        val rh=(h-start-5*u-tail)/(visible.size+if(near)1 else 0)
        visible.forEachIndexed { index,t->
            val y=start+rh*index
            val f=min(rh/36f,w/350f)
            box(6*u,y,w-12*u,.8f*u,0xff596371.toInt())
            text(t.kind,pad,y,w*.243f,rh,17*f,accent,true,-1)
            if(t.time!=t.depart){
                text(hm(t.time),w*.292f,y,w*.112f,rh,15*f,gray,false,1)
                text("→",w*.411f,y,w*.052f,rh,16*f,gray)
            }
            text(hm(t.depart),w*.468f,y,w*.235f,rh,28*f,if(t.time==t.depart)white else yellow,false,1)
            val endName=if(t.end.endsWith("行")||t.end.endsWith("方面")||t.end=="行先不明")t.end else t.end+" 行"
            val arrival=c.to!=null && t.arrival!=null
            text(endName,w*.731f,y,w*.269f-pad,if(arrival)rh*.59f else rh,19*f,white,true,1)
            if(arrival)text((if(t.estimated)"約" else "")+hm(t.arrival!!)+"着",w*.715f,y+rh*.59f,w*.285f-pad,rh*.39f,12*f,gray,false,1)
        }
        if(near)drawTrack(c,loc,start+rh,rh)
        if(tail>0){
            val fy=h-5*u-tail
            box(6*u,fy,w-12*u,tail,0xff1a2129.toInt(),3*u)
            val left=when {
                c.to!=null->c.line.stops[c.to]+" 到着順"
                c.ready>0->if(c.ready>now)hm(minute(c.ready))+" 駅着" else "駅に到着"
                c.walk>0->"徒歩${c.walk}分"
                else->"発車順"
            }
            text(left+(if(data.fallback)" ・ 区間検索" else ""),pad,fy,w*.58f,tail,10.5f*u,gray,false,-1)
            text(hm(minute(now))+" 更新",w*.6f,fy,w*.4f-pad,tail,10.5f*u,gray,false,1)
        }
    }
    private fun drawTrack(c:Config,loc:String,y:Float,rh:Float){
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
        val cy=y+rh*.32f
        val step=(w*.78f)/max(1,shown.size-1)
        val sx=if(shown.size==1)w*.5f else w*.11f
        val f=min(rh/42,w/360)
        if(shown.size>1)box(sx,cy-f,w*.78f,2*f,gray)
        if(!near)box(sx,cy-1.6f*f,step,3.2f*f,color)
        shown.forEachIndexed {i,name->
            val x=sx+i*step
            val last=i==shown.lastIndex
            if(name!="…"){
                g.drawCircle(x,cy,5.5f*f,paint.apply{color=white})
                g.drawCircle(x,cy,3.5f*f,paint.apply{color=if(last)0xffed3b46.toInt() else black})
            }
            if(last)box(x-w*.084f,y+rh*.54f,w*.168f,rh*.43f,0xffd33140.toInt(),3*f)
            text(name,x-w*.078f,y+rh*.54f,w*.156f,rh*.43f,13.5f*f)
        }
        val x=sx+if(near)0f else step*.5f
        box(x-16*f,cy-10*f,32*f,17*f,white,4*f)
        for(i in 0..3)box(x+(i*7-13)*f,cy-7*f,5.5f*f,7*f,0xff1d2b37.toInt())
        box(x-16*f,cy+f,32*f,3.5f*f,color)
        for(d in listOf(-10,10))g.drawCircle(x+d*f,cy+7*f,2.5f*f,paint.apply{color=gray})
    }
}
