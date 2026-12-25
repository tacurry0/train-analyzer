package jp.tacurry.itsumono

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.*
import java.util.concurrent.TimeUnit

object RailNotice {
    const val BOARD="timetable"
    const val LEAVE="leave"
    const val LIVE="live"
    const val DELAY="delay"
    const val RISK="risk"
    const val EXIT="arrival"
    const val SOUND="arrival_sound"
    const val TEST="test"
    const val LIVE_ID=40
    val names=linkedMapOf(BOARD to "発車案内",LEAVE to "出発のお知らせ",LIVE to "移動中の案内",
        DELAY to "遅れ・時刻変更",RISK to "運休・大幅な遅れ・乗り換え",EXIT to "降車・乗換駅（振動）",
        SOUND to "降車・乗換駅（音あり）",TEST to "テスト通知")
    private const val FLAGS=PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    fun manager(c:Context)=c.getSystemService(NotificationManager::class.java)
    fun enabled(c:Context)=manager(c).areNotificationsEnabled()
    fun allowed(c:Context,channel:String)=enabled(c)&&manager(c).getNotificationChannel(channel)?.importance!=NotificationManager.IMPORTANCE_NONE
    fun createChannels(c:Context){
        val mgr=manager(c)
        for((key,label) in names){
            if(mgr.getNotificationChannel(key)!=null)continue
            val quiet=key==BOARD||key==LIVE
            val alarm=key in setOf(RISK,EXIT,SOUND)
            val level=if(quiet)NotificationManager.IMPORTANCE_LOW else if(alarm)NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT
            val ch=NotificationChannel(key,label,level)
            if(!alarm||key==EXIT)ch.setSound(null,null)
            if(key==EXIT||key==SOUND)ch.vibrationPattern=longArrayOf(0,650,250,650,250,850)
            else if(!quiet)ch.vibrationPattern=longArrayOf(0,180,120,260)
            ch.enableVibration(!quiet)
            ch.setShowBadge(!quiet)
            mgr.createNotificationChannel(ch)
        }
    }
    fun cancel(c:Context,id:Int){
        for(n in 0..4)manager(c).cancel(id*10+n)
    }
    fun styled(s:String):CharSequence{
        val a=SpannableString(s)
        val flags=Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        for(m in Regex("[0-2][0-9]:[0-5][0-9] → [0-2][0-9]:[0-5][0-9]").findAll(s)){
            val i=m.range.first
            a.setSpan(RelativeSizeSpan(.82f),i,i+5,flags)
            a.setSpan(ForegroundColorSpan(0xff8c9ba9.toInt()),i,i+5,flags)
            a.setSpan(ForegroundColorSpan(0xffeaad18.toInt()),i+8,i+13,flags)
            a.setSpan(StyleSpan(Typeface.BOLD),i+8,i+13,flags)
        }
        s.forEachIndexed {i,ch->
            val color=when(ch){'✓'->0xff13b691.toInt();'◌'->0xff92a2b0.toInt();'◷'->0xffedae12.toInt();else->null}
            if(color!=null)a.setSpan(ForegroundColorSpan(color),i,i+1,flags)
        }
        return a
    }
    private fun base(c:Context,key:String,title:String,body:String,timeout:Long):Notification.Builder {
        val open=PendingIntent.getActivity(c,1,Intent(c,AlertsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),FLAGS)
        return Notification.Builder(c,key)
            .setSmallIcon(R.drawable.ic_status_train)
            .setColor(if(key==RISK)0xffe65447.toInt() else 0xff00a88a.toInt())
            .setContentTitle(styled(title)).setContentText(styled(body.substringBefore('\n')))
            .setStyle(Notification.BigTextStyle().bigText(styled(body)))
            .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open)
            .setCategory(if(key==LIVE)Notification.CATEGORY_NAVIGATION else Notification.CATEGORY_EVENT)
            .setTimeoutAfter(timeout.coerceAtLeast(1000))
    }
    private fun Notification.Builder.action(label:String,intent:PendingIntent):Notification.Builder=
        addAction(Notification.Action.Builder(null,label,intent).build())

    @JvmOverloads fun live(c:Context,title:String,body:String,aboard:Boolean,transfer:Boolean,chip:String,progress:Int?=null):Notification{
        val builder=base(c,LIVE,title,body,TimeUnit.HOURS.toMillis(2)).setOngoing(true)
            .setOnlyAlertOnce(true).setShowWhen(false).setCategory(Notification.CATEGORY_NAVIGATION)
        if(!aboard){
            builder.action("次の便",RideService.pending(c,0,"next"))
            builder.action("乗車した",RideService.pending(c,0,"aboard"))
        }else if(transfer)builder.action("乗り換えた",RideService.pending(c,0,"transfer"))
        else builder.action("更新",RideService.pending(c,0,"refresh"))
        builder.action("終了",RideService.pending(c,0,"end"))
        if(progress!=null)NoticeLayout.progress(c,builder,progress,body.replace("\n","　"))
        if(Build.VERSION.SDK_INT>=36){
            // Compile against SDK 35 while also supporting Android 16's public Live Update methods.
            runCatching{Notification.Builder::class.java.getMethod("setRequestPromotedOngoing",Boolean::class.javaPrimitiveType).invoke(builder,true)}
            if(chip.isNotEmpty())runCatching{Notification.Builder::class.java.getMethod("setShortCriticalText",String::class.java).invoke(builder,chip)}
        }
        return builder.build()
    }
    fun board(c:Context,p:AlertPlan,title:String,body:String,expire:Long,firstKey:String="",refresh:Boolean=false,rows:List<Departure> = emptyList()):Boolean{
        val key=if(p.type==AlertKind.LEAVE)LEAVE else BOARD
        val id=p.id*10
        val life=expire-System.currentTimeMillis()
        if(life<=0||!allowed(c,key))return false
        val b=base(c,key,title,body,life).setAutoCancel(true).setOnlyAlertOnce(true)
        NoticeLayout.apply(c,b,p.first,rows,if(key==LEAVE)title else "")
        b.setContentIntent(NoticeLayout.page(c,p,p.route))
        if(firstKey.isNotBlank())b.action("駅に向かう",RideService.pending(c,p.id,"start",firstKey))
        if(firstKey.isNotBlank()&&p.route)b.action("駅の発車標",NoticeLayout.page(c,p,false))
        else b.action("更新",AlertTimer.pending(c,p.id,"manual"))
        b.action("今日は終了",AlertTimer.pending(c,p.id,"pause"))
        manager(c).notify(id,b.build())
        if(!refresh)AlertStore.history(c,title,body)
        return true
    }
    fun event(c:Context,id:Int,event:NoticeEvent,channel:String=if(event.important)RISK else DELAY,
              expiry:Long=5*MINUTE,rideId:Int?=null,config:Config?=null):Boolean{
        if(!allowed(c,channel)||expiry<=0)return false
        val b=base(c,channel,event.title,event.body,expiry).setAutoCancel(true)
        if(config!=null&&event.train!=null)NoticeLayout.apply(c,b,config,listOf(event.train),event.title)
        if(rideId!=null) b.action("駅に向かう",RideService.pending(c,rideId,"start"))
        if(channel==BOARD)b.setOnlyAlertOnce(true)
        manager(c).notify(id,b.build())
        AlertStore.history(c,event.title,event.body)
        return true
    }
    fun test(c:Context):Boolean{
        if(!allowed(c,TEST))return false
        val now=System.currentTimeMillis()
        val at=minute(now)
        val line=Line(org.json.JSONObject("""{"id":"JR-East.ChuoRapid","code":"JC","color":"#eb6001",
            "name":"中央線快速","stops":[["A","国立"],["B","西国分寺"],["C","国分寺"],["D","新宿"],["E","東京"]]}"""))
        val rows=listOf(
            Departure(at+3,at+5,null,"快速","東京","国立 → 西国分寺",false,true,now+MINUTE),
            Departure(at+10,at+10,null,"中央特快","東京","",false,true,now+MINUTE))
        val title="テスト通知・表示例"
        val body="通知を表示できました　"+clock(now)
        val b=base(c,TEST,title,body,MINUTE).setAutoCancel(true).setSubText(title)
        NoticeLayout.apply(c,b,Config(line,2,1),rows)
        manager(c).notify(50,b.build())
        AlertStore.history(c,title,body)
        return true
    }
}
