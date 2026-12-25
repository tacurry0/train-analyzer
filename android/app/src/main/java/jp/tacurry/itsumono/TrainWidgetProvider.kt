package jp.tacurry.itsumono

import android.app.*
import android.appwidget.*
import android.content.*
import android.graphics.Bitmap
import android.os.*
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.*

class TrainWidgetProvider : AppWidgetProvider() {
    companion object {
        private const val REFRESH="jp.tacurry.itsumono.REFRESH"
        private const val TICK="jp.tacurry.itsumono.TICK"
        private val generation=AtomicInteger()
        fun refreshAll(c:Context) {
            c.sendBroadcast(Intent(c,TrainWidgetProvider::class.java).setAction(REFRESH))
        }
    }
    private fun ids(c:Context)=AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c,javaClass))
    private fun action(c:Context,op:String)=PendingIntent.getBroadcast(c,0,Intent(c,javaClass).setAction(op),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    override fun onReceive(c:Context,i:Intent){
        when(i.action){
            REFRESH->load(c,true)
            TICK->if(c.getSystemService(PowerManager::class.java).isInteractive)load(c,false)
            else->super.onReceive(c,i)
        }
    }
    override fun onUpdate(c:Context,m:AppWidgetManager,ids:IntArray)=load(c,false)
    override fun onAppWidgetOptionsChanged(c:Context,m:AppWidgetManager,id:Int,options:Bundle)=load(c,false)
    override fun onDisabled(c:Context){
        generation.incrementAndGet()
        c.getSystemService(AlarmManager::class.java).cancel(action(c,TICK))
    }
    private fun load(context:Context,manual:Boolean){
        val c=context.applicationContext
        if(ids(c).isEmpty())return
        val seq=generation.incrementAndGet()
        val result=goAsync()
        thread {
            try{
                val config=Prefs.read(c)
                val data=if(config==null)Result(emptyList(),emptyList()) else
                    runCatching { RailApi.load(config) }.getOrElse { Result(emptyList(),emptyList(),error="時刻表を取得できません") }
                if(seq!=generation.get())return@thread
                val manager=AppWidgetManager.getInstance(c)
                ids(c).forEach { id ->
                    val opt=manager.getAppWidgetOptions(id)
                    val w=opt.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,330).toFloat()
                    val h=opt.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,124).toFloat()
                    val sizes=if(Build.VERSION.SDK_INT>=31)opt.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES) else null
                    val views=if(Build.VERSION.SDK_INT>=31 && sizes!=null && sizes.size in 1..4){
                        RemoteViews(sizes.associateWith { view(c,config,data,it.width,it.height,sizes.size) })
                    }else{
                        val wide=opt.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH,w.toInt()).toFloat()
                        val low=opt.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,h.toInt()).toFloat()
                        RemoteViews(view(c,config,data,wide,low,2),view(c,config,data,w,h,2))
                    }
                    manager.updateAppWidget(id,views)
                }
                val alarm=c.getSystemService(AlarmManager::class.java)
                val next=action(c,TICK)
                alarm.cancel(next)
                if(config==null)return@thread
                val now=System.currentTimeMillis()
                val prefs=c.getSharedPreferences("sync",0)
                if(manual)prefs.edit().putLong("active",now+600000).apply()
                val active=now<prefs.getLong("active",0)||config.ready>now
                val first=data.trains.firstOrNull()
                val gap=first?.let{it.depart-minute(now)}?:15
                val wait=when {
                    active->1
                    gap>5&&config.mode==2->gap-5
                    else->min(5,gap+1)
                }.coerceIn(1,15)
                alarm.set(AlarmManager.ELAPSED_REALTIME,SystemClock.elapsedRealtime()+60000L*wait,next)
            }finally{result?.finish()}
        }
    }
    private fun view(c:Context,s:Config?,data:Result,width:Float,height:Float,copies:Int):RemoteViews{
        val w=if(width>80)width else 330f
        val h=if(height>30)height else 124f
        val dm=c.resources.displayMetrics
        val pixels=min(850000f,dm.widthPixels.toFloat()*dm.heightPixels*.9f)/copies
        val scale=min(dm.density*1.1f,sqrt(pixels/(w*h)))
        val image=Bitmap.createBitmap((w*scale).roundToInt(),(h*scale).roundToInt(),Bitmap.Config.ARGB_8888)
        BoardPainter(image,s,data,w,h).draw()
        val open=Intent(c,MainActivity::class.java).putExtra("settings",s==null)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return RemoteViews(c.packageName,R.layout.widget_train).apply{
            setViewVisibility(R.id.loading,View.GONE)
            setImageViewBitmap(R.id.board,image)
            setContentDescription(R.id.board,if(s==null)"駅と路線を設定" else
                s.station+s.line.name+s.line.direction(s.from,s.dir)+data.error+data.trains.joinToString { it.kind+hm(it.depart)+"発 "+it.end+" "+it.loc })
            setOnClickPendingIntent(R.id.board,PendingIntent.getActivity(c,0,open,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            setOnClickPendingIntent(R.id.refresh,action(c,REFRESH))
        }
    }
}
