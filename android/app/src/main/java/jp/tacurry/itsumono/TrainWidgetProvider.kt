package jp.tacurry.itsumono

import android.app.*
import android.appwidget.*
import android.content.*
import android.graphics.Bitmap
import android.os.*
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.*

class TrainWidgetProvider : AppWidgetProvider() {
    companion object {
        const val PIN="jp.tacurry.itsumono.PIN"
        private const val REFRESH="jp.tacurry.itsumono.REFRESH"
        private const val TOGGLE="jp.tacurry.itsumono.TOGGLE"
        private const val TICK="jp.tacurry.itsumono.TICK"
        private val workers=Executors.newFixedThreadPool(4)
        private val tickets=ConcurrentHashMap<Int,Any>()
        fun refresh(c:Context,id:Int){
            c.sendBroadcast(Intent(c,TrainWidgetProvider::class.java).setAction(REFRESH)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id))
        }
        fun refreshAll(c:Context)=refresh(c,0)
    }
    private fun action(c:Context,id:Int,op:String)=PendingIntent.getBroadcast(c,id,Intent(c,javaClass)
        .setAction(op).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    override fun onReceive(c:Context,i:Intent){
        Boards.migrate(c)
        val id=i.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,0)
        when(i.action){
            PIN->{
                val p=Boards.consume(c,i.data?.lastPathSegment?:return)?:return
                if(id !in Boards.ids(c))return
                Boards.save(c,id,p)
                load(c,intArrayOf(id),true)
            }
            REFRESH->load(c,if(id==0)Boards.ids(c) else intArrayOf(id),true)
            TICK->load(c,intArrayOf(id),false)
            TOGGLE->{
                val now=System.currentTimeMillis()
                val p=Boards.profile(c,id)?:return
                val s=p.active(now)
                val d=Boards.cached(c,id,s,now)
                Boards.touch(c,id)
                Boards.toggle(c,id,p,d?:Result(emptyList(),emptyList()),now)
                if(d==null||d.trains.isEmpty())load(c,intArrayOf(id),true)
                else {
                    val updated=Boards.profile(c,id)?:return
                    publish(c,id,updated,d,tickets.containsKey(id))
                    if(d.failed||now-d.stamp>=60000)load(c,intArrayOf(id),true)
                }
            }
            else->super.onReceive(c,i)
        }
    }
    override fun onUpdate(c:Context,m:AppWidgetManager,ids:IntArray)=load(c,ids,false)
    override fun onAppWidgetOptionsChanged(c:Context,m:AppWidgetManager,id:Int,options:Bundle)=load(c,intArrayOf(id),false)
    override fun onDeleted(c:Context,ids:IntArray){
        for(id in ids){
            tickets.remove(id)
            c.getSystemService(AlarmManager::class.java).cancel(action(c,id,TICK))
            Boards.delete(c,id)
        }
    }
    override fun onRestored(c:Context,old:IntArray,new:IntArray){
        val saved=old.map{Boards.profile(c,it)}
        onDeleted(c,old)
        new.forEachIndexed { n,id->saved.getOrNull(n)?.let{Boards.save(c,id,it)} }
    }
    private fun load(context:Context,ids:IntArray,manual:Boolean){
        if(ids.isEmpty())return
        val c=context.applicationContext
        val result=goAsync()
        val left=AtomicInteger(ids.size)
        val ui=Handler(Looper.getMainLooper())
        var finished=false
        val deadline=Runnable { finished=true;result?.finish() }
        ui.postDelayed(deadline,9000)
        for(id in ids){
            val ticket=Any()
            tickets[id]=ticket
            if(manual)Boards.touch(c,id)
            val start=System.currentTimeMillis()
            val p=Boards.profile(c,id)
            val s=p?.active(start)
            val cache=s?.let{Boards.cached(c,id,it,start)}
            if(s!=null)publish(c,id,p,cache?:Result(emptyList(),emptyList()),true)
            workers.execute{
                val data=if(s==null)Result(emptyList(),emptyList()) else runCatching {RailApi.load(s,c)}.getOrElse {
                    val d=Boards.cached(c,id,s,System.currentTimeMillis())
                    if(d==null || d.trains.isEmpty()) Result(emptyList(),emptyList(),error="時刻表を取得できません",failed=true)
                    else {
                        val rows=d.trains.map { it.at(Long.MAX_VALUE) }.filter { it.depart>=s.cutoff(System.currentTimeMillis()) }
                            .sortedBy { if(s.to!=null)it.arrival else it.depart }
                        d.copy(trains=rows,failed=true,error=if(rows.isEmpty())"時刻表を取得できません" else "")
                    }
                }
                ui.post{
                    try{
                        if(!tickets.remove(id,ticket))return@post
                        val updated=Boards.profile(c,id)
                        val current=updated?.active(System.currentTimeMillis())
                        if(s?.cacheKey()!=current?.cacheKey()){
                            if(current!=null)refresh(c,id)
                            return@post
                        }
                        if(current!=null)Boards.cache(c,id,current,data)
                        publish(c,id,updated,data,false)
                    }finally{
                        if(left.decrementAndGet()==0 && !finished){
                            ui.removeCallbacks(deadline)
                            result?.finish()
                        }
                    }
                }
            }
        }
    }
    private fun publish(c:Context,id:Int,profile:Profile?,data:Result,busy:Boolean){
        val now=System.currentTimeMillis()
        val s=profile?.active(now)
        val manager=AppWidgetManager.getInstance(c)
        val opt=manager.getAppWidgetOptions(id)
        val w=opt.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,330).toFloat()
        val h=opt.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,124).toFloat()
        val sizes=if(Build.VERSION.SDK_INT>=31)opt.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES) else null
        val near=s!=null&&Boards.near(c,id,s,data,now)
        fun view(width:Float,height:Float,count:Int)=view(c,id,s,data,width,height,count,near,profile?.opacity?:100,busy)
        val views=if(Build.VERSION.SDK_INT>=31 && sizes!=null && sizes.size in 1..4){
            RemoteViews(sizes.associateWith { view(it.width,it.height,sizes.size) })
        } else {
            val wide=opt.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH,w.toInt()).toFloat()
            val low=opt.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,h.toInt()).toFloat()
            RemoteViews(view(wide,low,2),view(w,h,2))
        }
        manager.updateAppWidget(id,views)
        if(s==null)return
        val gap=data.trains.firstOrNull()?.let{it.depart-minute(now)}?:15
        val minutes=when{
            busy||profile?.follow==true&&RideService.running||s.clockMode!=0||data.failed||Boards.active(c,id,now)||s.ready>now->1
            gap>5&&s.mode==2->min(gap-5,5)
            else->min(5,gap+1)
        }.coerceAtLeast(1)
        val expiry=data.trains.map{it.validUntil}.filter{it>now}.minOrNull()?:Long.MAX_VALUE
        val period=(1..minutes).firstOrNull{profile.alternate(now+it*60000)!=profile.alternate(now)}?:minutes
        val wait=min(period*60000-now%60000+500,expiry-now).coerceAtLeast(5000L)
        c.getSystemService(AlarmManager::class.java).set(AlarmManager.ELAPSED_REALTIME,
            SystemClock.elapsedRealtime()+wait,action(c,id,TICK))
    }
    private fun view(c:Context,id:Int,s:Config?,data:Result,width:Float,height:Float,copies:Int,
                     near:Boolean,opacity:Int,busy:Boolean):RemoteViews{
        val w=if(width>80)width else 330f
        val h=if(height>30)height else 124f
        val dm=c.resources.displayMetrics
        val pixels=min(1200000f,dm.widthPixels.toFloat()*dm.heightPixels*.85f)/copies
        val scale=min(dm.density*1.1f,sqrt(pixels/(w*h)))
        val image=Bitmap.createBitmap((w*scale).roundToInt(),(h*scale).roundToInt(),Bitmap.Config.ARGB_8888)
        val guide=if(s!=null&&Boards.profile(c,id)?.follow==true)RideService.snapshot?.let{snap->
            val first=snap.optJSONArray("legs")?.optJSONObject(0)
            if(first?.optString("id")!=s.line.id||first.optInt("from")!=s.from||first.optInt("dir")!=s.dir||
                s.to!=null&&first.optInt("to")!=s.to||snap.optLong("freshThrough")<System.currentTimeMillis())null
            else snap.optString("guide").ifEmpty{null}
        } else null
        BoardPainter(image,s,data,w,h,near,opacity,busy).apply{guideLine=guide}.draw()
        val intent=if(s==null)Intent(c,WidgetActivity::class.java).setAction(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id) else Intent(c,MainActivity::class.java).putExtra("station",s.station).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val open=PendingIntent.getActivity(c,id,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return RemoteViews(c.packageName,R.layout.widget_train).apply{
            setViewVisibility(R.id.loading,View.GONE)
            setViewVisibility(R.id.busy,if(busy)View.VISIBLE else View.GONE)
            setImageViewBitmap(R.id.board,image)
            setContentDescription(R.id.board,if(s==null)"駅と路線を設定" else
                s.station+s.line.name+(guide?:s.line.direction(s.from,s.dir))+data.error+data.trains.take(if(near)1 else s.limit).joinToString {
                    it.kind+hm(it.depart)+"発 "+it.end+" "+it.loc+when{it.cancelled->"運休";it.subMinute->"1分未満の遅れ";it.onTime->"定刻";it.delayed->"遅れ";else->"遅れ未確認"}
                }+(if(near)"、時刻表に切り替え" else "、接近案内に切り替え"))
            setOnClickPendingIntent(R.id.board,if(s==null)open else action(c,id,TOGGLE))
            setOnClickPendingIntent(R.id.open,open)
            setOnClickPendingIntent(R.id.refresh,if(s==null)open else action(c,id,REFRESH))
        }
    }
}
