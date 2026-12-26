package jp.tacurry.itsumono

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.widget.RemoteViews

internal object NoticeLayout {
    fun page(c:Context,p:AlertPlan,route:Boolean):PendingIntent{
        val i=Intent(c,MainActivity::class.java).putExtra("station",p.first.station)
        if(route)i.putExtra("dest",p.legs.last().destination())
        return PendingIntent.getActivity(c,if(route)10000000+p.id else 20000000+p.id,i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
    fun apply(c:Context,b:Notification.Builder,config:Config,rows:List<Departure>,heading:String=""){
        if(rows.isEmpty())return
        val first=rows.first()
        val map=first.validLocation()&&!first.cancelled&&heading.isEmpty()
        fun view(compact:Boolean):RemoteViews{
            val list=if(compact||heading.isNotEmpty())rows.take(1) else rows.take(3)
            val h=when{
                compact->48
                heading.isNotEmpty()->84
                else->39+44*(list.size+if(map)1 else 0)
            }
            val bitmap=Bitmap.createBitmap(540,h*3/2,Bitmap.Config.ARGB_8888)
            val model=Result(list,emptyList())
            BoardPainter(bitmap,config,model,360f,h.toFloat(),map,100,false).notification(compact,heading)
            val description=listOf(heading,config.boardTitle(),config.line.direction(config.from,config.dir),
                list.joinToString("、"){it.summary()},if(map)first.loc else "").filter{it.isNotBlank()}.joinToString("　")
            return RemoteViews(c.packageName,R.layout.notice_board).apply {
                setImageViewBitmap(R.id.notice_image,bitmap)
                setContentDescription(R.id.notice_image,description)
            }
        }
        if(heading.isNotEmpty())b.setSubText(heading)
        b.setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(view(true)).setCustomBigContentView(view(false))
    }
    fun ride(c:Context,b:Notification.Builder,r:RideCard){
        fun view(compact:Boolean):RemoteViews{
            val h=if(compact)48 else r.height
            val bitmap=Bitmap.createBitmap(540,h*3/2,Bitmap.Config.ARGB_8888)
            BoardPainter(bitmap,if(r.switching)r.next else r.leg,Result(listOf(r.train),emptyList()),360f,h.toFloat(),false,100,false)
                .ride(r,compact)
            return RemoteViews(c.packageName,R.layout.notice_board).apply{
                setImageViewBitmap(R.id.notice_image,bitmap)
                setContentDescription(R.id.notice_image,r.title+"　"+r.body)
            }
        }
        b.setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(view(true)).setCustomBigContentView(view(false))
    }
    fun morning(c:Context,b:Notification.Builder,r:MorningReport){
        fun view(compact:Boolean):RemoteViews{
            val h=when{
                compact->48
                r.better!=null->175
                r.data.has("arrival")->148
                else->116
            }
            val bitmap=Bitmap.createBitmap(540,h*3/2,Bitmap.Config.ARGB_8888)
            BoardPainter(bitmap,r.plan.first,Result(emptyList(),emptyList()),360f,h.toFloat(),false,100,false)
                .morning(r,compact)
            return RemoteViews(c.packageName,R.layout.notice_board).apply{
                setImageViewBitmap(R.id.notice_image,bitmap)
                setContentDescription(R.id.notice_image,r.plan.title+"　"+r.heading+"　"+r.body)
            }
        }
        b.setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(view(true)).setCustomBigContentView(view(false))
    }
    // ProgressStyle is a public Android 16 API. Keep older devices on the platform progress bar.
    fun progress(c:Context,b:Notification.Builder,percent:Int,body:String){
        val value=percent.coerceIn(0,100)
        if(Build.VERSION.SDK_INT>=36&&runCatching{
            val style=Class.forName("android.app.Notification\$ProgressStyle")
            val segment=Class.forName("android.app.Notification\$ProgressStyle\$Segment")
            val s=style.getConstructor().newInstance() as Notification.Style
            val bar=segment.getConstructor(Int::class.javaPrimitiveType).newInstance(100)
            style.getMethod("addProgressSegment",segment).invoke(s,bar)
            style.getMethod("setProgress",Int::class.javaPrimitiveType).invoke(s,value)
            style.getMethod("setProgressTrackerIcon",Icon::class.java).invoke(s,Icon.createWithResource(c,R.drawable.ic_status_train))
            b.setStyle(s).setContentText(body)
        }.isSuccess)return
        b.setProgress(100,value,false)
    }
}
