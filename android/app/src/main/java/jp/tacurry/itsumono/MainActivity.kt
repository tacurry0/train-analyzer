package jp.tacurry.itsumono

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import org.json.JSONObject
import org.json.JSONArray
import kotlin.concurrent.thread
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.*
import android.webkit.*
import android.widget.*

fun View.insetSystemBars() {
    setOnApplyWindowInsetsListener { view,ins ->
        if(Build.VERSION.SDK_INT>=30){
            val b=ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            view.setPadding(b.left,b.top,b.right,b.bottom)
        }else view.setPadding(ins.systemWindowInsetLeft,ins.systemWindowInsetTop,
            ins.systemWindowInsetRight,ins.systemWindowInsetBottom)
        ins
    }
}

class MainActivity : Activity() {
    private lateinit var web:WebView
    private var locationRequest:Pair<String,GeolocationPermissions.Callback>?=null
    private fun finishLocation(allowed:Boolean){
        val (origin,cb)=locationRequest?:return
        locationRequest=null
        cb.invoke(origin,allowed,false)
    }
    private fun wide(enabled:Boolean){
        if(Build.VERSION.SDK_INT>=30){
            window.insetsController?.apply {
                systemBarsBehavior=WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if(enabled)hide(WindowInsets.Type.systemBars()) else show(WindowInsets.Type.systemBars())
            }
        } else window.decorView.systemUiVisibility=if(enabled)
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY else if(lightSurface())
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
    }
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(state:Bundle?) {
        applyGuideTheme()
        super.onCreate(state)
        kotlin.concurrent.thread{RideJournal.prune(applicationContext)}
        Boards.migrate(this)
        AlertTimer.reschedule(this)
        CloudAlerts.sync(this)
        val root=FrameLayout(this).apply { insetSystemBars() }
        web=WebView(this).apply {
            setBackgroundColor(if(lightSurface())0xffffffff.toInt() else 0xff111923.toInt())
            settings.userAgentString=settings.userAgentString+" TrainAnalyzer/4.3.1"
            settings.javaScriptEnabled=true
            settings.domStorageEnabled=true
            settings.allowFileAccess=false
            settings.setGeolocationEnabled(true)
            webChromeClient=object:WebChromeClient(){
                override fun onGeolocationPermissionsShowPrompt(origin:String,callback:GeolocationPermissions.Callback){
                    if(origin.trimEnd('/')!=SITE||locationRequest!=null){
                        callback.invoke(origin,false,false)
                        return
                    }
                    locationRequest=origin to callback
                    val coarse=android.Manifest.permission.ACCESS_COARSE_LOCATION
                    if(checkSelfPermission(coarse)==android.content.pm.PackageManager.PERMISSION_GRANTED)finishLocation(true)
                    else requestPermissions(arrayOf(coarse),98)
                }
                override fun onGeolocationPermissionsHidePrompt(){locationRequest=null}
            }
            webViewClient=object:WebViewClient(){
                override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest):Boolean{
                    val u=r.url
                    if(!r.isForMainFrame || u.scheme!="https")return true
                    if(u.authority!="train-analyzer.tacurry.workers.dev"){
                        if(r.hasGesture())runCatching{startActivity(Intent(Intent.ACTION_VIEW,u))}
                        return true
                    }
                    if(v.url?.substringBefore("?")!="$SITE/route.html" && v.url?.substringBefore("?")!="$SITE/")return true
                    when(u.path){
                        "/android-board-widget","/android-board-alert"->{
                            if(!r.hasGesture())return true
                            v.evaluateJavascript("window.trainBoardSelection?.()"){json->
                                val profile=runCatching{
                                    require(json.length<150000)
                                    val o=org.json.JSONObject(json)
                                    val line=Line(o.getJSONObject("line"))
                                    val from=o.getInt("from")
                                    val dir=o.getInt("dir")
                                    require(line.id.matches(Regex("[A-Za-z0-9._-]{1,90}")))
                                    require(from in line.stops.indices && dir in listOf(-1,1) && from+dir in line.stops.indices)
                                    Profile(Config(line,from,dir)).encode()
                                }.getOrNull()
                                if(profile!=null&&!isFinishing&&!isDestroyed){
                                    val target=if(u.path=="/android-board-widget")WidgetActivity::class.java else AlertsActivity::class.java
                                    openTab(target,Intent(this@MainActivity,target).putExtra("boardProfile",profile))
                                }
                            }
                        }
                        "/android-notification-settings"->startActivity(Intent(this@MainActivity,AlertsActivity::class.java).putExtra("settings",true))
                        "/android-notifications","/android-plan","/android-ride","/android-widgets"->{
                            val target=if(u.path=="/android-widgets")WidgetActivity::class.java else AlertsActivity::class.java
                            openTab(target,Intent(this@MainActivity,target).putExtra("entry",u.path))
                        }
                        "/android-trip"->trip()
                        "/android-journeys"->if(r.hasGesture())RidePicker(this@MainActivity).archive()
                        "/android-choose"->if(r.hasGesture()){
                            val leg=u.getQueryParameter("leg")?.toIntOrNull()
                            RidePicker(this@MainActivity).active(leg)
                        }
                        "/android-live-choice"->if(r.hasGesture()){
                            val idx=u.getQueryParameter("index")?.toIntOrNull()
                            if(idx!=null&&u.getQueryParameter("session")==choiceSession.toString()){
                                val handler=onChoice
                                onChoice=null
                                handler?.invoke(idx)
                            }
                        }
                        "/android-pick"->if(r.hasGesture())pickFromBoard()
                        "/android-trip-action"->{
                            val command=u.getQueryParameter("action")
                            if(r.hasGesture()&&RideService.running&&command in setOf("transfer","next","undo","aboard","branch","stay"))
                                startService(Intent(this@MainActivity,RideService::class.java).setAction(command))
                        }
                        "/android-backup"->if(r.hasGesture())backup()
                        "/android-shortcut"->if(r.hasGesture())shortcut()
                        "/android-style"->style(u.getQueryParameter("theme"),u.getQueryParameter("scale"))
                        "/android-board-on"->wide(true)
                        "/android-board-off"->wide(false)
                        else->return false
                    }
                    return true
                }
                override fun onPageFinished(v:WebView,url:String){
                    if(!RideService.running&&RideJournal.active(this@MainActivity)!=null){
                        beginRide(Intent(this@MainActivity,RideService::class.java).setAction("resume"))
                    }
                    openRide(intent)
                    val initial=intent.getStringExtra("tab")
                    if(initial!=null){
                        intent.removeExtra("tab")
                        v.evaluateJavascript("window.trainTab?.("+JSONObject.quote(initial)+")",null)
                    }
                }
                override fun shouldInterceptRequest(v:WebView,r:WebResourceRequest):WebResourceResponse? {
                    val u=r.url
                    if(u.scheme!="https"||u.host!="train-analyzer.tacurry.workers.dev"||u.port!=-1||r.method!="GET")return null
                    if(u.path in setOf("/api/departures","/api/station")&&u.getQueryParameter("history")=="180"){
                        val id=u.getQueryParameter("line")?:return null
                        val from=u.getQueryParameter("from")?.toIntOrNull()?:return null
                        val to=u.getQueryParameter("to")?.toIntOrNull()
                        val dir=u.getQueryParameter("dir")?.toIntOrNull()
                        if(!id.matches(Regex("[A-Za-z0-9._-]{1,90}"))||from !in 0..999)return null
                        val pair=u.path=="/api/departures"
                        if(pair&&to==null||!pair&&dir!=1&&dir!= -1)return null
                        val key=id+"/"+from+"/"+(if(pair)to.toString() else "dir"+dir)
                        return runCatching{
                            val raw=RailApi.get(u.path!!.removePrefix("/api/")+"?"+u.encodedQuery)
                            val body=RideJournal.observe(applicationContext,key,JSONObject(raw))
                            WebResourceResponse("application/json","utf-8",body.toString().byteInputStream())
                        }.getOrNull()
                    }
                    val file=when(val p=u.path){"/"->"route.html";else->p?.removePrefix("/")?:return null}
                    if(!file.matches(Regex("[a-zA-Z0-9.-]+\\.(js|html|css|webmanifest|png)")))return null
                    val mime=when(file.substringAfterLast('.')){
                        "js"->"text/javascript";"css"->"text/css";"png"->"image/png"
                        "webmanifest"->"application/manifest+json";else->"text/html"
                    }
                    return runCatching {
                        val data=if(mime=="image/png")assets.open("$file.b64").use {
                            Base64.decode(it.readBytes(),Base64.DEFAULT).inputStream()
                        } else assets.open(file)
                        WebResourceResponse(mime,if(mime=="image/png")null else "utf-8",data)
                    }.getOrNull()
                }
            }
            val station=intent.getStringExtra("station")?.take(60)
            val dest=intent.getStringExtra("dest")?.take(60)
            loadUrl("$SITE/route.html?android=1"+if(station==null)"" else
                "&station="+android.net.Uri.encode(station)+(dest?.let{"&dest="+android.net.Uri.encode(it)}?:"")+
                "&via="+android.net.Uri.encode(intent.getStringExtra("via").orEmpty().take(80))+
                "&path="+android.net.Uri.encode(intent.getStringExtra("path").orEmpty().take(900)))
        }
        root.addView(web,-1,-1)
        setContentView(root)
        TrainWidgetProvider.refreshAll(this)
    }

    private var pendingRide:Intent?=null
    internal fun beginRide(i:Intent){
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
            pendingRide=i
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),97)
            return
        }
        if(!RailNotice.allowed(this,RailNotice.LIVE))return toast("設定から移動中の通知を許可してください")
        runCatching{startForegroundService(i)}.onFailure{toast("移動案内を開始できませんでした");return}
        if(i.hasExtra("train"))web.evaluateJavascript("window.trainPicked?.()",null)
        web.postDelayed({web.removeCallbacks(monitor);web.post(monitor)},300)
    }
    override fun onRequestPermissionsResult(code:Int,permissions:Array<out String>,results:IntArray){
        super.onRequestPermissionsResult(code,permissions,results)
        if(code==98)finishLocation(results.firstOrNull()==android.content.pm.PackageManager.PERMISSION_GRANTED)
        if(code==97){
            val task=pendingRide;pendingRide=null
            if(task!=null&&results.firstOrNull()==0)beginRide(task) else toast("案内には通知の許可が必要です")
        }
    }
    private var choiceSession=0
    private var onChoice:((Int)->Unit)?=null
    internal fun showChoices(data:JSONObject,choose:(Int)->Unit){
        val session=++choiceSession
        onChoice=choose
        data.put("session",session)
        web.evaluateJavascript("window.trainLivePicker?.("+data.toString()+")"){result->
            if(result!="true"&&session==choiceSession){onChoice=null;choose(-1)}
        }
    }
    private fun pickFromBoard(){
        web.evaluateJavascript("window.trainPickData?.()"){raw->
            if(isFinishing||isDestroyed)return@evaluateJavascript
            runCatching{
                val value=JSONObject(raw)
                val board=value.optJSONObject("board")
                val p=if(board!=null){
                    val l=Line(board.getJSONObject("line"))
                    val from=board.getInt("from")
                    val dir=board.getInt("dir")
                    require(l.id.matches(Regex("[A-Za-z0-9._-]{1,90}"))&&from in l.stops.indices&&dir in listOf(1,-1))
                    val leg=Config(l,from,dir)
                    AlertPlan(0,leg.boardTitle(),listOf(leg))
                }else{
                    RouteChoices.update(value.getJSONObject("route").toString())
                    require(RouteChoices.hasCurrent)
                    val route=RouteChoices.available.first()
                    AlertPlan(0,route.title,route.legs,transfer=RouteChoices.minimum,route=true,
                        morning=Morning(alt=route.alternate,deadline=route.deadline))
                }
                val pos=value.getInt("leg")
                val leg=p.legs[pos]
                val row=value.optJSONObject("train")
                val seed=row?.let{
                    val t=select(leg,listOf(it),System.currentTimeMillis(),0).firstOrNull()
                    val old=it.optInt("pastDelay",-1)
                    if(t!=null&&!t.delayKnown&&old in 0..240)t.copy(depart=t.time+old,arrival=t.arrival?.plus(old),estimated=true) else t
                }
                val saved=RideJournal.active(this)
                val active=saved?.let{AlertPlan.decode(it.optString("plan"))}
                val same=active!=null&&active.legs.map{it.section()}==p.legs.map{it.section()}
                val picker=RidePicker(this)
                val target=if(same)active!! else p
                val current=if(same)saved else null
                if(seed!=null&&value.optBoolean("direct")&&!seed.cancelled&&value.optLong("day")==rideDay(System.currentTimeMillis())){
                    picker.selectTrain(target,pos,current,seed,true)
                }else picker.pick(target,pos,value.getInt("clock"),current,seed,manualOnly=row==null)
            }.onFailure{toast("駅と経路を選んでください")}
        }
    }
    private var requestedKind:String?=null
    private fun openTab(target:Class<*>,launch:Intent){
        web.evaluateJavascript("window.trainNotificationRoutes?.()"){json->
            RouteChoices.update(json?:"")
            if(launch.getStringExtra("entry")=="/android-plan"){
                launch.putExtra("kind",requestedKind);requestedKind=null
            }
            if(!isFinishing&&!isDestroyed&&launch.component?.className==target.name)startActivityForResult(launch,92)
        }
    }
    private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_SHORT).show()
    private val monitor=object:Runnable{
        override fun run(){
            if(isDestroyed||isFinishing)return
            web.evaluateJavascript("window.trainRide?.("+(RideService.snapshot?.toString()?:"null")+")",null)
            web.postDelayed(this,2000)
        }
    }
    override fun onResume(){super.onResume();web.removeCallbacks(monitor);web.post(monitor)}
    override fun onPause(){web.removeCallbacks(monitor);super.onPause()}
    override fun onNewIntent(i:Intent){
        super.onNewIntent(i)
        openRide(i)
        i.getStringExtra("station")?.takeIf{!i.hasExtra("dest")}?.let{
            web.evaluateJavascript("window.openBoard?.("+JSONObject.quote(it.take(60))+")",null)
        }
    }
    private fun openRide(i:Intent){
        val action=i.getStringExtra("ridePanel")?:return
        i.removeExtra("ridePanel")
        if(action=="pick")RidePicker(this).active() else trip(action=="alarm")
    }
    private fun trip(alarmOnly:Boolean=false){
        val data=RideService.snapshot?:return
        val choices=linkedMapOf("前後の便" to "pick")
        if(data.has("branch")){
            choices[data.getString("branch")]="branch"
            choices["このまま乗る"]="stay"
        }
        if(!data.optBoolean("aboard")){choices["乗車した"]="aboard";if(data.optBoolean("next"))choices["次の便"]="next"}
        else{
            if(data.optBoolean("transfer")||data.optBoolean("confirm"))choices["乗り換えた"]="transfer"
            if(data.optBoolean("confirm"))choices["まだ乗っていない"]="next"
            else if(data.optBoolean("next"))choices["次の便"]="next"
        }
        if(data.optBoolean("undo"))choices["元に戻す"]="undo"
        if(data.has("changeAt"))choices[data.optString("changeAt")+"の最低乗換時間　"+data.optInt("minimum")+"分"]="buffer"
        val modes=listOf(0,1,2,5)
        val labels=arrayOf("オフ","1駅前","2駅前","5分前")
        if(data.optBoolean("target"))choices["降車アラーム　"+labels[modes.indexOf(data.optInt("alarm")).coerceAtLeast(0)]]="alarm"
        choices["案内を終了"]="end"
        fun send(command:String,alarm:Int=0){
            if(RideService.running)startService(Intent(this,RideService::class.java).setAction(command).putExtra("mode",alarm))
            web.postDelayed({web.removeCallbacks(monitor);web.post(monitor)},300)
        }
        if(alarmOnly){
            AlertDialog.Builder(this).setTitle("降車アラーム").setSingleChoiceItems(labels,modes.indexOf(data.optInt("alarm"))){dialog,i->
                send("alarm",modes[i]);dialog.dismiss()
            }.show()
            return
        }
        val panel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        panel.addView(TextView(this).apply{setPadding(50,24,40,24);textSize=17f;text=data.optString("details",data.optString("short"))})
        val dialog=AlertDialog.Builder(this).setTitle(data.optString("title")).setView(ScrollView(this).apply{addView(panel)}).setNegativeButton("閉じる",null).create()
        for((title,cmd) in choices)panel.addView(Button(this).apply{
            text=title
            setOnClickListener{
                dialog.dismiss()
                if(cmd=="alarm")AlertDialog.Builder(this@MainActivity).setTitle("降車アラーム").setItems(labels){_,i->send(cmd,modes[i])}.show()
                else if(cmd=="pick")RidePicker(this@MainActivity).active()
                else if(cmd=="buffer"){
                    val times=listOf(-1,0,2,3,4,5,6,7,8,10,12,15,20)
                    AlertDialog.Builder(this@MainActivity).setTitle(data.optString("changeAt")+"の最低乗換時間")
                        .setItems(times.map{if(it<0)"共通設定に戻す" else it.toString()+"分"}.toTypedArray()){_,i->send(cmd,times[i])}.show()
                }else send(cmd)
            }
        })
        dialog.show()
    }
    private fun shortcut(){
        web.evaluateJavascript("window.trainShortcut?.()"){raw->
            runCatching{
                val o=JSONObject(raw)
                val i=Intent(this,MainActivity::class.java).setAction(Intent.ACTION_VIEW)
                for(k in listOf("station","dest","via","path"))i.putExtra(k,o.optString(k).take(900))
                val manager=getSystemService(ShortcutManager::class.java)
                val info=ShortcutInfo.Builder(this,"board-"+java.util.UUID.randomUUID())
                    .setShortLabel(o.getString("title").take(35)).setIntent(i)
                    .setIcon(Icon.createWithResource(this,applicationInfo.icon)).build()
                check(manager.isRequestPinShortcutSupported&&manager.requestPinShortcut(info,null))
            }.onFailure{toast("ホーム画面に追加できませんでした")}
        }
    }
    private fun style(theme:String?,scale:String?){
        val n=scale?.toIntOrNull()?:100
        if(n in listOf(90,100,115,130)&&theme in listOf("light","dark","system")){
            getSharedPreferences("display",0).edit().putString("theme",theme).putInt("scale",n).apply()
            val light=lightSurface()
            val color=if(light)0xffffffff.toInt() else 0xff111923.toInt()
            web.setBackgroundColor(color)
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(color))
            window.statusBarColor=color
            window.navigationBarColor=color
            val flags=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            val view=window.decorView
            view.systemUiVisibility=if(light)view.systemUiVisibility or flags else view.systemUiVisibility and flags.inv()
        }
    }
    private fun backup(){
        AlertDialog.Builder(this).setTitle("設定のバックアップ")
            .setItems(arrayOf("ファイルに保存","ファイルから復元")){_,i->
                val target=Intent(if(i==0)Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                if(i==0)target.putExtra(Intent.EXTRA_TITLE,"Train-Analyzer.json")
                runCatching{startActivityForResult(target,93+i)}.onFailure{toast("ファイルを開けません")}
            }.show()
    }
    @Deprecated("Document picker")
    override fun onActivityResult(request:Int,result:Int,data:Intent?){
        super.onActivityResult(request,result,data)
        if(result!=RESULT_OK)return
        if(request==92){
            val tab=data?.getStringExtra("tab")?:return
            if(tab=="search")requestedKind=data.getStringExtra("kind")
            if(tab=="trip")trip() else web.evaluateJavascript("window.trainTab("+JSONObject.quote(tab)+")",null)
            return
        }
        val uri=data?.data?:return
        if(uri.scheme!="content")return
        if(request==93)web.evaluateJavascript("window.trainExport()"){raw->
            thread{
                val ok=runCatching{
                    val profiles=Boards.ids(this).toList().mapNotNull{Boards.profile(this,it)?.encode()}
                    val obj=JSONObject().put("format","TrainAnalyzer2").put("web",JSONObject(raw))
                        .put("widgets",JSONArray(profiles)).put("plans",JSONArray(AlertStore.all(this).map{it.encode()}))
                        .put("nativeRide",AlertStore.prefs(this).getBoolean("nativeRide",false))
                    val bytes=obj.toString().toByteArray()
                    require(bytes.size<=4_000_000)
                    checkNotNull(contentResolver.openOutputStream(uri,"wt")).use{it.write(bytes)}
                }.isSuccess
                runOnUiThread{toast(if(ok)"保存しました" else "保存できませんでした")}
            }
        }
        if(request==94)thread{
            runCatching{
                val text=checkNotNull(contentResolver.openInputStream(uri)).bufferedReader().use{
                    val block=CharArray(8192);val s=StringBuilder()
                    while(true){val count=it.read(block);if(count<0)break;s.append(block,0,count);require(s.length<=4_000_000)}
                    s.toString()
                }
                val bundle=JSONObject(text)
                require(bundle.getString("format")=="TrainAnalyzer2")
                val webData=bundle.getJSONObject("web")
                val profiles=bundle.getJSONArray("widgets").strings().map{requireNotNull(Profile.decode(it))}
                val plans=bundle.getJSONArray("plans").strings().map{requireNotNull(AlertPlan.decode(it))}
                require(profiles.size<=100&&plans.size<=100)
                plans.forEach{p->
                    require(p.legs.size in 1..6&&p.days.isNotEmpty()&&p.days.all{it in 1..7}&&p.time in 0..1439&&p.duration in 1..240)
                    require(p.morning.count in listOf(3,5,7)&&p.morning.sensitivity in 0..2&&p.morning.leave in 0..1439)
                }
                (plans.flatMap{it.legs+it.morning.alt}+profiles.flatMap{listOfNotNull(it.main,it.alt)}).forEach{c->
                    require(c.from in c.line.stops.indices&&c.dir in listOf(-1,1)&&c.limit in 1..3&&c.walk in 0..60&&c.mode in 0..2)
                    require(c.line.id.matches(Regex("[A-Za-z0-9._-]{1,90}"))&&(c.to==null||c.to in c.line.stops.indices))
                }
                runOnUiThread{
                    if(isFinishing||isDestroyed)return@runOnUiThread
                    AlertDialog.Builder(this).setTitle("設定を復元しますか？")
                        .setMessage("お気に入りと表示設定を置き換えます。通知はオフで追加し、ウィジェットは追加用の候補に保存します。")
                        .setNegativeButton("キャンセル",null).setPositiveButton("復元"){_,_->
                            web.evaluateJavascript("window.trainRestore(JSON.parse("+JSONObject.quote(webData.toString())+"))"){ok->
                                if(ok!="true"){toast("設定の形式を確認してください");return@evaluateJavascript}
                                plans.forEach{AlertStore.put(this,it.copy(id=AlertStore.newId(this),widget=0,enabled=false,pauseThrough=0))}
                                AlertStore.prefs(this).edit().putBoolean("nativeRide",bundle.optBoolean("nativeRide"))
                                    .putString("templates",bundle.getJSONArray("widgets").toString()).apply()
                                style(webData.optString("rail-v1-theme","light").trim('"'),webData.optString("rail-v1-scale","100").trim('"'))
                                web.reload();toast("設定を復元しました")
                            }
                        }.show()
                }
            }.onFailure{runOnUiThread{toast("バックアップを読み込めませんでした")}}
        }
    }
    @Deprecated("Web back navigation")
    override fun onBackPressed(){
        web.evaluateJavascript("window.trainBack?.()"){handled->
            if(handled!="true"){if(web.canGoBack())web.goBack() else finish()}
        }
    }
    override fun onDestroy(){
        finishLocation(false)
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
        super.onDestroy()
    }
}
