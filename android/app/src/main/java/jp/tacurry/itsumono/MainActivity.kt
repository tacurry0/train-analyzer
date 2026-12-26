package jp.tacurry.itsumono

import android.annotation.SuppressLint
import android.app.Activity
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
    private fun wide(enabled:Boolean){
        if(Build.VERSION.SDK_INT>=30){
            window.insetsController?.apply {
                systemBarsBehavior=WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if(enabled)hide(WindowInsets.Type.systemBars()) else show(WindowInsets.Type.systemBars())
            }
        } else window.decorView.systemUiVisibility=if(enabled)
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY else 0
    }
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        Boards.migrate(this)
        AlertTimer.reschedule(this)
        CloudAlerts.sync(this)
        val root=FrameLayout(this).apply { insetSystemBars() }
        web=WebView(this).apply {
            setBackgroundColor(0xff101620.toInt())
            settings.userAgentString=settings.userAgentString+" TrainAnalyzer/1.6"
            settings.javaScriptEnabled=true
            settings.domStorageEnabled=true
            settings.allowFileAccess=false
            webChromeClient=WebChromeClient()
            webViewClient=object:WebViewClient(){
                override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest):Boolean{
                    val u=r.url
                    if(!r.isForMainFrame || u.scheme!="https")return true
                    if(u.authority!="train-analyzer.tacurry.workers.dev"){
                        if(r.hasGesture())runCatching{startActivity(Intent(Intent.ACTION_VIEW,u))}
                        return true
                    }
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
                                    Profile(Config(line,from,dir),line.stops[from]+"駅").encode()
                                }.getOrNull()
                                if(profile!=null&&!isFinishing&&!isDestroyed){
                                    val target=if(u.path=="/android-board-widget")WidgetActivity::class.java else AlertsActivity::class.java
                                    startActivityForResult(Intent(this@MainActivity,target).putExtra("boardProfile",profile),92)
                                }
                            }
                        }
                        "/android-notifications"->{
                            v.evaluateJavascript("window.trainNotificationRoutes?.()"){json->
                                RouteChoices.update(json?:"")
                                if(!isFinishing&&!isDestroyed)startActivity(Intent(this@MainActivity,AlertsActivity::class.java))
                            }
                        }
                        "/android-widgets"-> startActivity(Intent(this@MainActivity,WidgetActivity::class.java))
                        "/android-board-on"->wide(true)
                        "/android-board-off"->wide(false)
                        else->return false
                    }
                    return true
                }
                override fun shouldInterceptRequest(v:WebView,r:WebResourceRequest):WebResourceResponse? {
                    val u=r.url
                    if(u.scheme!="https"||u.host!="train-analyzer.tacurry.workers.dev"||u.port!=-1||r.method!="GET")return null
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
                "&station="+android.net.Uri.encode(station)+(dest?.let{"&dest="+android.net.Uri.encode(it)}?:""))
        }
        root.addView(web,-1,-1)
        setContentView(root)
        TrainWidgetProvider.refreshAll(this)
    }

    @Deprecated("Web back navigation")
    override fun onBackPressed(){
        web.evaluateJavascript("window.trainBack?.()"){handled->
            if(handled!="true"){if(web.canGoBack())web.goBack() else finish()}
        }
    }
    override fun onDestroy(){
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
        super.onDestroy()
    }
}
