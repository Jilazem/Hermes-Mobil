package com.hermes.mobile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.webkit.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.hermes.mobile.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** The actual 9150 web application. No JavaScript-to-native device bridge or injected credentials. */
@android.annotation.SuppressLint("SetTextI18n", "SetJavaScriptEnabled")
class HermesWebAppActivity:ComponentActivity() {
    companion object {
        private const val SESSION_ID="hermes-web-session-id"
        fun intent(context:android.content.Context,sessionId:String?=null)=Intent(context,HermesWebAppActivity::class.java).apply{
            if(context !is android.app.Activity)addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if(sessionId!=null)putExtra(SESSION_ID,sessionId)
        }
    }
    private lateinit var web:WebView
    private lateinit var status:TextView
    private lateinit var title:TextView
    private lateinit var toolbar:LinearLayout
    private lateinit var progress:ProgressBar
    private val appearancePrefs by lazy{getSharedPreferences("hermes-web-appearance",MODE_PRIVATE)}
    private var appearance=HermesWebAppearance.HERMES
    private var compact=true
    private var toolbarExpanded=false
    /** Tam ekran: durum ve gezinme çubukları gizli; kenardan kaydırınca geçici görünür. */
    private var fullscreen=false
    private var connectionKey="connection-default"
    private var pendingResume:String?=null
    private var pageProblem:String?=null
    private var entries=emptyList<String>()
    private val triedOrigins=mutableSetOf<String>()
    private var chooser:ValueCallback<Array<Uri>>?=null
    private var permission:PermissionRequest?=null
    private var fullScreen:android.view.View?=null
    private var fullScreenCallback:WebChromeClient.CustomViewCallback?=null
    private data class Download(val url:String,val cookie:String?,val filename:String,val mime:String)
    private var download:Download?=null
    private val upload=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){result->
        chooser?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode,result.data));chooser=null
    }
    private val media=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        finishMediaPermission()
    }
    private val save=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){result->
        val item=download;download=null
        val uri=result.data?.data
        if(result.resultCode==RESULT_OK && uri!=null && item!=null) lifecycleScope.launch {
            status.text="Dosya indiriliyor…"
            val ok=withContext(Dispatchers.IO){runCatching {
                check(webAllows(item.url,entries))
                val request=Request.Builder().url(item.url).apply{item.cookie?.let{header("Cookie",it)}}.build()
                // Redirects never carry a session cookie to another origin.
                val client=com.hermes.mobile.data.SharedHttp.client.newBuilder().followRedirects(false).followSslRedirects(false).build()
                client.newCall(request).execute().use{response->
                    check(response.isSuccessful){"İndirme doğrulanamadı"}
                    requireNotNull(response.body).byteStream().use{input->
                        requireNotNull(contentResolver.openOutputStream(uri)).use{output->
                            val buffer=ByteArray(65536);var total=0L
                            while(true){val count=input.read(buffer);if(count<0)break;total+=count;check(total<=256L*1024*1024){"Dosya sınırı aşıldı"};output.write(buffer,0,count)}
                        }
                    }
                }
            }.isSuccess}
            status.text=if(ok)"Dosya kaydedildi." else "Dosya indirilemedi. Tarayıcıda açarak yeniden deneyebilirsin."
        }
    }
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val profile=ServerProfileStore(this).active()
        entries=profile?.let(::webCandidates).orEmpty()
        if(profile!=null)connectionKey="connection-"+dashboardWorkspaceScope(profile)
        appearance=HermesWebAppearance.fromStored(appearancePrefs.getString("style",null))
        compact=appearancePrefs.getBoolean("compact",true)
        toolbarExpanded=appearancePrefs.getBoolean("toolbar-expanded",false)
        fullscreen=appearancePrefs.getBoolean("fullscreen",false)
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(Color.parseColor(appearance.background))}
        ViewCompat.setOnApplyWindowInsetsListener(root){view,insets->val bars=insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout());val ime=insets.getInsets(WindowInsetsCompat.Type.ime());view.setPadding(bars.left,bars.top,bars.right,maxOf(bars.bottom,ime.bottom));insets}
        toolbar=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(dp(4),0,dp(4),0)}
        toolbar.addView(icon("‹","Geri"){back()})
        val heading=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(4),0,dp(4),0)}
        title=TextView(this).apply{text="Hermes";textSize=17f;setTypeface(null,Typeface.BOLD)}
        status=TextView(this).apply{textSize=11f;maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END;text="Web çalışma alanı";accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
        heading.addView(title);heading.addView(status)
        toolbar.addView(heading,LinearLayout.LayoutParams(0,-1,1f))
        toolbar.addView(icon("◈","Görünüm seç"){chooseAppearance()})
        toolbar.addView(icon("⋮","Diğer seçenekler"){showMenu()})
        root.addView(toolbar,LinearLayout.LayoutParams(-1,dp(56)))
        progress=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{max=100;visibility=View.GONE}
        root.addView(progress,LinearLayout.LayoutParams(-1,dp(2)))
        web=WebView(this)
        web.importantForAutofill=android.view.View.IMPORTANT_FOR_AUTOFILL_YES
        root.addView(web,LinearLayout.LayoutParams(-1,0,1f));setContentView(root)
        updateChrome()
        updateToolbarVisibility()
        web.settings.apply{
            javaScriptEnabled=true;domStorageEnabled=true;useWideViewPort=true;loadWithOverviewMode=true
            allowFileAccess=false;allowContentAccess=false;mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture=true;setSupportMultipleWindows(false)
        }
        installPanelGestures()
        CookieManager.getInstance().setAcceptThirdPartyCookies(web,false)
        // Web sign-in belongs to this explicit server/account context. Never lend a native refresh token.
        if(profile!=null) {
            val prefs=getSharedPreferences("web-origin-owner",MODE_PRIVATE)
            val scope=dashboardWorkspaceScope(profile)
            entries.forEach{entry->
                val origin=webOrigin(entry) ?: return@forEach
                val previous=prefs.getString(origin,null)
                if(previous!=null && previous!=scope){
                    CookieManager.getInstance().getCookie(entry).orEmpty().split(';').forEach{cookie->
                        val name=cookie.substringBefore('=').trim()
                        if(name.isNotBlank())CookieManager.getInstance().setCookie(entry,"$name=; Max-Age=0; Path=/"+if(entry.startsWith("https:"))"; Secure" else "")
                    }
                }
                prefs.edit().putString(origin,scope).apply()
            }
        }
        web.webViewClient=object:WebViewClient(){
            override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse? {
                if(request.isForMainFrame && !navigationAllowed(request.url.toString()))
                    return WebResourceResponse("text/plain","UTF-8",403,"Forbidden",emptyMap(),java.io.ByteArrayInputStream("Bu adresi tarayıcıda açın.".toByteArray()))
                return null
            }
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean {
                val url=request.url.toString()
                if(!request.isForMainFrame)return !navigationAllowed(url)
                when(webNavigation(url,entries,signInActive())){
                    WebNav.WORKSPACE->{signInUntil=0L;lastWorkspaceOrigin=webOrigin(url);return false}
                    WebNav.SIGN_IN_START->{signInUntil=System.currentTimeMillis()+WEB_SIGN_IN_WINDOW_MS;return false}
                    WebNav.SIGN_IN_STEP->return false
                    WebNav.SIGN_IN_REFUSED->{view.post{googleSignInRefused()};return true}
                    WebNav.EXTERNAL->{if(request.hasGesture())external(url);return true}
                }
            }
            override fun onPageStarted(view:WebView,url:String,favicon:android.graphics.Bitmap?){pageProblem=null;progress.visibility=View.VISIBLE;status.text="Bağlanıyor…";updateToolbarVisibility()}
            override fun onPageFinished(view:WebView,url:String){
                CookieManager.getInstance().flush()
                val resume=pendingResume;val current=Uri.parse(url)
                // A normal password login lands at / and can drop the session hash.
                if(resume!=null && current.path in listOf("","/") && current.query==null && webOrigin(url)==webOrigin(resume)){
                    pendingResume=null
                    if(webSessionFragment(url)!=webSessionFragment(resume)){web.loadUrl(resume);return}
                }
                rememberWebPage(url);applyAppearance();updateToolbarVisibility()
                status.text=pageProblem ?: if(current.path=="/login")"Giriş gerekli" else "${if(current.host?.let(::isPrivateHost)==true)"Yerel" else "Uzak"} · ${appearance.label.substringBefore(" ·")}"
            }
            override fun onReceivedHttpError(view:WebView,request:WebResourceRequest,response:WebResourceResponse){
                val failure=webHttpFailure(response.statusCode,request.url.toString(),request.isForMainFrame,entries) ?: return
                view.post{
                    if(isFinishing || isDestroyed || pageProblem!=null || webOrigin(view.url.orEmpty())!=webOrigin(request.url.toString()))return@post
                    showWebError(failure)
                    val rows=mutableListOf<SheetRow>()
                    entries.firstOrNull{Uri.parse(it).host?.let(::isPrivateHost)==true && webOrigin(it)!=webOrigin(view.url.orEmpty())}?.let{local->
                        rows+=SheetRow("Yerel bağlantıya dön","Aynı sohbeti yerel ağdan aç"){switchConnection(local)}
                    }
                    rows+=SheetRow("Bağlantı seç","Sunucu adreslerini kontrol et"){chooseConnection()}
                    rows+=SheetRow("Yeniden dene"){web.reload()}
                    sheet("Web bağlantısı açılamadı",listOf(SheetRow("HTTP ${response.statusCode}",failure){})+rows)
                }
            }
            override fun doUpdateVisitedHistory(view:WebView,url:String,isReload:Boolean){super.doUpdateVisitedHistory(view,url,isReload);rememberWebPage(url)}
            override fun onReceivedError(view:WebView,request:WebResourceRequest,error:WebResourceError){
                if(!request.isForMainFrame)return
                if(!tryFallbackOrigin(request.url.toString()))showWebError("Web arayüzüne ulaşılamadı. Yenile veya diğer bağlantıyı dene.")
            }
            override fun onReceivedSslError(view:WebView,handler:SslErrorHandler,error:android.net.http.SslError){handler.cancel();if(!tryFallbackOrigin(error.url))showWebError("Sunucunun güvenli bağlantısı doğrulanamadı.")}
        }
        web.webChromeClient=object:WebChromeClient(){
            override fun onProgressChanged(view:WebView,value:Int){progress.progress=value;progress.visibility=if(value<100)View.VISIBLE else View.GONE}
            override fun onShowCustomView(view:android.view.View,callback:CustomViewCallback){
                if(fullScreen!=null){callback.onCustomViewHidden();return}
                fullScreen=view;fullScreenCallback=callback
                (window.decorView as android.view.ViewGroup).addView(view,android.view.ViewGroup.LayoutParams(-1,-1))
            }
            override fun onHideCustomView(){exitFullScreen()}
            override fun onShowFileChooser(view:WebView,callback:ValueCallback<Array<Uri>>,params:FileChooserParams):Boolean {
                if(!webAllows(view.url.orEmpty(),entries))return false
                chooser?.onReceiveValue(null);chooser=callback
                return try{upload.launch(params.createIntent());true}catch(_:Exception){chooser?.onReceiveValue(null);chooser=null;false}
            }
            override fun onPermissionRequest(request:PermissionRequest){runOnUiThread{
                if(!webAllows(request.origin.toString(),entries)){request.deny();return@runOnUiThread}
                permission?.deny();permission=request
                android.app.AlertDialog.Builder(this@HermesWebAppActivity).setTitle("Hermes Web medya izni")
                    .setMessage("Bu sunucunun istediği mikrofon/kamera erişimine izin verilsin mi?")
                    .setPositiveButton("İzin ver"){_,_->
                        val required=request.resources.mapNotNull{when(it){PermissionRequest.RESOURCE_AUDIO_CAPTURE->Manifest.permission.RECORD_AUDIO;PermissionRequest.RESOURCE_VIDEO_CAPTURE->Manifest.permission.CAMERA;else->null}}.distinct()
                        if(required.isEmpty()){request.deny();permission=null}else media.launch(required.toTypedArray())
                    }.setNegativeButton("İptal"){_,_->request.deny();permission=null}.setOnCancelListener{request.deny();permission=null}.show()
            }}
            override fun onPermissionRequestCanceled(request:PermissionRequest){if(permission===request)permission=null}
        }
        web.setDownloadListener{url,_,disposition,mime,_->
            if(!webAllows(url,entries)){status.text="Bu indirmeyi tarayıcıda açabilirsin.";return@setDownloadListener}
            val filename=URLUtil.guessFileName(url,disposition,mime).substringAfterLast('/').substringAfterLast('\\').take(128)
            download=Download(url,CookieManager.getInstance().getCookie(url),filename,mime ?: "application/octet-stream")
            save.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type=mime ?: "application/octet-stream";putExtra(Intent.EXTRA_TITLE,filename)})
        }
        onBackPressedDispatcher.addCallback(this,object:OnBackPressedCallback(true){override fun handleOnBackPressed(){back()}})
        if(entries.isEmpty())showWebError("Geçerli Hermes Web adresi yok. Sunucu profilini kontrol et.")
        else if(savedInstanceState==null || web.restoreState(savedInstanceState)==null){
            val preferred=appearancePrefs.getString(connectionKey,null)
            val entry=entries.firstOrNull{webOrigin(it)==preferred} ?: entries.first()
            val previous=appearancePrefs.getString("page-$connectionKey",null)?.takeIf{webAllows(it,entries)}
            loadWorkspacePage(webSessionTarget(entry,intent.getStringExtra(SESSION_ID)) ?: webConnectionTarget(previous,entry))
        }
    }
    private fun dp(value:Int)=(value*resources.displayMetrics.density).toInt()
    private fun updateToolbarVisibility(){toolbar.visibility=if(toolbarExpanded || pageProblem!=null || (::web.isInitialized && Uri.parse(web.url.orEmpty()).path=="/login"))View.VISIBLE else View.GONE}
    private fun showWebError(message:String){pageProblem=message;status.text=message;toolbar.visibility=View.VISIBLE;Toast.makeText(this,message,Toast.LENGTH_LONG).show()}
    private fun icon(symbol:String,label:String,action:(View)->Unit)=TextView(this).apply{
        text=symbol;textSize=26f;gravity=Gravity.CENTER;contentDescription=label
        isClickable=true;isFocusable=true;setTextColor(Color.parseColor(appearance.text))
        val attrs=obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless));background=attrs.getDrawable(0);attrs.recycle()
        layoutParams=LinearLayout.LayoutParams(dp(48),dp(48));setOnClickListener{action(it)}
    }
    @Suppress("DEPRECATION")
    private fun updateChrome(){
        (toolbar.parent as? View)?.setBackgroundColor(Color.parseColor(appearance.background))
        toolbar.setBackgroundColor(Color.parseColor(appearance.background))
        title.setTextColor(Color.parseColor(appearance.text));status.setTextColor(Color.parseColor(appearance.text))
        for(i in 0 until toolbar.childCount)(toolbar.getChildAt(i) as? TextView)?.setTextColor(Color.parseColor(appearance.accent))
        progress.progressTintList=android.content.res.ColorStateList.valueOf(Color.parseColor(appearance.accent))
        window.statusBarColor=Color.parseColor(appearance.background);window.navigationBarColor=Color.parseColor(appearance.background)
        if(android.os.Build.VERSION.SDK_INT>=29)window.isNavigationBarContrastEnforced=false
        androidx.core.view.WindowInsetsControllerCompat(window,window.decorView).apply{
            isAppearanceLightStatusBars=false;isAppearanceLightNavigationBars=false
            systemBarsBehavior=androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if(fullscreen)hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
    }
    private fun chooseAppearance(){
        val descriptions=listOf("Mürekkep zemin · lavanta vurgu","Koyu yeşil · sade sohbet","Koyu kakao · kehribar vurgu","Derin siyah · serin mavi")
        sheet("Sana göre Hermes",HermesWebAppearance.mobileChoices.mapIndexed{index,value->
            SheetRow(value.label,descriptions[index],value==appearance,value.accent){
                appearance=value;appearancePrefs.edit().putString("style",appearance.name).apply()
                updateChrome();applyAppearance();status.text=appearance.label
            }
        })
    }
    private fun showMenu(fromEdge:Boolean=false){
        val rows=mutableListOf(
            SheetRow("Sohbetler ve botlar","Soldan çekerek de açabilirsin"){panelAction(WebPanelSwipe.OPEN_LEFT)},
            SheetRow("Görünüm","Renkler ve okuma stili"){chooseAppearance()},
            SheetRow("Sunucu ayarları"){clickWebControl("Open settings")},
            SheetRow("Yenile"){triedOrigins.clear();web.reload()},
            SheetRow("Tarayıcıda aç"){external(web.url ?: entries.firstOrNull().orEmpty())}
        )
        rows.add(0,SheetRow(if(fullscreen)"Tam ekrandan çık" else "Tam ekran",if(fullscreen)"Durum ve gezinme çubuklarını geri getir" else "Çubuklar gizlenir · menü için sağ kenardan kaydır",fullscreen){
            fullscreen=!fullscreen;appearancePrefs.edit().putBoolean("fullscreen",fullscreen).apply()
            if(fullscreen && toolbarExpanded){toolbarExpanded=false;appearancePrefs.edit().putBoolean("toolbar-expanded",false).apply()}
            updateChrome();updateToolbarVisibility()
        })
        if(!fromEdge)rows.add(2,SheetRow("Hızlı panel","Sağdan çekerek de açabilirsin"){showMenu(fromEdge=true)})
        rows+=SheetRow(if(toolbarExpanded)"Üst çubuğu gizle" else "Üst çubuğu göster","Sohbet için daha geniş alan"){
            toolbarExpanded=!toolbarExpanded;appearancePrefs.edit().putBoolean("toolbar-expanded",toolbarExpanded).apply();updateToolbarVisibility()
        }
        if(entries.distinctBy{webOrigin(it)}.size>1)rows+=SheetRow("Bağlantı seç","Yerel ağ veya uzak HTTPS"){chooseConnection()}
        rows+=SheetRow("Sade web kontrolleri",if(compact)"Açık · masaüstü araçları gizli" else "Kapalı · tüm araçlar görünür",compact){compact=!compact;appearancePrefs.edit().putBoolean("compact",compact).apply();updateChrome();applyAppearance()}
        rows+=SheetRow("Hermes Mobil'e dön","Telefon, makrolar ve diğer bölümler"){finish()}
        sheet(if(fromEdge)"Hermes kısayolları" else "Hermes seçenekleri",rows,fromEdge)
    }
    /** Until when an in-progress Nous sign-in may visit its identity providers (see [webNavigation]). */
    @Volatile private var signInUntil=0L
    /** The Hermes origin the page was last on before a sign-in left it. */
    @Volatile private var lastWorkspaceOrigin:String?=null
    private fun signInActive()=System.currentTimeMillis()<signInUntil
    private fun navigationAllowed(url:String)=when(webNavigation(url,entries,signInActive())){
        WebNav.WORKSPACE,WebNav.SIGN_IN_START,WebNav.SIGN_IN_STEP->true
        else->false
    }
    private fun googleSignInRefused(){
        if(isFinishing || isDestroyed)return
        status.text="Google girişi uygulama içinde açılmıyor"
        val rows=mutableListOf(
            SheetRow("Başka yöntem seç","E-posta kodu, Microsoft, GitHub veya ChatGPT ile devam et"){},
        )
        // The Hermes origin this sign-in started from (LAN or remote), else the first entry.
        // Cookie sessions may only write from webapp.public_url, so Chrome gets the HTTPS address
        // the sign-in started from; the LAN address would load but refuse every write (403).
        val home=entries.firstOrNull{webOrigin(it)==lastWorkspaceOrigin && it.startsWith("https://")}
            ?: entries.firstOrNull{it.startsWith("https://")} ?: entries.firstOrNull()
        home?.let{entry->
            rows+=SheetRow("Chrome'da Google ile aç","Hermes Web Chrome'da açılır; Google girişi orada çalışır ve 30 gün kalır"){signInUntil=0L;external(entry)}
            rows+=SheetRow("Kullanıcı adı ve şifre","Hermes giriş sayfasına dön"){signInUntil=0L;web.loadUrl(entry)}
        }
        sheet("Google gömülü tarayıcıda girişe izin vermiyor",rows)
    }
    private fun rememberWebPage(url:String){
        if(!webAllows(url,entries) || webSessionFragment(url)==null)return
        if(pendingResume!=null && webSessionFragment(url)!=webSessionFragment(pendingResume!!))return
        val entry=entries.firstOrNull{webOrigin(it)==webOrigin(url)} ?: return
        appearancePrefs.edit().putString(connectionKey,webOrigin(entry)).putString("page-$connectionKey",webConnectionTarget(url,entry)).apply()
    }
    private fun loadWorkspacePage(url:String){webOrigin(url)?.let{triedOrigins+=it};pendingResume=url.takeIf{webSessionFragment(it)?.startsWith("/local-")==true};web.loadUrl(url)}
    private fun tryFallbackOrigin(failedUrl:String?):Boolean {
        failedUrl?.let(::webOrigin)?.let{triedOrigins+=it}
        val nextEntry=entries.firstOrNull{val o=webOrigin(it);o!=null && o !in triedOrigins} ?: return false
        val nextOrigin=webOrigin(nextEntry) ?: return false
        triedOrigins+=nextOrigin
        appearancePrefs.edit().putString(connectionKey,nextOrigin).apply()
        pageProblem=null
        status.text="Diğer bağlantıya geçiliyor…"
        loadWorkspacePage(webConnectionTarget(web.url,nextEntry))
        return true
    }
    private fun chooseConnection(){
        sheet("Hermes bağlantısı",entries.distinctBy{webOrigin(it)}.map{entry->
            val u=Uri.parse(entry);val local=u.host?.let(::isPrivateHost)==true
            SheetRow(if(local)"Yerel bağlantı" else "Uzak bağlantı","${u.host.orEmpty()} · ${if(u.scheme=="https")"HTTPS" else "yerel ağ"}",webOrigin(web.url.orEmpty())==webOrigin(entry)){
                switchConnection(entry)
            }
        })
    }
    private fun switchConnection(entry:String){
        if(!webAllows(entry,entries) || webOrigin(web.url.orEmpty())==webOrigin(entry))return
        val change={triedOrigins.clear();appearancePrefs.edit().putString(connectionKey,webOrigin(entry)).apply();loadWorkspacePage(webConnectionTarget(web.url,entry))}
        web.evaluateJavascript("!!document.querySelector('[data-slot=\"composer-rich-input\"]')?.textContent.trim()"){hasDraft->
            if(isFinishing || isDestroyed)return@evaluateJavascript
            if(hasDraft=="true")sheet("Gönderilmemiş taslak var",listOf(SheetRow("Sayfada kal","Taslağı düzenlemeye devam et"){},SheetRow("Bağlantıyı değiştir","Bu sayfadaki taslak kaybolabilir"){change()}))else change()
        }
    }
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun installPanelGestures(){
        val gesture=HermesWebSwipe(dp(24).toFloat(),dp(72).toFloat())
        var claimed=false;var leftOpen=false;var rightOpen=false;var generation=0
        web.setOnTouchListener{view,event->
            if(event.pointerCount>1){gesture.cancel();return@setOnTouchListener false}
            when(event.actionMasked){
                android.view.MotionEvent.ACTION_DOWN->{
                    gesture.start(event.x,event.y);claimed=false;leftOpen=false;rightOpen=false;val current=++generation
                    if(webAllows(web.url.orEmpty(),entries))web.evaluateJavascript("(()=>({left:!!document.querySelector('button[aria-label^=\"Hide sidebar\"]'),right:!!document.querySelector('button[aria-label^=\"Hide right sidebar\"]')}))()"){value->
                        if(generation==current)runCatching{val state=org.json.JSONObject(value);leftOpen=state.optBoolean("left");rightOpen=state.optBoolean("right")}
                    }
                }
                android.view.MotionEvent.ACTION_MOVE->{
                    if(!claimed){
                        val action=gesture.move(event.x,event.y,view.width.toFloat(),leftOpen,rightOpen)
                        if(action!=null){
                            claimed=true
                            android.view.MotionEvent.obtain(event).apply{this.action=android.view.MotionEvent.ACTION_CANCEL;view.onTouchEvent(this);recycle()}
                            panelAction(action)
                        }
                    }
                }
                android.view.MotionEvent.ACTION_UP,android.view.MotionEvent.ACTION_CANCEL->{gesture.cancel();val handled=claimed;claimed=false;return@setOnTouchListener handled}
            }
            claimed
        }
    }
    private fun clickWebControl(labelPrefix:String,shortcutFallback:Boolean=false){
        if(!webAllows(web.url.orEmpty(),entries))return
        val label=org.json.JSONObject.quote(labelPrefix)
        // On a phone-width page the web app draws its mobile sidebar and the titlebar
        // "Show sidebar" button does not exist; its own view.toggleSidebar shortcut (Ctrl+B)
        // opens/closes the session sidebar in every layout, so use it when the button is absent.
        val fallback=if(shortcutFallback)"const t=document.activeElement&&document.activeElement!==document.body?document.activeElement:document;for(const type of ['keydown','keyup'])t.dispatchEvent(new KeyboardEvent(type,{key:'b',code:'KeyB',keyCode:66,which:66,ctrlKey:true,bubbles:true,cancelable:true}));return 'shortcut'" else "return false"
        web.evaluateJavascript("(()=>{const b=[...document.querySelectorAll('button[aria-label]')].find(e=>e.getAttribute('aria-label').startsWith($label));if(b){b.click();return true}$fallback})()"){result->
            if(result!="true" && result!="\"shortcut\"")Toast.makeText(this,"Bu ekranda ilgili panel bulunamadı.",Toast.LENGTH_SHORT).show()
        }
    }
    private fun panelAction(action:WebPanelSwipe){
        if(action==WebPanelSwipe.OPEN_RIGHT){showMenu(fromEdge=true);return}
        clickWebControl(when(action){WebPanelSwipe.OPEN_LEFT->"Show sidebar";WebPanelSwipe.CLOSE_LEFT->"Hide sidebar";else->"Hide right sidebar"},
            shortcutFallback=action==WebPanelSwipe.OPEN_LEFT||action==WebPanelSwipe.CLOSE_LEFT)
    }
    private data class SheetRow(val label:String,val detail:String="",val selected:Boolean=false,val color:String?=null,val action:()->Unit)
    private fun sheet(heading:String,rows:List<SheetRow>,side:Boolean=false){
        val dialog=android.app.Dialog(this)
        val panel=object:LinearLayout(this){
            private var startX=0f;private var startY=0f
            override fun dispatchTouchEvent(event:android.view.MotionEvent):Boolean {
                if(side && event.pointerCount==1)when(event.actionMasked){
                    android.view.MotionEvent.ACTION_DOWN->{startX=event.x;startY=event.y}
                    android.view.MotionEvent.ACTION_MOVE->{val dx=event.x-startX;val dy=event.y-startY;if(dx>dp(72) && kotlin.math.abs(dy)<dx*.5f){dialog.dismiss();return true}}
                }
                return super.dispatchTouchEvent(event)
            }
        }.apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(20),dp(16),dp(16))
            background=GradientDrawable().apply{setColor(Color.parseColor(appearance.surface));cornerRadius=dp(24).toFloat()}
        }
        panel.addView(TextView(this).apply{text=heading;textSize=20f;setTypeface(null,Typeface.BOLD);setTextColor(Color.parseColor(appearance.text));setPadding(dp(8),0,dp(8),dp(16))})
        val list=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        rows.forEach{item->
            val row=LinearLayout(this).apply{
                gravity=Gravity.CENTER_VERTICAL;minimumHeight=dp(if(item.detail.isBlank())48 else 64);setPadding(dp(12),dp(8),dp(12),dp(8))
                isClickable=true;isFocusable=true;isSelected=item.selected
                background=GradientDrawable().apply{setColor(Color.parseColor(appearance.background));cornerRadius=dp(14).toFloat();if(item.selected)setStroke(dp(1),Color.parseColor(appearance.accent))}
                contentDescription=item.label+if(item.selected)" · seçili" else ""
                setOnClickListener{dialog.dismiss();item.action()}
            }
            if(item.color!=null)row.addView(View(this).apply{background=GradientDrawable().apply{shape=GradientDrawable.OVAL;setColor(Color.parseColor(item.color))}},LinearLayout.LayoutParams(dp(18),dp(18)).apply{marginEnd=dp(12)})
            val labels=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
            labels.addView(TextView(this).apply{text=item.label;textSize=15f;setTypeface(null,Typeface.BOLD);setTextColor(Color.parseColor(appearance.text))})
            if(item.detail.isNotBlank())labels.addView(TextView(this).apply{text=item.detail;textSize=12f;setTextColor(Color.parseColor(appearance.text));alpha=.78f;setPadding(0,dp(3),0,0)})
            row.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
            if(item.selected)row.addView(TextView(this).apply{text="✓";textSize=18f;setTextColor(Color.parseColor(appearance.accent))})
            list.addView(row,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
        }
        // Keep actions reachable on small screens and while using large system text.
        panel.addView(ScrollView(this).apply{addView(list);isFillViewport=false},LinearLayout.LayoutParams(-1,0,1f))
        panel.addView(TextView(this).apply{text="Kapat";textSize=14f;gravity=Gravity.CENTER;minHeight=dp(48);setTextColor(Color.parseColor(appearance.accent));isClickable=true;isFocusable=true;setOnClickListener{dialog.dismiss()}})
        dialog.setContentView(panel);dialog.setCanceledOnTouchOutside(true)
        dialog.window?.apply{setBackgroundDrawableResource(android.R.color.transparent);setGravity(if(side)Gravity.END or Gravity.CENTER_VERTICAL else Gravity.BOTTOM);setDimAmount(.45f);addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)}
        dialog.show()
        val desiredHeight=rows.fold(132){height,item->height+if(item.detail.isBlank())54 else 70}
        dialog.window?.apply{setLayout(if(side)minOf(dp(360),(resources.displayMetrics.widthPixels*.88f).toInt()) else resources.displayMetrics.widthPixels-dp(24),minOf(dp(desiredHeight),(resources.displayMetrics.heightPixels*.82f).toInt()));attributes=attributes.apply{if(side)x=dp(8)else y=dp(12)}}
    }
    private fun applyAppearance(){
        if(!webAllows(web.url.orEmpty(),entries))return
        // Only static local CSS and a local-only tagging script. Nothing is read out of the page; no native JS bridge.
        val css=org.json.JSONObject.quote(appearance.stylesheet(compact))
        web.evaluateJavascript("(()=>{let s=document.getElementById('hermes-mobile-appearance');if(!s){s=document.createElement('style');s.id='hermes-mobile-appearance';document.head.appendChild(s)}s.textContent=$css;})()",null)
        web.evaluateJavascript(com.hermes.mobile.data.HermesWebAppearance.loopTagScript,null)
    }
    private fun finishMediaPermission(){
        val request=permission ?: return;permission=null
        if(!webAllows(request.origin.toString(),entries)){request.deny();return}
        val granted=request.resources.filter{resource->val native=when(resource){PermissionRequest.RESOURCE_AUDIO_CAPTURE->Manifest.permission.RECORD_AUDIO;PermissionRequest.RESOURCE_VIDEO_CAPTURE->Manifest.permission.CAMERA;else->null};native!=null && ContextCompat.checkSelfPermission(this,native)==PackageManager.PERMISSION_GRANTED}
        if(granted.isEmpty())request.deny()else request.grant(granted.toTypedArray())
    }
    private fun external(url:String){if(url.startsWith("https://") || (url.startsWith("http://") && webOrigin(url)!=null))runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))} }
    private fun exitFullScreen(){val view=fullScreen;val callback=fullScreenCallback;fullScreen=null;fullScreenCallback=null;if(view!=null)(view.parent as? android.view.ViewGroup)?.removeView(view);callback?.onCustomViewHidden()}
    private fun navigateBack(){
        val history=web.copyBackForwardList()
        val previous=history.getItemAtIndex(history.currentIndex-1)?.url
        if(web.canGoBack() && webCanReturnTo(previous,web.url,entries))web.goBack()else finish()
    }
    private fun back(){
        if(fullScreen!=null){exitFullScreen();return}
        // A failed workspace cannot own native navigation through a global Escape handler.
        if(pageProblem!=null){finish();return}
        if(!webAllows(web.url.orEmpty(),entries)){if(web.canGoBack())web.goBack()else finish();return}
        var settled=false
        val escape=Runnable{if(!settled && !isFinishing && !isDestroyed){settled=true;navigateBack()}}
        web.postDelayed(escape,700)
        web.evaluateJavascript("(()=>{const visible=e=>e.getClientRects().length>0&&getComputedStyle(e).visibility!=='hidden';const b=[...document.querySelectorAll('button[aria-label^=\"Hide sidebar\"],button[aria-label^=\"Hide right sidebar\"]')].find(visible);if(b){b.click();return true}const overlay=[...document.querySelectorAll('[role=dialog],[role=alertdialog],[aria-modal=true],[role=menu],[role=listbox]')].some(visible);if(overlay){document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',code:'Escape',bubbles:true,cancelable:true}));return true}return false})()"){closed->
            if(!settled){web.removeCallbacks(escape);if(closed=="true")settled=true else escape.run()}
        }
    }
    override fun onSaveInstanceState(outState:Bundle){web.saveState(outState);super.onSaveInstanceState(outState)}
    override fun onPause(){if(::web.isInitialized){CookieManager.getInstance().flush();web.onPause()};super.onPause()}
    override fun onResume(){super.onResume();if(::web.isInitialized){web.onResume();updateChrome()}}
    override fun onWindowFocusChanged(hasFocus:Boolean){super.onWindowFocusChanged(hasFocus);if(hasFocus && fullscreen && ::toolbar.isInitialized)updateChrome()}
    override fun onDestroy(){exitFullScreen();chooser?.onReceiveValue(null);permission?.deny();web.stopLoading();web.destroy();super.onDestroy()}
}
