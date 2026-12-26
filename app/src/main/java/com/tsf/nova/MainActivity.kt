package com.tsf.nova

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import android.text.Editable
import android.text.TextWatcher
import kotlin.math.abs

private class LauncherFrameLayout(
    context: android.content.Context,
    private val onSwipe: (Float, Float) -> Unit
) : FrameLayout(context) {
    private var startX = 0f
    private var startY = 0f
    private var intercepted = false
    private val threshold = 48f * resources.displayMetrics.density

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                intercepted = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - startX
                val dy = event.y - startY
                if (maxOf(abs(dx), abs(dy)) > threshold &&
                    (abs(dx) > abs(dy) * 1.15f || abs(dy) > abs(dx) * 1.15f)
                ) {
                    intercepted = true
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP && intercepted) {
            onSwipe(event.x - startX, event.y - startY)
            performClick()
            intercepted = false
            return true
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

class MainActivity : Activity() {
    private data class AppEntry(val label: String, val packageName: String, val activityName: String, val icon: Drawable)
    private lateinit var root: LauncherFrameLayout
    private lateinit var homeLayer: LinearLayout
    private lateinit var drawerLayer: LinearLayout
    private lateinit var drawerGrid: GridLayout
    private lateinit var homeGrid: GridLayout
    private lateinit var pageDots: LinearLayout
    private lateinit var search: EditText
    private var apps: List<AppEntry> = emptyList()
    private var drawerOpen = false
    private var currentPage = 0
    private val pageCount = 3
    private var homeAppKeys: MutableList<String> = mutableListOf()

    private fun appKey(app: AppEntry) = app.packageName + "/" + app.activityName

    private fun saveHomeApps() {
        getSharedPreferences("nova", MODE_PRIVATE).edit().putString("home_apps", homeAppKeys.joinToString("|")).apply()
    }

    private fun loadHomeApps() {
        val saved = getSharedPreferences("nova", MODE_PRIVATE).getString("home_apps", null)
        homeAppKeys = if (saved == null) apps.take(pageCount * pageSize).map { appKey(it) }.toMutableList()
            else saved.split("|").filter { key -> apps.any { appKey(it) == key } }.distinct().toMutableList()
    }

    private fun addAppToPage(app: AppEntry, page: Int) {
        val key = appKey(app)
        homeAppKeys.remove(key)
        val end = minOf((page + 1) * pageSize, homeAppKeys.size)
        homeAppKeys.add(end, key)
        saveHomeApps()
        renderHomePage(false)
    }

    private fun removeAppFromHome(app: AppEntry) {
        homeAppKeys.remove(appKey(app))
        saveHomeApps()
        renderHomePage(false)
    }
    private val pageSize = 8

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.rgb(12, 16, 29)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        currentPage = getSharedPreferences("nova", MODE_PRIVATE).getInt("home_page", 0).coerceIn(0, pageCount - 1)
        loadApps()
        loadHomeApps()
        buildInterface()
        applySavedWallpaper()
    }

    private fun chooseWallpaper() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        startActivityForResult(intent, 901)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 901 && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                getSharedPreferences("nova", MODE_PRIVATE).edit().putString("wallpaper_uri", uri.toString()).apply()
                applyWallpaper(uri)
            }.onFailure {
                Toast.makeText(this, "Не удалось установить обои", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun applySavedWallpaper() {
        val value = getSharedPreferences("nova", MODE_PRIVATE).getString("wallpaper_uri", null) ?: return
        runCatching { applyWallpaper(Uri.parse(value)) }
    }

    private fun applyWallpaper(uri: Uri) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val screenWidth = resources.displayMetrics.widthPixels.coerceAtLeast(1)
        val screenHeight = resources.displayMetrics.heightPixels.coerceAtLeast(1)
        var sample = 1
        while (bounds.outWidth / sample > screenWidth * 2 || bounds.outHeight / sample > screenHeight * 2) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IllegalStateException("Image decode failed")
        root.background = BitmapDrawable(resources, bitmap)
    }

    override fun onResume() {
        super.onResume()
        if (apps.isNotEmpty()) {
            loadApps()
            if (::homeGrid.isInitialized) renderHomePage(false)
            if (::drawerGrid.isInitialized && search.text.isNullOrEmpty()) renderDrawer("")
        }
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
        root = LauncherFrameLayout(this) { dx, dy ->
            if (abs(dx) > abs(dy)) {
                if (!drawerOpen) changePage(if (dx < 0) 1 else -1)
            } else if (dy < -dp(55) && !drawerOpen) {
                showDrawer()
            } else if (dy > dp(55) && drawerOpen) {
                hideDrawer()
            }
        }.apply {
            isClickable = true
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(13,20,39), Color.rgb(35,40,76), Color.rgb(13,18,35)))
        }

        homeLayer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(48), dp(18), dp(18)) }
        homeLayer.addView(TextView(this).apply {
            text = "TSF NOVA  ·  ОБОИ"; textSize = 13f; letterSpacing = .18f; setTextColor(Color.WHITE); alpha = .85f; gravity = Gravity.CENTER
            contentDescription = "Выбрать обои"
            setOnClickListener { chooseWallpaper() }
        }, LinearLayout.LayoutParams(-1, dp(30)))

        homeLayer.addView(TextClock(this).apply {
            format12Hour = "h:mm"
            format24Hour = "HH:mm"
            textSize = 48f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            timeZone = java.util.TimeZone.getDefault().id
        }, LinearLayout.LayoutParams(-1, dp(76)))
        homeLayer.addView(TextClock(this).apply {
            format12Hour = "EEEE, d MMMM"
            format24Hour = "EEEE, d MMMM"
            textSize = 13f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, dp(28)))

        homeGrid = GridLayout(this).apply { columnCount = 4 }
        homeLayer.addView(homeGrid, LinearLayout.LayoutParams(-1, 0, 1f))

        pageDots = LinearLayout(this).apply { gravity = Gravity.CENTER; orientation = LinearLayout.HORIZONTAL }
        homeLayer.addView(pageDots, LinearLayout.LayoutParams(-1, dp(24)))

        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            background = rounded(Color.argb(65,255,255,255), 28); setPadding(dp(8),dp(8),dp(8),dp(8))
        }
        apps.take(3).forEach { dock.addView(appTile(it, false), LinearLayout.LayoutParams(0,dp(64),1f)) }
        dock.addView(TextView(this).apply {
            text = "☷"; textSize = 27f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); setOnClickListener { showDrawer() }
            contentDescription = "Открыть приложения"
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
        renderHomePage(false)
        renderDrawer("")
        setContentView(root)
    }

    private fun renderHomePage(animate: Boolean) {
        homeGrid.removeAllViews()
        val pageApps = homeAppKeys.drop(currentPage * pageSize).take(pageSize).mapNotNull { key -> apps.firstOrNull { appKey(it) == key } }
        pageApps.forEach { app ->
            homeGrid.addView(appTile(app, true), GridLayout.LayoutParams().apply {
                width = 0; height = dp(104); columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
            })
        }
        pageDots.removeAllViews()
        repeat(pageCount) { index ->
            pageDots.addView(TextView(this).apply {
                text = if (index == currentPage) "●" else "○"
                textSize = 12f
                setTextColor(if (index == currentPage) Color.WHITE else Color.GRAY)
                gravity = Gravity.CENTER
                setPadding(dp(7), 0, dp(7), 0)
                setOnClickListener { changePage(index - currentPage) }
                contentDescription = "Страница ${index + 1}"
            })
        }
        if (animate) {
            homeGrid.animate().cancel()
            homeGrid.rotationY = if (currentPage == 0) -18f else 18f
            homeGrid.alpha = .55f
            homeGrid.animate().rotationY(0f).alpha(1f).setDuration(220).start()
        }
    }

    private fun changePage(direction: Int) {
        val next = (currentPage + direction).coerceIn(0, pageCount - 1)
        if (next == currentPage) return
        currentPage = next
        getSharedPreferences("nova", MODE_PRIVATE).edit().putInt("home_page", currentPage).apply()
        renderHomePage(true)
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
            setOnLongClickListener {
                val actions = mutableListOf("Открыть", "Закрепить на странице 1", "Закрепить на странице 2", "Закрепить на странице 3")
                if (homeAppKeys.contains(appKey(app))) actions.add("Убрать с рабочего стола")
                actions.add("Информация о приложении")
                android.app.AlertDialog.Builder(this@MainActivity).setTitle(app.label)
                    .setItems(actions.toTypedArray()) { _, which ->
                        when (actions[which]) {
                            "Открыть" -> launch(app)
                            "Закрепить на странице 1" -> addAppToPage(app, 0)
                            "Закрепить на странице 2" -> addAppToPage(app, 1)
                            "Закрепить на странице 3" -> addAppToPage(app, 2)
                            "Убрать с рабочего стола" -> removeAppFromHome(app)
                            "Информация о приложении" -> runCatching {
                                startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    android.net.Uri.parse("package:" + app.packageName)))
                            }
                        }
                    }.show()
                true
            }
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
