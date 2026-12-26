package com.tsf.nova

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import android.text.Editable
import android.text.TextWatcher
import kotlin.math.abs

class MainActivity : Activity() {
    private data class AppEntry(val label: String, val packageName: String, val activityName: String, val icon: android.graphics.drawable.Drawable)
    private lateinit var root: FrameLayout
    private lateinit var homeLayer: LinearLayout
    private lateinit var drawerLayer: LinearLayout
    private lateinit var drawerGrid: GridLayout
    private lateinit var search: EditText
    private var apps: List<AppEntry> = emptyList()
    private var drawerOpen = false
    private var downX = 0f
    private var downY = 0f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.rgb(12, 16, 29)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        loadApps()
        buildInterface()
    }

    private fun loadApps() {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        apps = packageManager.queryIntentActivities(intent, 0).mapNotNull { info ->
            val ai = info.activityInfo ?: return@mapNotNull null
            if (ai.packageName == packageName) return@mapNotNull null
            runCatching { AppEntry(info.loadLabel(packageManager).toString(), ai.packageName, ai.name, info.loadIcon(packageManager)) }.getOrNull()
        }.distinctBy { it.packageName + "/" + it.activityName }.sortedBy { it.label.lowercase() }
    }

    private fun buildInterface() {
        root = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(13,20,39), Color.rgb(35,40,76), Color.rgb(13,18,35)))
        }
        homeLayer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(48), dp(18), dp(18)) }
        homeLayer.addView(TextView(this).apply {
            text = "TSF NOVA"; textSize = 13f; letterSpacing = .28f; setTextColor(Color.WHITE); alpha = .78f; gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, dp(36)))
        homeLayer.addView(TextView(this).apply {
            text = "NOVA"; textSize = 34f; typeface = Typeface.create("sans-serif-light", 0); setTextColor(Color.WHITE)
            gravity = Gravity.CENTER; setPadding(0, dp(28), 0, dp(24))
        }, LinearLayout.LayoutParams(-1, dp(112)))
        val homeGrid = GridLayout(this).apply { columnCount = 4 }
        apps.take(8).forEach { homeGrid.addView(appTile(it, true), GridLayout.LayoutParams().apply {
            width = 0; height = dp(104); columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
        }) }
        homeLayer.addView(homeGrid, LinearLayout.LayoutParams(-1, 0, 1f))
        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            background = rounded(Color.argb(65,255,255,255), 28); setPadding(dp(8),dp(8),dp(8),dp(8))
        }
        apps.take(3).forEach { dock.addView(appTile(it, false), LinearLayout.LayoutParams(0,dp(64),1f)) }
        dock.addView(TextView(this).apply {
            text = "☷"; textSize = 27f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); setOnClickListener { showDrawer() }
        }, LinearLayout.LayoutParams(0,dp(64),1f))
        homeLayer.addView(dock, LinearLayout.LayoutParams(-1,dp(76)))
        root.addView(homeLayer, FrameLayout.LayoutParams(-1,-1))

        drawerLayer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(18),dp(52),dp(18),dp(18)); visibility = View.GONE
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(17,22,42),Color.rgb(30,35,65))).apply { cornerRadius = dp(24).toFloat() }
        }
        drawerLayer.addView(TextView(this).apply {
            text = "Приложения"; textSize = 25f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(-1,dp(48)))
        search = EditText(this).apply {
            hint = "Поиск приложений"; setHintTextColor(Color.LTGRAY); setTextColor(Color.WHITE); textSize = 16f; setSingleLine(true)
            background = rounded(Color.argb(45,255,255,255),18); setPadding(dp(16),0,dp(16),0)
        }
        drawerLayer.addView(search, LinearLayout.LayoutParams(-1,dp(50)).apply { bottomMargin = dp(12) })
        val scroll = ScrollView(this)
        drawerGrid = GridLayout(this).apply { columnCount = 4 }
        scroll.addView(drawerGrid)
        drawerLayer.addView(scroll, LinearLayout.LayoutParams(-1,0,1f))
        root.addView(drawerLayer, FrameLayout.LayoutParams(-1,-1))
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { renderDrawer(s?.toString().orEmpty()) }
            override fun afterTextChanged(s: Editable?) {}
        })
        renderDrawer("")
        root.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y; true }
                MotionEvent.ACTION_UP -> {
                    val dx = event.x-downX; val dy = event.y-downY
                    if (!drawerOpen && dy < -dp(65)) showDrawer()
                    else if (drawerOpen && dy > dp(65)) hideDrawer()
                    else if (abs(dx)>dp(100)) Toast.makeText(this,"Переключение экранов добавим следующим этапом",Toast.LENGTH_SHORT).show()
                    true
                }
                else -> true
            }
        }
        setContentView(root)
    }

    private fun renderDrawer(query: String) {
        if (!::drawerGrid.isInitialized) return
        drawerGrid.removeAllViews()
        apps.filter { it.label.contains(query,true) }.forEach { app ->
            drawerGrid.addView(appTile(app,true),GridLayout.LayoutParams().apply {
                width=0; height=dp(104); columnSpec=GridLayout.spec(GridLayout.UNDEFINED,1f)
            })
        }
    }

    private fun appTile(app: AppEntry, showLabel: Boolean): View {
        val box = LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER; setPadding(dp(3),dp(5),dp(3),dp(5))
            setOnClickListener { launch(app) }
            setOnLongClickListener { Toast.makeText(this@MainActivity,app.label,Toast.LENGTH_SHORT).show(); true }
        }
        box.addView(ImageView(this).apply {
            setImageDrawable(app.icon); scaleType=ImageView.ScaleType.FIT_CENTER; contentDescription=app.label
        },LinearLayout.LayoutParams(dp(48),dp(48)))
        if (showLabel) box.addView(TextView(this).apply {
            text=app.label; textSize=10.5f; gravity=Gravity.CENTER; maxLines=1; setTextColor(Color.WHITE); setPadding(0,dp(5),0,0)
        },LinearLayout.LayoutParams(-1,dp(24)))
        return box
    }

    private fun launch(app: AppEntry) {
        val intent=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(app.packageName,app.activityName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }.onFailure { Toast.makeText(this,"Не удалось открыть приложение",Toast.LENGTH_SHORT).show() }
    }
    private fun showDrawer() { drawerOpen=true; drawerLayer.visibility=View.VISIBLE; homeLayer.visibility=View.GONE; search.setText(""); search.requestFocus() }
    private fun hideDrawer() { drawerOpen=false; drawerLayer.visibility=View.GONE; homeLayer.visibility=View.VISIBLE }
    private fun rounded(color:Int,radius:Int)=GradientDrawable().apply { setColor(color); cornerRadius=dp(radius).toFloat() }
    private fun dp(value:Int)=(value*resources.displayMetrics.density).toInt()
}
