package com.tsf.nova

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.ComponentName
import android.content.ClipData
import android.view.DragEvent
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import android.graphics.Color
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.graphics.Canvas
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
    private val threshold = 36f * resources.displayMetrics.density

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { startX = event.x; startY = event.y; intercepted = false }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - startX
                val dy = event.y - startY
                if (abs(dx) > threshold && abs(dx) > abs(dy) * 1.2f) {
                    intercepted = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                if (abs(dy) > threshold && abs(dy) > abs(dx) * 1.2f) {
                    intercepted = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL -> intercepted = false
        }
        return super.onInterceptTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_UP -> {
                if (intercepted) onSwipe(event.x - startX, event.y - startY)
                intercepted = false
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                intercepted = false
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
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
    private data class IconPackEntry(val label: String, val packageName: String)
    private var iconPackIcons: Map<String, Drawable> = emptyMap()
    private var iconPackPackage: String? = null
    private lateinit var root: LauncherFrameLayout
    private lateinit var homeLayer: LinearLayout
    private lateinit var drawerLayer: LinearLayout
    private lateinit var drawerGrid: GridLayout
    private lateinit var homeGrid: GridLayout
    private lateinit var widgetContainer: LinearLayout
    private lateinit var appWidgetHost: AppWidgetHost
    private val appWidgetManager by lazy { AppWidgetManager.getInstance(this) }
    private val widgetHostId = 0x534E
    private val requestPickWidget = 910
    private val requestConfigureWidget = 911
    private var configuringWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private lateinit var pageDots: LinearLayout
    private lateinit var search: EditText
    private var apps: List<AppEntry> = emptyList()
    private var drawerOpen = false
    private var currentPage = 0
    private var pageAnimationDirection = 1
    private val pageCount = 3
    private var homeAppKeys: MutableList<String> = mutableListOf()
    private var dockAppKeys: MutableList<String> = mutableListOf()
    private val homeFolders: MutableMap<String, MutableList<String>> = linkedMapOf()
    private val homeFolderNames: MutableMap<String, String> = linkedMapOf()

    private fun appKey(app: AppEntry) = app.packageName + "/" + app.activityName

    private fun loadDockApps() {
        val saved = getSharedPreferences("nova", MODE_PRIVATE).getString("dock_apps", null)
        val valid = apps.map { appKey(it) }.toSet()
        dockAppKeys = (saved?.split("|")?.filter { it in valid } ?: apps.take(3).map { appKey(it) })
            .distinct().take(3).toMutableList()
        if (dockAppKeys.isEmpty()) dockAppKeys = apps.take(3).map { appKey(it) }.toMutableList()
    }

    private fun saveDockApps() {
        getSharedPreferences("nova", MODE_PRIVATE).edit().putString("dock_apps", dockAppKeys.joinToString("|")).apply()
    }

    private fun showDockPicker() {
        val choices = apps.toList()
        val selected = BooleanArray(choices.size) { index -> dockAppKeys.contains(appKey(choices[index])) }
        android.app.AlertDialog.Builder(this).setTitle("Приложения в панели")
            .setMultiChoiceItems(choices.map { it.label }.toTypedArray(), selected) { _, which, checked ->
                val key = appKey(choices[which])
                if (checked) {
                    if (dockAppKeys.size < 3) dockAppKeys.add(key)
                    else Toast.makeText(this, "В панели максимум 3 приложения", Toast.LENGTH_SHORT).show()
                } else dockAppKeys.remove(key)
            }
            .setPositiveButton("Сохранить") { _, _ -> saveDockApps(); renderDock() }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun renderDock() {
        val dock = homeLayer.getChildAt(homeLayer.childCount - 1) as? LinearLayout ?: return
        dock.removeAllViews()
        val accent = getSharedPreferences("nova", MODE_PRIVATE).getInt("accent_color", Color.rgb(55, 125, 255))
        dock.background = rounded(Color.argb(75, Color.red(accent), Color.green(accent), Color.blue(accent)), 28)
        dockAppKeys.mapNotNull { key -> apps.firstOrNull { appKey(it) == key } }.forEach {
            dock.addView(appTile(it, false), LinearLayout.LayoutParams(0, dp(64), 1f))
        }
        dock.addView(TextView(this).apply {
            text = "☷"; textSize = 27f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            setOnClickListener { showDrawer() }; contentDescription = "Открыть приложения"
        }, LinearLayout.LayoutParams(0, dp(64), 1f))
        dock.setOnLongClickListener { showDockPicker(); true }
    }

    private fun saveHomeApps() {
        getSharedPreferences("nova", MODE_PRIVATE).edit().putString("home_apps", homeAppKeys.joinToString("|")).apply()
    }

    private fun loadHomeApps() {
        val prefs = getSharedPreferences("nova", MODE_PRIVATE)
        homeFolders.clear()
        homeFolderNames.clear()
        runCatching {
            val names = org.json.JSONObject(prefs.getString("home_folder_names", "{}") ?: "{}")
            names.keys().forEach { id -> homeFolderNames[id] = names.optString(id).takeIf(String::isNotBlank) ?: "Папка" }
        }
        runCatching {
            val stored = org.json.JSONObject(prefs.getString("home_folders", "{}") ?: "{}")
            stored.keys().forEach { id ->
                val values = stored.optJSONArray(id) ?: return@forEach
                val members = (0 until values.length()).mapNotNull { values.optString(it).takeIf(String::isNotBlank) }
                    .filter { key -> apps.any { appKey(it) == key } }.distinct().toMutableList()
                if (members.size >= 2) homeFolders[id] = members
            }
        }
        val saved = prefs.getString("home_apps", null)
        homeAppKeys = if (saved == null) apps.take(pageCount * pageSize).map { appKey(it) }.toMutableList()
            else saved.split("|").filter { key ->
                if (key.startsWith("folder:")) homeFolders.containsKey(key.removePrefix("folder:"))
                else apps.any { appKey(it) == key }
            }.distinct().toMutableList()
    }

    private fun saveHomeFolders() {
        val stored = org.json.JSONObject()
        homeFolders.forEach { (id, members) -> stored.put(id, org.json.JSONArray(members)) }
        val names = org.json.JSONObject()
        homeFolderNames.forEach { (id, name) -> if (homeFolders.containsKey(id)) names.put(id, name) }
        getSharedPreferences("nova", MODE_PRIVATE).edit()
            .putString("home_folders", stored.toString())
            .putString("home_folder_names", names.toString()).apply()
    }

    private fun renameFolder(folderId: String) {
        val field = EditText(this).apply {
            setSingleLine(true)
            setText(homeFolderNames[folderId] ?: "Папка")
            selectAll()
        }
        android.app.AlertDialog.Builder(this).setTitle("Название папки").setView(field)
            .setPositiveButton("Сохранить") { _, _ ->
                homeFolderNames[folderId] = field.text.toString().trim().ifBlank { "Папка" }
                saveHomeFolders()
                renderHomePage(false)
            }.setNegativeButton("Отмена", null).show()
    }

    private fun dissolveFolder(folderId: String) {
        val members = homeFolders.remove(folderId) ?: return
        val index = homeAppKeys.indexOf("folder:" + folderId)
        homeAppKeys.remove("folder:" + folderId)
        homeAppKeys.addAll(if (index >= 0) index.coerceAtMost(homeAppKeys.size) else homeAppKeys.size, members)
        homeFolderNames.remove(folderId)
        saveHomeFolders()
        saveHomeApps()
        renderHomePage(false)
    }

    private fun createFolder(firstKey: String, secondKey: String) {
        if (firstKey == secondKey || firstKey.startsWith("folder:") || secondKey.startsWith("folder:")) return
        val firstIndex = homeAppKeys.indexOf(firstKey)
        if (firstIndex < 0 || apps.none { appKey(it) == secondKey }) return
        val id = java.util.UUID.randomUUID().toString()
        homeAppKeys.remove(firstKey)
        homeAppKeys.remove(secondKey)
        homeFolders[id] = mutableListOf(firstKey, secondKey)
        homeAppKeys.add(firstIndex.coerceAtMost(homeAppKeys.size), "folder:" + id)
        saveHomeFolders()
        saveHomeApps()
        renderHomePage(false)
    }

    private fun addToFolder(folderId: String, draggedKey: String) {
        val members = homeFolders[folderId] ?: return
        if (draggedKey.startsWith("folder:") || members.contains(draggedKey)) return
        if (apps.any { appKey(it) == draggedKey }) {
            homeAppKeys.remove(draggedKey)
            members.add(draggedKey)
            saveHomeFolders()
            saveHomeApps()
            renderHomePage(false)
        }
    }

    private fun showFolder(folderId: String) {
        val entries = homeFolders[folderId].orEmpty().mapNotNull { key -> apps.firstOrNull { appKey(it) == key } }
        if (entries.isEmpty()) return
        android.app.AlertDialog.Builder(this).setTitle(homeFolderNames[folderId] ?: "Папка")
            .setItems(entries.map { it.label }.toTypedArray()) { _, which -> launch(entries[which]) }
            .setPositiveButton("Закрыть", null).show()
    }

    private fun folderTile(folderId: String): View {
        val members = homeFolders[folderId].orEmpty()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(3), dp(5), dp(3), dp(5))
            setOnClickListener { showFolder(folderId) }
            setOnLongClickListener {
                android.app.AlertDialog.Builder(this@MainActivity).setTitle(homeFolderNames[folderId] ?: "Папка")
                    .setItems(arrayOf("Переименовать", "Разобрать папку")) { _, which ->
                        if (which == 0) renameFolder(folderId) else dissolveFolder(folderId)
                    }.show()
                true
            }
            setOnDragListener { _, event ->
                when (event.action) {
                    DragEvent.ACTION_DRAG_STARTED -> event.clipDescription?.hasMimeType("text/plain") == true
                    DragEvent.ACTION_DROP -> {
                        val key = event.clipData?.getItemAt(0)?.text?.toString()
                        if (key != null) { addToFolder(folderId, key); true } else false
                    }
                    else -> true
                }
            }
        }
        box.addView(TextView(this).apply {
            text = "▦"; textSize = 42f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            contentDescription = "Открыть папку"
        }, LinearLayout.LayoutParams(dp(54), dp(48)))
        box.addView(TextView(this).apply {
            text = (homeFolderNames[folderId] ?: "Папка") + " (" + members.size + ")"; textSize = 10.5f; gravity = Gravity.CENTER
            maxLines = 1; setTextColor(Color.WHITE); setPadding(0, dp(5), 0, 0)
        }, LinearLayout.LayoutParams(-1, dp(24)))
        return box
    }

    private fun addAppToPage(app: AppEntry, page: Int) {
        val key = appKey(app)
        val targetStart = page * pageSize
        val targetEnd = minOf(targetStart + pageSize, homeAppKeys.size)
        val alreadyOnTarget = homeAppKeys.indexOf(key) in targetStart until targetEnd
        val targetCount = homeAppKeys.subList(targetStart.coerceAtMost(homeAppKeys.size), targetEnd).size
        if (!alreadyOnTarget && targetCount >= pageSize) {
            Toast.makeText(this, "Страница заполнена", Toast.LENGTH_SHORT).show()
            return
        }
        homeAppKeys.remove(key)
        val end = minOf((page + 1) * pageSize, homeAppKeys.size)
        homeAppKeys.add(end, key)
        saveHomeApps()
        renderHomePage(false)
    }

    private fun removeAppFromHome(app: AppEntry) {
        val key = appKey(app)
        homeAppKeys.remove(key)
        homeFolders.entries.toList().forEach { (id, members) ->
            members.remove(key)
            if (members.size < 2) {
                homeFolders.remove(id)
                homeAppKeys.remove("folder:" + id)
                homeAppKeys.addAll(members)
            }
        }
        saveHomeFolders()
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
        iconPackPackage = getSharedPreferences("nova", MODE_PRIVATE).getString("icon_pack", null)
        appWidgetHost = AppWidgetHost(this, widgetHostId)
        loadApps()
        loadHomeApps()
        loadDockApps()
        buildInterface()
        applySavedWallpaper()
    }

    override fun onStart() {
        super.onStart()
        runCatching { appWidgetHost.startListening() }
        if (::widgetContainer.isInitialized) renderWidgets()
    }

    override fun onStop() {
        runCatching { appWidgetHost.stopListening() }
        super.onStop()
    }

    private fun widgetsForPage(page: Int): MutableSet<String> {
        val prefs = getSharedPreferences("nova", MODE_PRIVATE)
        return prefs.getStringSet("widgets_page_$page", emptySet()).orEmpty().toMutableSet()
    }

    private fun saveWidgetsForPage(page: Int, ids: Set<String>) {
        getSharedPreferences("nova", MODE_PRIVATE).edit()
            .putStringSet("widgets_page_$page", ids.toSet()).apply()
    }

    private fun pickWidget() {
        val id = appWidgetHost.allocateAppWidgetId()
        val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_PICK)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        runCatching { startActivityForResult(intent, requestPickWidget) }
            .onFailure {
                appWidgetHost.deleteAppWidgetId(id)
                Toast.makeText(this, "Не удалось открыть выбор виджетов", Toast.LENGTH_SHORT).show()
            }
    }

    private fun finishWidgetSetup(widgetId: Int) {
        val info = appWidgetManager.getAppWidgetInfo(widgetId)
        if (info == null) {
            appWidgetHost.deleteAppWidgetId(widgetId)
            return
        }
        if (info.configure != null) {
            configuringWidgetId = widgetId
            runCatching {
                startActivityForResult(Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                    .setComponent(info.configure)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId), requestConfigureWidget)
            }.onFailure {
                appWidgetHost.deleteAppWidgetId(widgetId)
                configuringWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
                Toast.makeText(this, "Не удалось настроить виджет", Toast.LENGTH_SHORT).show()
            }
        } else {
            addWidgetToCurrentPage(widgetId)
        }
    }

    private fun addWidgetToCurrentPage(widgetId: Int) {
        val ids = widgetsForPage(currentPage)
        ids.add(widgetId.toString())
        saveWidgetsForPage(currentPage, ids)
        renderWidgets()
    }

    private fun removeWidget(widgetId: Int) {
        val ids = widgetsForPage(currentPage)
        ids.remove(widgetId.toString())
        saveWidgetsForPage(currentPage, ids)
        appWidgetHost.deleteAppWidgetId(widgetId)
        renderWidgets()
    }

    private fun renderWidgets() {
        if (!::widgetContainer.isInitialized) return
        widgetContainer.removeAllViews()
        widgetsForPage(currentPage).forEach { value ->
            val id = value.toIntOrNull() ?: return@forEach
            val info = appWidgetManager.getAppWidgetInfo(id) ?: return@forEach
            runCatching {
                val hostView = appWidgetHost.createView(this, id, info)
                hostView.setAppWidget(id, info)
                hostView.setPadding(dp(6), dp(4), dp(6), dp(4))
                hostView.minimumHeight = dp(90)
                hostView.setOnLongClickListener {
                    android.app.AlertDialog.Builder(this)
                        .setTitle(info.loadLabel(packageManager))
                        .setItems(arrayOf("Настроить", "Удалить")) { _, which ->
                            if (which == 0 && info.configure != null) {
                                configuringWidgetId = id
                                startActivityForResult(Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                                    .setComponent(info.configure)
                                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id), requestConfigureWidget)
                            } else if (which == 1) removeWidget(id)
                        }.show()
                    true
                }
                widgetContainer.addView(hostView, LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(8)
                })
            }
        }
        widgetContainer.visibility = if (widgetContainer.childCount == 0) View.GONE else View.VISIBLE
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
        if (requestCode == requestPickWidget) {
            val id = data?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                ?: AppWidgetManager.INVALID_APPWIDGET_ID
            if (resultCode == RESULT_OK && id != AppWidgetManager.INVALID_APPWIDGET_ID) finishWidgetSetup(id)
            else if (id != AppWidgetManager.INVALID_APPWIDGET_ID) appWidgetHost.deleteAppWidgetId(id)
            return
        }
        if (requestCode == requestConfigureWidget) {
            val id = data?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, configuringWidgetId)
                ?: configuringWidgetId
            if (resultCode == RESULT_OK && id != AppWidgetManager.INVALID_APPWIDGET_ID) addWidgetToCurrentPage(id)
            else if (id != AppWidgetManager.INVALID_APPWIDGET_ID) appWidgetHost.deleteAppWidgetId(id)
            configuringWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
            return
        }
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
        iconPackIcons = loadSelectedIconPack()
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        apps = packageManager.queryIntentActivities(intent, 0).mapNotNull { info ->
            val ai = info.activityInfo ?: return@mapNotNull null
            if (ai.packageName == packageName) return@mapNotNull null
            runCatching {
                val key = ai.packageName + "/" + ai.name
                AppEntry(info.loadLabel(packageManager).toString(), ai.packageName, ai.name, iconPackIcons[key] ?: info.loadIcon(packageManager))
            }.getOrNull()
        }.distinctBy { it.packageName + "/" + it.activityName }.sortedBy { it.label.lowercase() }
    }

    private val iconPackActions = listOf("com.novalauncher.THEME", "org.adw.launcher.THEMES", "com.anddoes.launcher.THEME", "com.gau.go.launcherex.theme", "com.teslacoilsw.launcher.THEME")

    private fun discoverIconPacks(): List<IconPackEntry> {
        val found = linkedMapOf<String, IconPackEntry>()
        iconPackActions.forEach { action ->
            packageManager.queryIntentActivities(Intent(action), 0).forEach packLoop@ { info ->
                val ai = info.activityInfo ?: return@packLoop
                val pkg = ai.packageName
                if (pkg == packageName) return@packLoop
                val label = runCatching { packageManager.getApplicationLabel(ai.applicationInfo).toString() }.getOrDefault(pkg)
                found[pkg] = IconPackEntry(label, pkg)
            }
        }
        return found.values.sortedBy { it.label.lowercase() }
    }

    private fun loadSelectedIconPack(): Map<String, Drawable> {
        val pkg = iconPackPackage ?: return emptyMap()
        return runCatching {
            val packContext = createPackageContext(pkg, CONTEXT_IGNORE_SECURITY)
            val resources = packContext.resources
            val result = linkedMapOf<String, Drawable>()
            val xmlId = resources.getIdentifier("appfilter", "xml", pkg)
            val stream = if (xmlId != 0) resources.openRawResource(xmlId) else packContext.assets.open("appfilter.xml")
            stream.use { input ->
                val parser = Xml.newPullParser()
                parser.setInput(input, "UTF-8")
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG && parser.name.equals("item", true)) {
                        val componentText = parser.getAttributeValue(null, "component")
                        val drawableName = parser.getAttributeValue(null, "drawable")
                        if (!componentText.isNullOrBlank() && !drawableName.isNullOrBlank()) {
                            val flattened = componentText.removePrefix("ComponentInfo{").removeSuffix("}")
                            val component = ComponentName.unflattenFromString(flattened)
                            val drawableId = resources.getIdentifier(drawableName, "drawable", pkg)
                            if (component != null && drawableId != 0) result[component.packageName + "/" + component.className] = resources.getDrawable(drawableId, packContext.theme)
                        }
                    }
                    event = parser.next()
                }
            }
            result
        }.getOrElse {
            iconPackPackage = null
            getSharedPreferences("nova", MODE_PRIVATE).edit().remove("icon_pack").apply()
            emptyMap()
        }
    }

    private fun showThemePicker() {
        val packs = discoverIconPacks()
        val labels = listOf("Системные иконки (по умолчанию)") + packs.map { it.label }
        val selected = packs.indexOfFirst { it.packageName == iconPackPackage } + 1
        android.app.AlertDialog.Builder(this).setTitle("Темы и наборы иконок")
            .setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, which ->
                iconPackPackage = if (which == 0) null else packs[which - 1].packageName
                getSharedPreferences("nova", MODE_PRIVATE).edit().putString("icon_pack", iconPackPackage).apply()
                loadApps()
                renderHomePage(false)
                if (drawerOpen) renderDrawer(search.text?.toString().orEmpty())
                dialog.dismiss()
                Toast.makeText(this, if (iconPackPackage == null) "Системные иконки включены" else "Набор иконок применён", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Закрыть", null)
            .setNeutralButton("Обои") { _, _ -> chooseWallpaper() }
            .show()
    }

    private fun showHomeContextMenu() {
        if (root.findViewWithTag<View>("nova_radial_menu") != null) return

        val accent = getSharedPreferences("nova", MODE_PRIVATE)
            .getInt("accent_color", Color.rgb(55, 125, 255))
        val overlay = FrameLayout(this).apply {
            tag = "nova_radial_menu"
            setBackgroundColor(Color.argb(150, 3, 7, 18))
            isClickable = true
            setOnClickListener { closeHomeContextMenu(this) }
        }

        // TSF-style fan menu: a curved dock with actions distributed along an arc.
        val panelHeight = dp(286)
        val panel = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(34, 48, 78), Color.rgb(12, 19, 37))
            ).apply {
                cornerRadii = floatArrayOf(
                    dp(150).toFloat(), dp(150).toFloat(),
                    dp(150).toFloat(), dp(150).toFloat(),
                    dp(26).toFloat(), dp(26).toFloat(),
                    dp(26).toFloat(), dp(26).toFloat()
                )
                setStroke(dp(1), Color.argb(170, Color.red(accent), Color.green(accent), Color.blue(accent)))
            }
            elevation = dp(18).toFloat()
            clipToPadding = false
        }
        overlay.addView(panel, FrameLayout.LayoutParams(-1, panelHeight, Gravity.BOTTOM))

        val actions = listOf(
            Triple("Приложения", "＋", { showAddAppsDialog() }),
            Triple("Виджеты", "▦", { pickWidget() }),
            Triple("Папки", "▤", { showFoldersManager() }),
            Triple("Цвета", "◉", { showColorPicker() }),
            Triple("Обои", "▧", { chooseWallpaper() }),
            Triple("Настройки", "⚙", { showLauncherSettings() })
        )

        val buttonSize = dp(66)
        val radius = minOf(dp(154).toFloat(), resources.displayMetrics.widthPixels / 2f - buttonSize)
            .coerceAtLeast(dp(92).toFloat())
        actions.forEachIndexed { index, item ->
            val angle = Math.toRadians(200.0 + index * 28.0)
            val button = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(Color.rgb(74, 94, 139), Color.rgb(23, 34, 59))
                ).apply {
                    shape = GradientDrawable.OVAL
                    setStroke(dp(1), Color.argb(210, Color.red(accent), Color.green(accent), Color.blue(accent)))
                }
                elevation = dp(8).toFloat()
                isClickable = true
                isFocusable = true
                contentDescription = item.first
                setOnClickListener {
                    closeHomeContextMenu(overlay)
                    item.third.invoke()
                }
                addView(TextView(this@MainActivity).apply {
                    text = item.second
                    textSize = 23f
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    typeface = Typeface.DEFAULT_BOLD
                }, LinearLayout.LayoutParams(-1, dp(34)))
                addView(TextView(this@MainActivity).apply {
                    text = item.first
                    textSize = 8.5f
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    maxLines = 1
                }, LinearLayout.LayoutParams(-1, dp(18)))
            }
            panel.addView(button, FrameLayout.LayoutParams(buttonSize, buttonSize, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
            button.translationX = (kotlin.math.cos(angle) * radius).toFloat()
            button.translationY = (kotlin.math.sin(angle) * radius - dp(38)).toFloat()
            button.scaleX = .65f
            button.scaleY = .65f
            button.alpha = 0f
            button.animate()
                .translationX((kotlin.math.cos(angle) * radius * .94f).toFloat())
                .translationY((kotlin.math.sin(angle) * radius * .94f - dp(38)).toFloat())
                .scaleX(1f).scaleY(1f).alpha(1f)
                .setStartDelay(index * 28L)
                .setDuration(260)
                .setInterpolator(android.view.animation.OvershootInterpolator(0.75f))
                .start()
        }

        val center = TextView(this).apply {
            text = "TSF"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(55, 125, 255), Color.rgb(20, 42, 82))
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), Color.WHITE)
            }
            elevation = dp(12).toFloat()
            isClickable = true
            contentDescription = "Закрыть меню"
            setOnClickListener { closeHomeContextMenu(overlay) }
        }
        panel.addView(center, FrameLayout.LayoutParams(dp(72), dp(72), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        center.translationY = dp(-22).toFloat()

        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        panel.translationY = dp(70).toFloat()
        panel.alpha = 0f
        panel.animate().translationY(0f).alpha(1f).setDuration(280)
            .setInterpolator(android.view.animation.DecelerateInterpolator(1.25f)).start()
    }

    private fun closeHomeContextMenu(overlay: View) {
        if (overlay.parent !== root) return
        val panel = (overlay as? FrameLayout)?.getChildAt(0)
        panel?.animate()?.translationY(dp(60).toFloat())?.alpha(0f)?.setDuration(150)
            ?.withEndAction { root.removeView(overlay) }?.start()
            ?: root.removeView(overlay)
    }

    private fun showFoldersManager() {
        val ids = homeFolders.keys.toList()
        if (ids.isEmpty()) {
            Toast.makeText(this, "На рабочем столе пока нет папок", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = ids.map { homeFolderNames[it] ?: "Папка" }.toTypedArray()
        android.app.AlertDialog.Builder(this).setTitle("Папки рабочего стола")
            .setItems(labels) { _, which ->
                val id = ids[which]
                android.app.AlertDialog.Builder(this).setTitle(labels[which])
                    .setItems(arrayOf("Открыть", "Переименовать", "Разобрать папку")) { _, action ->
                        when (action) {
                            0 -> showFolder(id)
                            1 -> renameFolder(id)
                            2 -> dissolveFolder(id)
                        }
                    }.show()
            }.setNegativeButton("Закрыть", null).show()
    }

    private fun showColorPicker() {
        val colors = intArrayOf(
            Color.rgb(55, 125, 255), Color.rgb(0, 190, 170),
            Color.rgb(160, 95, 255), Color.rgb(245, 125, 55),
            Color.rgb(225, 75, 125), Color.rgb(235, 195, 65)
        )
        val names = arrayOf("Синий", "Бирюзовый", "Фиолетовый", "Оранжевый", "Розовый", "Золотой")
        android.app.AlertDialog.Builder(this).setTitle("Цвет оформления")
            .setItems(names) { _, which ->
                getSharedPreferences("nova", MODE_PRIVATE).edit().putInt("accent_color", colors[which]).apply()
                applyAccentColor()
                renderDock()
            }.setNegativeButton("Отмена", null).show()
    }

    private fun applyAccentColor() {
        if (!::root.isInitialized) return
        val color = getSharedPreferences("nova", MODE_PRIVATE).getInt("accent_color", Color.rgb(55, 125, 255))
        root.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.rgb(13, 20, 39), color, Color.rgb(13, 18, 35))
        )
    }

    private fun showAddAppsDialog() {
        val pageStart = currentPage * pageSize
        val choices = apps.filter { !homeAppKeys.contains(appKey(it)) }
        if (choices.isEmpty()) {
            Toast.makeText(this, "Нет приложений для добавления", Toast.LENGTH_SHORT).show()
            return
        }
        val selected = BooleanArray(choices.size)
        android.app.AlertDialog.Builder(this).setTitle("Добавить приложения")
            .setMultiChoiceItems(choices.map { it.label }.toTypedArray(), selected) { _, which, checked -> selected[which] = checked }
            .setPositiveButton("Добавить") { _, _ ->
                val additions = choices.filterIndexed { index, _ -> selected[index] }
                val available = (pageSize - homeAppKeys.drop(pageStart).take(pageSize).size).coerceAtLeast(0)
                val accepted = additions.take(available)
                val insertAt = minOf((currentPage + 1) * pageSize, homeAppKeys.size)
                homeAppKeys.addAll(insertAt, accepted.map { appKey(it) })
                saveHomeApps()
                renderHomePage(false)
                if (additions.size > accepted.size) Toast.makeText(this, "Добавлено " + accepted.size + "; страница заполнена", Toast.LENGTH_SHORT).show()
            }.setNegativeButton("Отмена", null).show()
    }

    private fun showLauncherSettings() {
        val options = arrayOf("Выбрать приложения в Dock", "Темы и наборы иконок", "Обои", "Очистить текущую страницу")
        android.app.AlertDialog.Builder(this).setTitle("Настройки TSF Nova")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showDockPicker()
                    1 -> showThemePicker()
                    2 -> chooseWallpaper()
                    3 -> {
                        val start = currentPage * pageSize
                        val end = minOf(start + pageSize, homeAppKeys.size)
                        if (start < end) homeAppKeys.subList(start, end).clear()
                        saveHomeApps()
                        renderHomePage(false)
                    }
                }
            }.show()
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
            isLongClickable = true
            setOnLongClickListener { showHomeContextMenu(); true }
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(13,20,39), Color.rgb(35,40,76), Color.rgb(13,18,35)))
        }

        homeLayer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(48), dp(18), dp(18))
            isLongClickable = true
            setOnLongClickListener { showHomeContextMenu(); true }
        }
        homeLayer.addView(TextView(this).apply {
            text = "TSF NOVA  ·  ТЕМЫ И ОБОИ"; textSize = 13f; letterSpacing = .12f; setTextColor(Color.WHITE); alpha = .85f; gravity = Gravity.CENTER
            contentDescription = "Выбрать тему или обои"
            setOnClickListener { showThemePicker() }
            setOnLongClickListener { chooseWallpaper(); true }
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

        val widgetTools = TextView(this).apply {
            text = "＋ ДОБАВИТЬ ВИДЖЕТ"
            textSize = 11f
            letterSpacing = .08f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            alpha = .85f
            setPadding(0, dp(4), 0, dp(4))
            setOnClickListener { pickWidget() }
        }
        homeLayer.addView(widgetTools, LinearLayout.LayoutParams(-1, dp(30)))
        widgetContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        homeLayer.addView(widgetContainer, LinearLayout.LayoutParams(-1, -2))

        homeGrid = GridLayout(this).apply {
            columnCount = 4
            isLongClickable = true
            setOnLongClickListener { showHomeContextMenu(); true }
            setOnDragListener { _, event ->
                when (event.action) {
                    DragEvent.ACTION_DRAG_STARTED -> event.clipDescription?.hasMimeType("text/plain") == true
                    DragEvent.ACTION_DROP -> {
                        val key = event.clipData?.getItemAt(0)?.text?.toString()
                        val app = apps.firstOrNull { appKey(it) == key }
                        if (app != null) {
                            addAppToPage(app, currentPage)
                            true
                        } else false
                    }
                    else -> true
                }
            }
        }
        homeLayer.addView(homeGrid, LinearLayout.LayoutParams(-1, 0, 1f))

        pageDots = LinearLayout(this).apply { gravity = Gravity.CENTER; orientation = LinearLayout.HORIZONTAL }
        homeLayer.addView(pageDots, LinearLayout.LayoutParams(-1, dp(24)))

        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            background = rounded(Color.argb(65,255,255,255), 28); setPadding(dp(8),dp(8),dp(8),dp(8))
        }
        homeLayer.addView(dock, LinearLayout.LayoutParams(-1,dp(76)))
        renderDock()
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
        renderWidgets()
        val pageItems = homeAppKeys.drop(currentPage * pageSize).take(pageSize)
        pageItems.forEach { key ->
            val tile = if (key.startsWith("folder:")) folderTile(key.removePrefix("folder:"))
                else apps.firstOrNull { appKey(it) == key }?.let { appTile(it, true, true) }
            if (tile != null) homeGrid.addView(tile, GridLayout.LayoutParams().apply {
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
        if (animate) animatePageEntrance(pageAnimationDirection, null)
    }

    private fun animatePageEntrance(direction: Int, outgoingBitmap: Bitmap?) {
        val width = (root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels).toFloat()
        val snapshot = outgoingBitmap?.let { bitmap ->
            ImageView(this).apply {
                setImageBitmap(bitmap)
                scaleType = ImageView.ScaleType.FIT_XY
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        }
        if (snapshot != null) root.addView(snapshot, FrameLayout.LayoutParams(-1, -1))
        homeLayer.animate().cancel()
        homeLayer.translationX = -direction * width * .24f
        homeLayer.alpha = .72f
        homeLayer.animate()
            .translationX(0f)
            .alpha(1f)
            .setDuration(430)
            .setInterpolator(android.view.animation.DecelerateInterpolator(1.15f))
            .start()
        snapshot?.let { oldPage ->
            oldPage.animate()
                .translationX(direction * width * .24f)
                .alpha(.88f)
                .setDuration(430)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.15f))
                .withEndAction {
                    root.removeView(oldPage)
                    outgoingBitmap?.recycle()
                }
                .start()
        }
    }

    private fun changePage(direction: Int) {
        val next = (currentPage + direction).coerceIn(0, pageCount - 1)
        if (next == currentPage) return
        val width = homeLayer.width.takeIf { it > 0 } ?: root.width
        val height = homeLayer.height.takeIf { it > 0 } ?: root.height
        val oldPageBitmap = if (width > 0 && height > 0) runCatching {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
                homeLayer.draw(Canvas(bitmap))
            }
        }.getOrNull() else null

        pageAnimationDirection = direction
        currentPage = next
        getSharedPreferences("nova", MODE_PRIVATE).edit().putInt("home_page", currentPage).apply()
        renderHomePage(false)
        animatePageEntrance(direction, oldPageBitmap)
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

    private fun appTile(app: AppEntry, showLabel: Boolean, homeTile: Boolean = false): View {
        val box = LinearLayout(this).apply {
            val tileView = this
            orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER; setPadding(dp(3),dp(5),dp(3),dp(5))
            setOnClickListener { launch(app) }
            if (homeTile) setOnDragListener { _, event ->
                when (event.action) {
                    DragEvent.ACTION_DRAG_STARTED -> event.clipDescription?.hasMimeType("text/plain") == true
                    DragEvent.ACTION_DROP -> {
                        val draggedKey = event.clipData?.getItemAt(0)?.text?.toString()
                        if (draggedKey != null && draggedKey != appKey(app)) {
                            createFolder(appKey(app), draggedKey)
                            true
                        } else false
                    }
                    else -> true
                }
            }
            setOnLongClickListener {
                if (homeTile) {
                    val clip = ClipData.newPlainText("TSF Nova app", appKey(app))
                    startDragAndDrop(clip, View.DragShadowBuilder(this), null, 0)
                    return@setOnLongClickListener true
                }
                val actions = mutableListOf("Открыть", "Закрепить на странице 1", "Закрепить на странице 2", "Закрепить на странице 3", "Перетащить на рабочий стол")
                if (homeAppKeys.contains(appKey(app))) actions.add("Убрать с рабочего стола")
                actions.add("Информация о приложении")
                android.app.AlertDialog.Builder(this@MainActivity).setTitle(app.label)
                    .setItems(actions.toTypedArray()) { _, which ->
                        when (actions[which]) {
                            "Открыть" -> launch(app)
                            "Закрепить на странице 1" -> addAppToPage(app, 0)
                            "Закрепить на странице 2" -> addAppToPage(app, 1)
                            "Закрепить на странице 3" -> addAppToPage(app, 2)
                            "Перетащить на рабочий стол" -> {
                                val clip = ClipData.newPlainText("TSF Nova app", appKey(app))
                                tileView.startDragAndDrop(clip, View.DragShadowBuilder(tileView), null, 0)
                            }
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
