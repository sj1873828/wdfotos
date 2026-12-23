package com.wdfotos.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

// Colores del tema oscuro de pho (semilla turquesa 02FED1, Material 3).
object C {
    var surface = Color.rgb(14, 21, 19)
    var container = Color.rgb(27, 36, 33)
    var containerHigh = Color.rgb(37, 48, 44)
    var containerHighest = Color.rgb(46, 54, 51)
    var onSurface = Color.rgb(222, 228, 224)
    var onVariant = Color.rgb(191, 201, 197)
    var primary = Color.rgb(79, 216, 192)
    var primaryContainer = Color.rgb(0, 80, 74)
    var onPrimaryContainer = Color.rgb(111, 247, 227)
    var secondaryContainer = Color.rgb(58, 74, 70)
    var onSecondaryContainer = Color.rgb(210, 232, 226)
    var light = false
    var tvMode = false

    // Tema claro/oscuro/sistema y color de acento, persistentes.
    fun load(context: Context) {
        val prefs = context.getSharedPreferences("wdfotos", Context.MODE_PRIVATE)
        val mode = prefs.getString("themeMode", "dark") ?: "dark"
        light = when (mode) {
            "light" -> true
            "system" -> (context.resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) !=
                android.content.res.Configuration.UI_MODE_NIGHT_YES
            else -> false
        }
        tvMode = (prefs.getString("viewMode", "mobile") == "tv") ||
            (context.getSystemService(Context.UI_MODE_SERVICE) as?
                android.app.UiModeManager)?.currentModeType ==
                android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
        val accent = prefs.getString("accentColor", "turquoise") ?: "turquoise"
        // primario oscuro, primario claro, contenedor oscuro, contenedor claro
        val colors = when (accent) {
            "blue" -> intArrayOf(
                Color.rgb(140, 190, 255), Color.rgb(20, 90, 200),
                Color.rgb(10, 60, 120), Color.rgb(205, 228, 255))
            "violet" -> intArrayOf(
                Color.rgb(205, 180, 255), Color.rgb(110, 60, 200),
                Color.rgb(70, 40, 130), Color.rgb(232, 220, 255))
            "orange" -> intArrayOf(
                Color.rgb(255, 190, 120), Color.rgb(200, 100, 10),
                Color.rgb(120, 60, 0), Color.rgb(255, 230, 200))
            "pink" -> intArrayOf(
                Color.rgb(255, 175, 205), Color.rgb(200, 50, 110),
                Color.rgb(120, 20, 65), Color.rgb(255, 220, 235))
            "green" -> intArrayOf(
                Color.rgb(150, 230, 160), Color.rgb(30, 140, 60),
                Color.rgb(15, 85, 40), Color.rgb(210, 245, 215))
            else -> intArrayOf(
                Color.rgb(79, 216, 192), Color.rgb(0, 125, 110),
                Color.rgb(0, 80, 74), Color.rgb(190, 245, 235))
        }
        if (light) {
            surface = Color.rgb(247, 250, 248)
            container = Color.rgb(238, 243, 240)
            containerHigh = Color.rgb(228, 235, 231)
            containerHighest = Color.rgb(216, 226, 220)
            onSurface = Color.rgb(24, 32, 29)
            onVariant = Color.rgb(70, 84, 78)
            primary = colors[1]
            primaryContainer = colors[3]
            onPrimaryContainer = colors[2]
            secondaryContainer = Color.rgb(220, 232, 226)
            onSecondaryContainer = Color.rgb(35, 55, 48)
        } else {
            surface = Color.rgb(14, 21, 19)
            container = Color.rgb(27, 36, 33)
            containerHigh = Color.rgb(37, 48, 44)
            containerHighest = Color.rgb(46, 54, 51)
            onSurface = Color.rgb(222, 228, 224)
            onVariant = Color.rgb(191, 201, 197)
            primary = colors[0]
            primaryContainer = colors[2]
            onPrimaryContainer = Color.rgb(235, 250, 246)
            secondaryContainer = Color.rgb(58, 74, 70)
            onSecondaryContainer = Color.rgb(210, 232, 226)
        }
    }
}

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private var allItems: List<MediaItem> = emptyList()
    private var tab = 0
    private lateinit var pageHost: FrameLayout
    private lateinit var overlayHost: FrameLayout
    private val navItems = ArrayList<LinearLayout>()
    private var localBucket: String? = null
    private var tgStatusText: TextView? = null
    private var tgDiagText: TextView? = null
    private var tgCodeRow: LinearLayout? = null
    private var tgPasswordRow: LinearLayout? = null
    private var tgDestinationRow: LinearLayout? = null
    private var backupPassword: String = ""
    private var webdavEntries: List<WebDavEntry> = emptyList()
    private var webdavLoadedFor: String = ""
    private var webdavLoadingFor: String = ""
    private var webdavError: String = ""
    private lateinit var selectionHost: FrameLayout
    private lateinit var navBarView: View
    private var bottomInset = 0
    // Multiselección: 0 local, 1 Telegram, 2 WebDAV.
    private var selKind = -1
    private var selStorage: CloudStorage? = null
    private val selLocal = LinkedHashSet<Long>()
    private val selCloud = LinkedHashMap<String, CloudItem>()
    private var selScopeLocal: List<MediaItem> = emptyList()
    private var selScopeCloud: List<CloudItem> = emptyList()
    private var pendingTelegramDelete: List<TelegramEntry> = emptyList()
    private var pendingMapUri: Uri? = null
    private var pendingMapName: String = ""
    private var autoSyncChecked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("wdfotos", Context.MODE_PRIVATE)
        C.load(this)
        val root = FrameLayout(this).apply { setBackgroundColor(C.surface) }
        pageHost = FrameLayout(this)
        root.addView(pageHost, match())
        val navBar = buildNavBar()
        navBarView = navBar
        val navParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(64), Gravity.BOTTOM
        ).apply { setMargins(dp(28), 0, dp(28), dp(12)) }
        root.addView(navBar, navParams)
        overlayHost = FrameLayout(this).apply { visibility = View.GONE }
        root.addView(overlayHost, match())
        selectionHost = FrameLayout(this).apply { visibility = View.GONE }
        root.addView(selectionHost, match())
        // Edge-to-edge (targetSdk 36): la cabecera queda bajo la
        // cortinilla y la píldora bajo los botones de Android si no
        // se aplican los insets de barras del sistema.
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
            )
            pageHost.setPadding(0, bars.top, 0, 0)
            overlayHost.setPadding(0, bars.top, 0, bars.bottom)
            bottomInset = bars.bottom
            if (isSelecting()) showSelectionBar()
            navParams.bottomMargin = dp(12) + bars.bottom
            navBar.layoutParams = navParams
            insets
        }
        setContentView(root)
        root.requestApplyInsets()
        TelegramIndex.load(this)
        TdTelegram.addListener {
            runOnUiThread {
                refreshTelegramStatus()
                if (tab == 2 && overlayHost.visibility != View.VISIBLE) showTab(2)
            }
        }
        if (TelegramSettings.clientConfigured(this)) TdTelegram.start(this)
        // Réplica automática del índice de Telegram en WebDAV.
        WebDavService.syncReplicaQuietly(this)
        AutoSync.schedule(this)
        showTab(0)
        if (hasPermission()) loadGallery() else requestPermissions(requiredPermissions(), 1)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 91) {
            val uri = pendingMapUri
            val name = pendingMapName
            pendingMapUri = null
            pendingMapName = ""
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED &&
                uri != null
            ) {
                showOnMap(uri, name, isLocal = true)
            } else {
                toast(getString(R.string.map_no_gps_permission))
            }
            return
        }
        if (hasPermission()) loadGallery() else showTab(tab)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 78) {
            val pending = pendingTelegramDelete
            pendingTelegramDelete = emptyList()
            if (resultCode == RESULT_OK) {
                val deletedLocal = selLocal.size
                clearSelection()
                if (pending.isNotEmpty()) {
                    runTelegram {
                        var deleted = 0
                        var failed = 0
                        for (entry in pending) {
                            if (TelegramService.deleteEntry(this, entry)) deleted++
                            else failed++
                        }
                        TelegramIndex.load(this)
                        WebDavService.syncReplicaQuietly(this)
                        getString(R.string.deleted_count, deleted, failed) +
                            " · Telegram"
                    }
                } else {
                    toast(getString(R.string.deleted_count, deletedLocal, 0))
                }
                loadGallery()
            } else {
                toast(getString(R.string.swipe_delete_cancelled))
            }
            return
        }
        if (requestCode == 90) {
            if (resultCode == RESULT_OK && data != null) {
                val savedUri = data.getStringExtra(ImageEditorActivity.RESULT_URI)
                if (savedUri != null) {
                    loadGallery()
                    val upload = data.getStringExtra(ImageEditorActivity.RESULT_UPLOAD)
                    if (upload == ImageEditorActivity.UPLOAD_SELECTED ||
                        upload == ImageEditorActivity.UPLOAD_TELEGRAM
                    ) {
                        val item = MediaItem(
                            id = try {
                                android.content.ContentUris.parseId(Uri.parse(savedUri))
                            } catch (e: Exception) {
                                -System.currentTimeMillis()
                            },
                            uri = Uri.parse(savedUri),
                            name = data.getStringExtra(ImageEditorActivity.RESULT_NAME) ?: "",
                            isVideo = false,
                            dateAdded = System.currentTimeMillis() / 1000,
                            sizeBytes = data.getLongExtra(
                                ImageEditorActivity.RESULT_SIZE, 0L
                            ),
                            durationMs = 0,
                            mimeType = data.getStringExtra(
                                ImageEditorActivity.RESULT_MIME
                            ) ?: "image/jpeg",
                            bucket = "wdFotos"
                        )
                        if (upload == ImageEditorActivity.UPLOAD_TELEGRAM) {
                            uploadToTelegram(listOf(item), onlyNew = false)
                        } else {
                            uploadToSelectedCloud(listOf(item), onlyNew = false)
                        }
                    }
                }
            }
            return
        }
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            41 -> {
                val password = backupPassword
                backupPassword = ""
                runBackup {
                    val bytes = WdFotosBackup.exportBytes(this, password)
                    contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: throw Exception("No se pudo escribir el archivo")
                    getString(R.string.backup_done)
                }
            }
            42 -> askBackupPassword { password ->
                runBackup {
                    val bytes = contentResolver.openInputStream(uri)?.use {
                        it.readBytes()
                    } ?: throw Exception("No se pudo leer el archivo")
                    WdFotosBackup.importBytes(this, bytes, password)
                    TelegramIndex.load(this)
                    runOnUiThread { showTab(tab) }
                    getString(R.string.backup_imported)
                }
            }
        }
    }

    private fun runBackup(work: () -> String) {
        val progress = AlertDialog.Builder(this)
            .setTitle(R.string.backup_password)
            .setMessage("…")
            .setCancelable(false)
            .create()
        progress.show()
        Executors.newSingleThreadExecutor().execute {
            val message = try {
                work()
            } catch (e: Exception) {
                getString(R.string.backup_failed) + ": " + (e.message ?: e.toString())
            }
            runOnUiThread {
                progress.dismiss()
                toast(message)
                refreshTelegramStatus()
            }
        }
    }

    private fun askBackupPassword(onPassword: (String) -> Unit) {
        val input = EditText(this).apply {
            hint = getString(R.string.backup_password)
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(text(getString(R.string.backup_warning), 14f, C.onVariant))
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.backup_password)
            .setView(box)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("OK") { _, _ ->
                val password = input.text.toString()
                if (password.isNotEmpty()) onPassword(password)
            }
            .show()
    }

    private fun openSwipeLocal(items: List<MediaItem>, title: String) {
        if (items.isEmpty()) {
            toast(getString(R.string.no_local_photos))
            return
        }
        SwipeActivity.localItems = items.sortedBy { it.dateAdded }
        SwipeActivity.titleText = title
        startActivity(Intent(this, SwipeActivity::class.java))
    }

    private fun openSwipeCloud() {
        val storages = CloudStorages.load(this)
        val selected = CloudStorages.selected(this, storages)
        if (selected == null) {
            toast(getString(R.string.no_storages))
            openStorageSettings()
            return
        }
        if (selected.isTelegram) {
            TelegramIndex.load(this)
            if (TelegramIndex.entries.isEmpty()) {
                toast(getString(R.string.tg_no_entries))
                return
            }
            SwipeActivity.cloudEntries = TelegramIndex.entries
                .filter {
                    when (mediaFilter(2)) {
                        "images" -> !it.isVideo
                        "videos" -> it.isVideo
                        else -> true
                    }
                }
                .sortedBy { it.date }
            SwipeActivity.titleText =
                getString(R.string.swipe_delete) + " · Telegram"
            startActivity(Intent(this, SwipeActivity::class.java).apply {
                putExtra(SwipeActivity.EXTRA_CLOUD, true)
            })
            return
        }
        fun open(entries: List<WebDavEntry>) {
            if (entries.isEmpty()) {
                toast(getString(R.string.webdav_no_entries))
                return
            }
            SwipeActivity.webdavEntries = entries
                .filter {
                    when (mediaFilter(2)) {
                        "images" -> !it.isVideo
                        "videos" -> it.isVideo
                        else -> true
                    }
                }
                .sortedBy { it.dateMillis }
            SwipeActivity.webdavStorage = selected
            SwipeActivity.titleText =
                getString(R.string.swipe_delete) + " · " + selected.name
            startActivity(Intent(this, SwipeActivity::class.java).apply {
                putExtra(SwipeActivity.EXTRA_WEBDAV, true)
            })
        }
        if (webdavLoadedFor == selected.id) {
            open(webdavEntries)
        } else {
            val progress = AlertDialog.Builder(this)
                .setMessage(R.string.webdav_loading)
                .setCancelable(false)
                .create()
            progress.show()
            Executors.newSingleThreadExecutor().execute {
                try {
                    val entries = WebDavService.listEntries(this, selected)
                    runOnUiThread {
                        progress.dismiss()
                        webdavEntries = entries
                        webdavLoadedFor = selected.id
                        open(entries)
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        progress.dismiss()
                        toast(e.message ?: e.toString())
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (hasPermission()) loadGallery()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            isSelecting() -> clearSelection()
            overlayHost.visibility == View.VISIBLE -> closeOverlay()
            else -> super.onBackPressed()
        }
    }

    private fun requiredPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO
        ) else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    private fun hasPermission(): Boolean = requiredPermissions().any {
        checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    private fun loadGallery() {
        Executors.newSingleThreadExecutor().execute {
            val items = try { MediaRepository.load(this) } catch (e: Exception) { emptyList() }
            runOnUiThread {
                allItems = items
                showTab(tab)
                if (!autoSyncChecked) {
                    autoSyncChecked = true
                    AutoSync.runIfDueAsync(this)
                }
            }
        }
    }

    // ---------- Barra inferior flotante en píldora, como en pho ----------

    private fun buildNavBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = rounded(C.containerHighest, 32, alpha = 235)
            elevation = dp(8).toFloat()
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        val defs = listOf(
            R.drawable.ic_home to R.string.tab_home,
            R.drawable.ic_phone to R.string.tab_local,
            R.drawable.ic_cloud to R.string.tab_cloud,
            R.drawable.ic_cloud_sync to R.string.tab_sync
        )
        defs.forEachIndexed { index, (icon, label) ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(7), dp(14), dp(7))
                isClickable = true
                focusable(this)
                setOnClickListener {
                    if (index != tab) clearSelection()
                    showTab(index)
                }
            }
            item.addView(ImageView(this).apply {
                setImageResource(icon)
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            })
            item.addView(TextView(this).apply {
                text = getString(label)
                textSize = 11f
                gravity = Gravity.CENTER
            })
            navItems.add(item)
            bar.addView(item, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ))
        }
        return bar
    }

    private fun refreshNav() {
        navItems.forEachIndexed { index, item ->
            val selected = index == tab
            item.background = if (selected) rounded(C.primaryContainer, 28) else null
            val color = if (selected) C.onPrimaryContainer else C.onVariant
            (item.getChildAt(0) as ImageView).setColorFilter(color)
            (item.getChildAt(1) as TextView).apply {
                setTextColor(color)
                typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
        }
    }

    private fun showTab(index: Int) {
        tab = index
        refreshNav()
        pageHost.removeAllViews()
        val page = when (index) {
            0 -> homePage()
            1 -> galleryPage(local = true)
            2 -> galleryPage(local = false)
            else -> syncPage()
        }
        pageHost.addView(page, match())
    }

    // ---------- Piezas comunes ----------

    private fun match() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
    )

    private fun dp(v: Int): Int =
        (v * resources.displayMetrics.density *
            if (C.tvMode) 1.35f else 1f).toInt()

    // Foco D-pad Android TV: enfocable y borde de acento al enfocar.
    private fun focusable(view: View): View {
        view.isFocusable = true
        view.isFocusableInTouchMode = false
        if (C.tvMode) {
            view.setOnFocusChangeListener { v, hasFocus ->
                v.alpha = if (hasFocus) 1f else 0.82f
                v.scaleX = if (hasFocus) 1.04f else 1f
                v.scaleY = if (hasFocus) 1.04f else 1f
            }
        }
        return view
    }

    private fun rounded(color: Int, radiusDp: Int, alpha: Int = 255): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color)))
        }

    private fun text(s: String, size: Float, color: Int = C.onSurface, bold: Boolean = false) =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun iconButton(icon: Int, tint: Int = C.onSurface, size: Int = 24): ImageView =
        ImageView(this).apply {
            setImageResource(icon)
            setColorFilter(tint)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(dp(size + 20), dp(size + 20))
            isClickable = true
            focusable(this)
        }

    private fun logoBar(actions: List<View>): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(70)
            )
        }
        bar.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_logo)
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
        })
        bar.addView(TextView(this).apply {
            text = "wdFotos"
            textSize = 30f
            setTextColor(C.onSurface)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = -0.02f
            setPadding(dp(10), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        actions.forEach { bar.addView(it) }
        return bar
    }

    private fun sectionTitle(s: String): View = text(s, 22f, bold = true).apply {
        setPadding(dp(16), dp(20), dp(16), dp(8))
    }

    private fun thumbCell(
        item: MediaItem, width: Int, height: Int,
        siblings: List<MediaItem> = listOf(item)
    ): View {
        lateinit var badge: View
        val cell = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(width, height)
            background = rounded(C.containerHighest, 14)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(14).toFloat())
                }
            }
            isClickable = true
            focusable(this)
            setOnClickListener {
                if (isSelecting()) {
                    toggleLocalSelection(item, siblings, badge)
                } else {
                    openViewer(item, siblings)
                }
            }
            setOnLongClickListener {
                if (isSelecting()) {
                    toggleLocalSelection(item, siblings, badge)
                } else {
                    thumbMenu(it, item, siblings)
                }
                true
            }
        }
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            tag = item.id
        }
        cell.addView(image, match())
        if (item.isVideo) {
            val duration = formatDuration(item.durationMs)
            cell.addView(TextView(this).apply {
                text = if (duration.isEmpty()) "▶" else "▶ $duration"
                textSize = 12f
                setTextColor(Color.WHITE)
                background = rounded(Color.BLACK, 8, alpha = 140)
                setPadding(dp(6), dp(2), dp(6), dp(2))
            }, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END
            ).apply { setMargins(0, 0, dp(6), dp(6)) })
        }
        badge = selectionBadge("local:${item.id}", selKind == 0 && selLocal.contains(item.id))
        cell.addView(badge)
        Thumbnails.load(this, item) { bitmap ->
            if (image.tag == item.id && bitmap != null) image.setImageBitmap(bitmap)
        }
        return cell
    }

    private fun selectionBadge(key: String, selected: Boolean): View =
        TextView(this).apply {
            text = "✓"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            background = rounded(C.primaryContainer, 16)
            tag = "selbadge:$key"
            visibility = if (selected) View.VISIBLE else View.GONE
            layoutParams = FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP or Gravity.START)
                .apply { setMargins(dp(6), dp(6), 0, 0) }
        }

    private fun openViewer(item: MediaItem, siblings: List<MediaItem>) {
        val list = siblings.ifEmpty { listOf(item) }
        ViewerActivity.pages = list.map { media ->
            ViewerPage(
                uri = media.uri.toString(),
                name = media.name,
                isVideo = media.isVideo,
                size = media.sizeBytes,
                dateSeconds = media.dateAdded,
                mime = media.mimeType,
                cloud = "",
                info = listOf(
                    if (media.bucket.isNotEmpty()) "Álbum: ${media.bucket}" else "",
                    if (media.isVideo && media.durationMs > 0) {
                        "Duración: ${formatDuration(media.durationMs)}"
                    } else {
                        ""
                    }
                ).filter { it.isNotEmpty() }.joinToString("\n"),
                ref = media.id.toString()
            )
        }
        ViewerActivity.startIndex =
            list.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
        ViewerActivity.pageLoader = null
        ViewerActivity.fullPageLoader = null
        WdfStreamServer.closeCurrent()
        startActivity(Intent(this, ViewerActivity::class.java).apply {
            putExtra(ViewerActivity.EXTRA_URI, item.uri.toString())
            putExtra(ViewerActivity.EXTRA_NAME, item.name)
            putExtra(ViewerActivity.EXTRA_VIDEO, item.isVideo)
            putExtra(ViewerActivity.EXTRA_SIZE, item.sizeBytes)
            putExtra(ViewerActivity.EXTRA_DATE, item.dateAdded)
            putExtra(ViewerActivity.EXTRA_MIME, item.mimeType)
        })
    }

    private fun thumbMenu(
        anchor: View, item: MediaItem, siblings: List<MediaItem>
    ) {
        val pinned = pinnedIds().contains(item.id)
        PopupMenu(this, anchor).apply {
            menu.add(0, 10, 0, R.string.select)
            menu.add(0, 1, 1, if (pinned) R.string.unpin else R.string.pin)
            menu.add(0, 2, 2, R.string.add_to_album)
            menu.add(0, 3, 3, R.string.share)
            menu.add(0, 11, 4, R.string.edit)
            menu.add(0, 12, 5, R.string.copy_clipboard)
            menu.add(0, 13, 6, R.string.show_on_map)
            menu.add(0, 14, 7, R.string.resize)
            menu.add(0, 15, 8, R.string.properties)
            menu.add(0, 16, 9, R.string.delete_exif)
            menu.add(0, 6, 8, R.string.encrypt)
            menu.add(0, 5, 9, R.string.upload_cloud)
            menu.add(0, 4, 10, R.string.upload_telegram)
            menu.add(0, 7, 11, R.string.delete_device)
            menu.add(0, 8, 12, R.string.delete_also_telegram)
            setOnMenuItemClickListener { mi ->
                when (mi.itemId) {
                    10 -> startLocalSelection(item, siblings)
                    1 -> { togglePin(item.id); showTab(tab) }
                    2 -> addToAlbumDialog(item)
                    3 -> share(item)
                    11 -> localImageAction(item) { uri, name, mime, _, _ ->
                        launchEditor(uri, name, mime)
                    }
                    12 -> localImageAction(item) { _, name, _, copyUri, _ ->
                        copyToClipboard(copyUri, name)
                    }
                    13 -> localImageAction(item) { uri, name, _, _, isLocal ->
                        showOnMap(uri, name, isLocal)
                    }
                    14 -> localImageAction(item) { uri, name, mime, _, _ ->
                        resizeDialog(uri, name, mime)
                    }
                    15 -> localImageAction(item) { uri, name, mime, _, _ ->
                        propertiesDialog(uri, name, mime, item.sizeBytes)
                    }
                    16 -> localImageAction(item) { uri, name, mime, _, _ ->
                        confirmDeleteExif(uri, name, mime)
                    }
                    6 -> {
                        startLocalSelection(item, siblings)
                        encryptSelected()
                    }
                    5 -> uploadToSelectedCloud(listOf(item), onlyNew = false)
                    4 -> uploadToTelegram(listOf(item), onlyNew = false)
                    7 -> {
                        startLocalSelection(item, siblings)
                        confirmDeleteLocal(alsoTelegram = false)
                    }
                    8 -> {
                        startLocalSelection(item, siblings)
                        confirmDeleteLocal(alsoTelegram = true)
                    }
                }
                true
            }
            show()
        }
    }

    private fun share(item: MediaItem) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = item.mimeType
            putExtra(Intent.EXTRA_STREAM, item.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, getString(R.string.share)))
    }

    private fun toastPhase(phase: Int) {
        Toast.makeText(this, getString(R.string.phase_pending, phase), Toast.LENGTH_LONG).show()
    }

    // ---------- Multiselección (Local, Nube, Inicio, álbumes) ----------

    private fun isSelecting(): Boolean =
        (selKind == 0 && selLocal.isNotEmpty()) ||
            (selKind > 0 && selCloud.isNotEmpty())

    private fun selectedCount(): Int =
        if (selKind == 0) selLocal.size else selCloud.size

    private fun clearSelectionVisuals(root: View) {
        if (root.tag is String && (root.tag as String).startsWith("selbadge:")) {
            root.visibility = View.GONE
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) clearSelectionVisuals(root.getChildAt(i))
        }
    }

    private fun refreshSelectionVisuals(root: View) {
        val tag = root.tag as? String
        if (tag != null && tag.startsWith("selbadge:")) {
            val key = tag.removePrefix("selbadge:")
            val selected = when {
                key.startsWith("local:") ->
                    selKind == 0 && selLocal.contains(key.removePrefix("local:").toLongOrNull())
                else -> selKind > 0 && selCloud.containsKey(key)
            }
            root.visibility = if (selected) View.VISIBLE else View.GONE
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) refreshSelectionVisuals(root.getChildAt(i))
        }
    }

    private fun clearSelection() {
        selKind = -1
        selStorage = null
        selLocal.clear()
        selCloud.clear()
        if (::selectionHost.isInitialized) {
            selectionHost.visibility = View.GONE
            selectionHost.removeAllViews()
        }
        if (::navBarView.isInitialized) navBarView.visibility = View.VISIBLE
        window?.decorView?.let { clearSelectionVisuals(it) }
    }

    private fun startLocalSelection(item: MediaItem, siblings: List<MediaItem>) {
        if (selKind != 0) {
            clearSelection()
            selKind = 0
        }
        selScopeLocal = siblings
        selLocal.add(item.id)
        showSelectionBar()
        window?.decorView?.let { refreshSelectionVisuals(it) }
    }

    private fun toggleLocalSelection(
        item: MediaItem, siblings: List<MediaItem>, badge: View
    ) {
        if (selKind != 0) {
            clearSelection()
            selKind = 0
        }
        selScopeLocal = siblings
        if (selLocal.contains(item.id)) selLocal.remove(item.id) else selLocal.add(item.id)
        badge.visibility = if (selLocal.contains(item.id)) View.VISIBLE else View.GONE
        if (selLocal.isEmpty()) clearSelection() else showSelectionBar()
    }

    private fun cloudKey(item: CloudItem): String =
        item.telegram?.key ?: ("webdav:" + (item.webdav?.path ?: ""))

    private fun startCloudSelection(
        storage: CloudStorage, item: CloudItem, siblings: List<CloudItem>
    ) {
        val kind = if (storage.isTelegram) 1 else 2
        if (selKind != kind || selStorage?.id != storage.id) {
            clearSelection()
            selKind = kind
            selStorage = storage
        }
        selScopeCloud = siblings
        selCloud[cloudKey(item)] = item
        showSelectionBar()
        window?.decorView?.let { refreshSelectionVisuals(it) }
    }

    private fun toggleCloudSelection(
        storage: CloudStorage, item: CloudItem, siblings: List<CloudItem>, badge: View
    ) {
        val kind = if (storage.isTelegram) 1 else 2
        if (selKind != kind || selStorage?.id != storage.id) {
            clearSelection()
            selKind = kind
            selStorage = storage
        }
        selScopeCloud = siblings
        val key = cloudKey(item)
        if (selCloud.containsKey(key)) selCloud.remove(key) else selCloud[key] = item
        badge.visibility = if (selCloud.containsKey(key)) View.VISIBLE else View.GONE
        if (selCloud.isEmpty()) clearSelection() else showSelectionBar()
    }

    private fun selectedLocalItems(): List<MediaItem> =
        (selScopeLocal + allItems).distinctBy { it.id }
            .filter { selLocal.contains(it.id) }

    private fun selectionAction(label: String, onClick: () -> Unit): View =
        TextView(this).apply {
            text = label
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(C.onPrimaryContainer)
            background = rounded(C.primaryContainer, 18)
            setPadding(dp(14), dp(9), dp(14), dp(9))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(8) }
        }

    // Hoja inferior de acciones como en pho: aparece al seleccionar y
    // desaparece al cerrar o al terminar la acción; nunca queda fija.
    private fun showSelectionBar() {
        if (!isSelecting()) {
            selectionHost.visibility = View.GONE
            navBarView.visibility = View.VISIBLE
            return
        }
        navBarView.visibility = View.GONE
        selectionHost.removeAllViews()
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(C.containerHigh, 24)
            elevation = dp(10).toFloat()
            setPadding(dp(14), dp(8), dp(14), dp(12))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(text(
            getString(R.string.selected_count, selectedCount()), 16f, bold = true
        ), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(text(getString(R.string.select_all), 14f, C.primary).apply {
            setPadding(dp(10), dp(6), dp(10), dp(6))
            isClickable = true
            setOnClickListener { selectAllInScope() }
        })
        header.addView(text("✕", 18f).apply {
            setPadding(dp(10), dp(6), dp(10), dp(6))
            isClickable = true
            setOnClickListener { clearSelection() }
        })
        bar.addView(header)
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        actions.addView(selectionAction(getString(R.string.share)) { shareSelected() })
        actions.addView(selectionAction(getString(R.string.encrypt)) { encryptSelected() })
        actions.addView(selectionAction(getString(R.string.compress)) { compressSelected() })
        actions.addView(selectionAction(getString(R.string.edit)) {
            withSingleSelectedImage { uri, name, mime, _, _ ->
                launchEditor(uri, name, mime)
            }
        })
        actions.addView(selectionAction(getString(R.string.copy_clipboard)) {
            withSingleSelectedImage { _, name, _, copyUri, _ ->
                copyToClipboard(copyUri, name)
            }
        })
        actions.addView(selectionAction(getString(R.string.show_on_map)) {
            withSingleSelectedImage { uri, name, _, _, isLocal ->
                showOnMap(uri, name, isLocal)
            }
        })
        actions.addView(selectionAction(getString(R.string.resize)) {
            withSingleSelectedImage { uri, name, mime, _, _ ->
                resizeDialog(uri, name, mime)
            }
        })
        actions.addView(selectionAction(getString(R.string.properties)) {
            withSingleSelectedImage { uri, name, mime, _, _ ->
                propertiesDialog(uri, name, mime, 0L)
            }
        })
        actions.addView(selectionAction(getString(R.string.delete_exif)) {
            withSingleSelectedImage { uri, name, mime, _, _ ->
                confirmDeleteExif(uri, name, mime)
            }
        })
        when (selKind) {
            0 -> {
                actions.addView(selectionAction(getString(R.string.delete)) {
                    confirmDeleteLocal(alsoTelegram = false)
                })
                actions.addView(selectionAction(getString(R.string.delete_also_telegram)) {
                    confirmDeleteLocal(alsoTelegram = true)
                })
                actions.addView(selectionAction(getString(R.string.upload)) {
                    val items = selectedLocalItems()
                    clearSelection()
                    uploadToSelectedCloud(items, onlyNew = false)
                })
                actions.addView(selectionAction(getString(R.string.upload_telegram)) {
                    val items = selectedLocalItems()
                    clearSelection()
                    uploadToTelegram(items, onlyNew = false)
                })
            }
            1 -> {
                actions.addView(selectionAction(getString(R.string.delete_from_telegram)) {
                    confirmDeleteCloud()
                })
            }
            2 -> {
                actions.addView(selectionAction(getString(R.string.delete_from_webdav)) {
                    confirmDeleteCloud()
                })
                actions.addView(selectionAction(getString(R.string.delete_also_telegram)) {
                    confirmDeleteCloud(alsoTelegram = true)
                })
            }
        }
        bar.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(actions)
        })
        selectionHost.addView(bar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ).apply { setMargins(dp(10), 0, dp(10), dp(10) + bottomInset) })
        selectionHost.visibility = View.VISIBLE
    }

    private fun selectAllInScope() {
        if (selKind == 0) {
            selScopeLocal.forEach { selLocal.add(it.id) }
        } else {
            selScopeCloud.forEach { selCloud[cloudKey(it)] = it }
        }
        showSelectionBar()
        window?.decorView?.let { refreshSelectionVisuals(it) }
    }

    private fun shareUris(uris: List<Uri>, mime: String) {
        if (uris.isEmpty()) return
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uris.first())
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = mime
                putParcelableArrayListExtra(
                    Intent.EXTRA_STREAM, ArrayList(uris)
                )
            }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(intent, getString(R.string.share)))
    }

    // Descarga los seleccionados de nube a caché (descifrados).
    private fun downloadSelectedCloud(
        onProgress: (Int, Int) -> Unit
    ): List<File> {
        val storage = selStorage ?: return emptyList()
        val items = selCloud.values.toList()
        val files = ArrayList<File>()
        items.forEachIndexed { index, item ->
            onProgress(index, items.size)
            val file = when {
                item.telegram != null ->
                    TelegramService.downloadEntry(this, item.telegram) { _, _ -> }
                item.webdav != null ->
                    WebDavService.downloadEntry(this, storage, item.webdav)
                else -> null
            }
            if (file != null) files.add(file)
        }
        onProgress(items.size, items.size)
        return files
    }

    private fun runSelectionWork(
        title: String,
        work: (onProgress: (Int, Int) -> Unit) -> List<File>,
        after: (List<File>) -> Unit
    ) {
        val progress = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(getString(R.string.preparing, 0, selectedCount()))
            .setCancelable(false)
            .create()
        progress.show()
        Executors.newSingleThreadExecutor().execute {
            try {
                val files = work { done, total ->
                    runOnUiThread {
                        progress.setMessage(getString(R.string.preparing, done, total))
                    }
                }
                runOnUiThread {
                    progress.dismiss()
                    after(files)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    progress.dismiss()
                    toast(e.message ?: e.toString())
                }
            }
        }
    }

    private fun shareSelected() {
        if (selKind == 0) {
            val items = selectedLocalItems()
            shareUris(items.map { it.uri }, if (items.size == 1) items[0].mimeType else "*/*")
            return
        }
        runSelectionWork(getString(R.string.share), { onProgress ->
            downloadSelectedCloud(onProgress)
        }) { files ->
            shareUris(files.map { ShareProvider.uriFor(it) }, "*/*")
        }
    }

    // Cifrar: WDF1 con la contraseña de ajustes y compartir los .aes.
    private fun encryptSelected() {
        val password = TelegramSettings.encryptionPassword(this)
        if (password.isEmpty()) {
            toast(getString(R.string.encrypt_no_password))
            openTelegram()
            return
        }
        val localItems = if (selKind == 0) selectedLocalItems() else emptyList()
        runSelectionWork(getString(R.string.encrypt), { onProgress ->
            val dir = File(cacheDir, "selection_encrypted").apply { mkdirs() }
            val sources: List<Pair<String, () -> java.io.InputStream?>> =
                if (selKind == 0) {
                    localItems.map { item ->
                        item.name to { contentResolver.openInputStream(item.uri) }
                    }
                } else {
                    downloadSelectedCloud(onProgress).map { file ->
                        file.name to { file.inputStream() }
                    }
                }
            val out = ArrayList<File>()
            sources.forEachIndexed { index, (name, open) ->
                onProgress(index, sources.size)
                val safe = name.replace('/', '_').ifEmpty { "archivo" }
                val target = File(dir, "$safe.aes")
                val input = open() ?: throw Exception("No se pudo leer $name")
                input.use { stream ->
                    target.outputStream().use { output ->
                        WdfCrypto.encryptStream(stream, output, password)
                    }
                }
                out.add(target)
            }
            onProgress(sources.size, sources.size)
            out
        }) { files ->
            shareUris(files.map { ShareProvider.uriFor(it) }, "application/octet-stream")
        }
    }


    private fun compressSelected() {
        val preset = ImageCompression.preset(this)
        if (preset.isOriginal) {
            AlertDialog.Builder(this)
                .setTitle(R.string.compression)
                .setMessage(R.string.compression_original_chosen)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.settings) { _, _ ->
                    openCompressionSettings()
                }
                .show()
            return
        }
        val localItems = if (selKind == 0) selectedLocalItems() else emptyList()
        val cloudItems = if (selKind == 0) emptyList() else selCloud.values.toList()
        val total = if (selKind == 0) localItems.size else cloudItems.size
        val progress = AlertDialog.Builder(this)
            .setTitle(R.string.compress)
            .setMessage(getString(R.string.compression_progress, 0, total))
            .setCancelable(false)
            .create()
        progress.show()
        Executors.newSingleThreadExecutor().execute {
            var doneImages = 0
            var skippedVideos = 0
            var noImprovement = 0
            var failed = 0
            var before = 0L
            var after = 0L
            val details = ArrayList<String>()
            try {
                if (selKind == 0) {
                    localItems.forEachIndexed { index, item ->
                        runOnUiThread {
                            progress.setMessage(
                                getString(R.string.compression_progress, index, total)
                            )
                        }
                        if (item.isVideo) {
                            skippedVideos++
                        } else {
                            try {
                                val result = ImageCompression.compressToGallery(
                                    this, item.name, item.sizeBytes,
                                    { contentResolver.openInputStream(item.uri) },
                                    preset
                                )
                                if (result == null) {
                                    noImprovement++
                                } else {
                                    doneImages++
                                    before += item.sizeBytes
                                    after += result.sizeBytes
                                    details.add(
                                        item.name + ": " + formatSize(item.sizeBytes) +
                                            " → " + formatSize(result.sizeBytes)
                                    )
                                }
                            } catch (e: Exception) {
                                failed++
                            }
                        }
                    }
                } else {
                    val storage = selStorage
                    cloudItems.forEachIndexed { index, item ->
                        runOnUiThread {
                            progress.setMessage(
                                getString(R.string.compression_progress, index, total)
                            )
                        }
                        val isVideo = item.telegram?.isVideo == true ||
                            item.webdav?.isVideo == true
                        if (isVideo) {
                            skippedVideos++
                        } else {
                            try {
                                val file = when {
                                    item.telegram != null -> TelegramService.downloadEntry(
                                        this, item.telegram
                                    ) { _, _ -> }
                                    item.webdav != null && storage != null ->
                                        WebDavService.downloadEntry(
                                            this, storage, item.webdav
                                        )
                                    else -> null
                                } ?: throw Exception("Sin archivo")
                                val name = item.telegram?.name
                                    ?: item.webdav?.name ?: file.name
                                val result = ImageCompression.compressToGallery(
                                    this, name, file.length(),
                                    { file.inputStream() }, preset
                                )
                                if (result == null) {
                                    noImprovement++
                                } else {
                                    doneImages++
                                    before += file.length()
                                    after += result.sizeBytes
                                    details.add(
                                        name + ": " + formatSize(file.length()) +
                                            " → " + formatSize(result.sizeBytes)
                                    )
                                }
                            } catch (e: Exception) {
                                failed++
                            }
                        }
                    }
                }
                runOnUiThread {
                    progress.dismiss()
                    clearSelection()
                    loadGallery()
                    val summary = getString(
                        R.string.compression_done, doneImages,
                        formatSize(before), formatSize(after),
                        skippedVideos, noImprovement, failed
                    )
                    AlertDialog.Builder(this)
                        .setTitle(R.string.compress)
                        .setMessage(
                            summary + if (details.isEmpty()) "" else
                                "\n\n" + details.take(12).joinToString("\n")
                        )
                        .setPositiveButton("OK", null)
                        .show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    progress.dismiss()
                    toast(e.message ?: e.toString())
                }
            }
        }
    }

    // ---------- Editar, copiar, mapa y redimensionar (una imagen) ----------
    // La misma hoja de selección sirve en Inicio, Local, Nube y
    // álbumes. En Nube primero se descarga y descifra con progreso;
    // los vídeos y la selección múltiple reciben un aviso claro.

    private fun localImageAction(
        item: MediaItem,
        action: (Uri, String, String, Uri, Boolean) -> Unit
    ) {
        if (item.isVideo) {
            toast(getString(R.string.action_video_not_image))
            return
        }
        action(item.uri, item.name, item.mimeType, item.uri, true)
    }

    private fun withSingleSelectedImage(
        action: (Uri, String, String, Uri, Boolean) -> Unit
    ) {
        if (selectedCount() != 1) {
            toast(getString(R.string.action_one_image))
            return
        }
        if (selKind == 0) {
            val item = selectedLocalItems().firstOrNull()
            if (item == null) {
                toast(getString(R.string.action_one_image))
                return
            }
            if (item.isVideo) {
                toast(getString(R.string.action_video_not_image))
                return
            }
            try {
                action(item.uri, item.name, item.mimeType, item.uri, true)
            } catch (e: Exception) {
                toast(e.message ?: getString(R.string.editor_open_error))
            }
            return
        }
        val storage = selStorage
        val item = selCloud.values.firstOrNull()
        if (storage == null || item == null) {
            toast(getString(R.string.action_one_image))
            return
        }
        val isVideo = item.telegram?.isVideo == true || item.webdav?.isVideo == true
        if (isVideo) {
            toast(getString(R.string.action_video_not_image))
            return
        }
        val name = item.telegram?.name ?: item.webdav?.name ?: ""
        val mime = item.telegram?.mimeType ?: item.webdav?.mimeType ?: "image/*"
        val progress = AlertDialog.Builder(this)
            .setTitle(name)
            .setMessage(
                getString(
                    if (storage.isTelegram) R.string.tg_downloading
                    else R.string.webdav_downloading
                )
            )
            .setCancelable(false)
            .create()
        progress.show()
        Executors.newSingleThreadExecutor().execute {
            try {
                val file = when {
                    item.telegram != null -> TelegramService.downloadEntry(
                        this, item.telegram
                    ) { received, total ->
                        runOnUiThread {
                            progress.setMessage(
                                getString(R.string.tg_downloading) + " " +
                                    formatSize(received) +
                                    if (total > 0) " / " + formatSize(total) else ""
                            )
                        }
                    }
                    item.webdav != null -> WebDavService.downloadEntry(
                        this, storage, item.webdav
                    ) { received ->
                        runOnUiThread {
                            progress.setMessage(
                                getString(R.string.webdav_downloading) + " " +
                                    formatSize(received) +
                                    if (item.webdav.size > 0) {
                                        " / " + formatSize(item.webdav.size)
                                    } else {
                                        ""
                                    }
                            )
                        }
                    }
                    else -> throw Exception(getString(R.string.error_open))
                }
                runOnUiThread {
                    progress.dismiss()
                    try {
                        action(
                            Uri.fromFile(file), name, mime,
                            ShareProvider.uriFor(file), false
                        )
                    } catch (e: Exception) {
                        toast(e.message ?: getString(R.string.editor_open_error))
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    progress.dismiss()
                    toast(e.message ?: e.toString())
                }
            }
        }
    }

    private fun launchEditor(uri: Uri, name: String, mime: String) {
        try {
            startActivityForResult(
                Intent(this, ImageEditorActivity::class.java).apply {
                    putExtra(ImageEditorActivity.EXTRA_URI, uri.toString())
                    putExtra(ImageEditorActivity.EXTRA_NAME, name)
                    putExtra(ImageEditorActivity.EXTRA_MIME, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                },
                90
            )
        } catch (e: Exception) {
            toast(getString(R.string.editor_open_error) + " " + (e.message ?: ""))
        }
    }

    private fun copyToClipboard(uri: Uri, name: String) {
        try {
            val clipboard = getSystemService(ClipboardManager::class.java)
            clipboard.setPrimaryClip(ClipData.newUri(contentResolver, name, uri))
            toast(getString(R.string.copied_clipboard))
        } catch (e: Exception) {
            toast(getString(R.string.copy_failed))
        }
    }

    // Mostrar en el mapa: coordenadas GPS del EXIF y geo: para la
    // aplicación de mapas del usuario. En local Android oculta la
    // ubicación sin el permiso ACCESS_MEDIA_LOCATION, así que se pide
    // en el momento y se reintenta al aceptarlo.
    private fun showOnMap(uri: Uri, name: String, isLocal: Boolean) {
        if (isLocal && Build.VERSION.SDK_INT >= 29 &&
            checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingMapUri = uri
            pendingMapName = name
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_MEDIA_LOCATION), 91
            )
            return
        }
        Executors.newSingleThreadExecutor().execute {
            val readUri = if (isLocal && Build.VERSION.SDK_INT >= 29) {
                try {
                    MediaStore.setRequireOriginal(uri)
                } catch (e: Exception) {
                    uri
                }
            } else {
                uri
            }
            val latLong = ImageEditSupport.exifLatLong {
                contentResolver.openInputStream(readUri)
            }
            runOnUiThread {
                if (latLong == null) {
                    AlertDialog.Builder(this)
                        .setTitle(R.string.show_on_map)
                        .setMessage(
                            if (isLocal) R.string.map_no_gps_permission
                            else R.string.map_no_gps
                        )
                        .setPositiveButton("OK", null)
                        .show()
                    return@runOnUiThread
                }
                val lat = "%.6f".format(Locale.US, latLong.first)
                val lon = "%.6f".format(Locale.US, latLong.second)
                toast(getString(R.string.map_coordinates, lat, lon))
                val label = Uri.encode(name.ifEmpty { "wdFotos" })
                val geo = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("geo:$lat,$lon?q=$lat,$lon($label)")
                )
                try {
                    startActivity(geo)
                } catch (e: ActivityNotFoundException) {
                    try {
                        startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse(
                                    "https://www.google.com/maps/search/?api=1&query=$lat,$lon"
                                )
                            )
                        )
                    } catch (e2: Exception) {
                        toast(getString(R.string.map_open_failed))
                    }
                }
            }
        }
    }

    // Ventana Propiedades como en wdgallery, con Eliminar el EXIF.
    private fun propertiesDialog(uri: Uri, name: String, mime: String, size: Long) {
        val progress = AlertDialog.Builder(this)
            .setTitle(R.string.properties)
            .setMessage(R.string.editor_loading)
            .setCancelable(false)
            .create()
        progress.show()
        Executors.newSingleThreadExecutor().execute {
            try {
                val props = ImageEditSupport.properties(this, uri, name, mime, size)
                runOnUiThread {
                    progress.dismiss()
                    AlertDialog.Builder(this)
                        .setTitle(R.string.properties)
                        .setView(ScrollView(this).apply {
                            addView(text(
                                props.lines.joinToString("\n") {
                                    it.first + ": " + it.second
                                }, 15f
                            ).apply {
                                setTextIsSelectable(true)
                                setPadding(dp(22), dp(14), dp(22), dp(8))
                            })
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.delete_exif) { _, _ ->
                            confirmDeleteExif(uri, name, mime)
                        }
                        .show()
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    progress.dismiss()
                    toast(e.message ?: getString(R.string.editor_open_error))
                }
            }
        }
    }

    private fun confirmDeleteExif(uri: Uri, name: String, mime: String) {
        AlertDialog.Builder(this)
            .setTitle(R.string.delete_exif)
            .setMessage(R.string.delete_exif_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.delete_exif) { _, _ ->
                val progress = AlertDialog.Builder(this)
                    .setTitle(R.string.delete_exif)
                    .setMessage(R.string.delete_exif_working)
                    .setCancelable(false)
                    .create()
                progress.show()
                Executors.newSingleThreadExecutor().execute {
                    try {
                        val saved = ImageEditSupport.stripExif(this, uri, name, mime)
                        runOnUiThread {
                            progress.dismiss()
                            clearSelection()
                            loadGallery()
                            AlertDialog.Builder(this)
                                .setTitle(R.string.delete_exif)
                                .setMessage(
                                    getString(R.string.delete_exif_done) + "\n" +
                                        saved.name + " · " + formatSize(saved.sizeBytes)
                                )
                                .setPositiveButton("OK", null)
                                .show()
                        }
                    } catch (e: Throwable) {
                        runOnUiThread {
                            progress.dismiss()
                            toast(e.message ?: getString(R.string.editor_open_error))
                        }
                    }
                }
            }
            .show()
    }

    // Redimensionar: ancho, alto y porcentaje sincronizados, con
    // proporción opcional. Guarda una copia nueva en Pictures/wdFotos
    // sin pisar el original y ofrece subirla.
    private fun resizeDialog(uri: Uri, name: String, mime: String) {
        val progress = AlertDialog.Builder(this)
            .setTitle(R.string.resize_title)
            .setMessage(R.string.editor_loading)
            .setCancelable(false)
            .create()
        progress.show()
        Executors.newSingleThreadExecutor().execute {
            val size = try {
                ImageEditSupport.orientedSize(this, uri, name)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                progress.dismiss()
                if (size == null) {
                    toast(getString(R.string.editor_open_error))
                } else {
                    showResizeDialog(uri, name, mime, size.first, size.second)
                }
            }
        }
    }

    private fun showResizeDialog(
        uri: Uri, name: String, mime: String, srcW: Int, srcH: Int
    ) {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        column.addView(text(
            getString(R.string.resize_current, srcW, srcH), 14f, C.onVariant
        ))
        fun numberField(labelRes: Int, initial: String, decimal: Boolean): EditText {
            column.addView(text(getString(labelRes), 13f, C.onVariant).apply {
                setPadding(0, dp(12), 0, 0)
            })
            val field = EditText(this).apply {
                setText(initial)
                inputType = InputType.TYPE_CLASS_NUMBER or
                    if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0
                setTextColor(C.onSurface)
                selectAll()
            }
            column.addView(field)
            return field
        }
        val widthField = numberField(R.string.resize_width, srcW.toString(), false)
        val heightField = numberField(R.string.resize_height, srcH.toString(), false)
        val percentField = numberField(R.string.resize_percent, "100", true)
        val keepRatio = Switch(this).apply {
            text = getString(R.string.resize_keep_ratio)
            isChecked = true
            setTextColor(C.onSurface)
            setPadding(0, dp(12), 0, 0)
        }
        column.addView(keepRatio)
        val presets = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        column.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(presets)
        })

        var updating = false
        fun setFields(width: Int, height: Int, percent: Double) {
            updating = true
            widthField.setText(width.toString())
            heightField.setText(height.toString())
            percentField.setText(
                if (percent == percent.toLong().toDouble()) {
                    percent.toLong().toString()
                } else {
                    "%.1f".format(Locale.US, percent)
                }
            )
            updating = false
        }
        fun watcher(onChange: (String) -> Unit) = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!updating) onChange(s?.toString() ?: "")
            }
        }
        widthField.addTextChangedListener(watcher { value ->
            val width = value.toIntOrNull() ?: return@watcher
            if (width <= 0) return@watcher
            val percent = width * 100.0 / srcW
            val height = if (keepRatio.isChecked) {
                (srcH * percent / 100.0).toInt().coerceAtLeast(1)
            } else {
                heightField.text.toString().toIntOrNull() ?: srcH
            }
            setFields(width, height, percent)
        })
        heightField.addTextChangedListener(watcher { value ->
            val height = value.toIntOrNull() ?: return@watcher
            if (height <= 0) return@watcher
            val percent = height * 100.0 / srcH
            val width = if (keepRatio.isChecked) {
                (srcW * percent / 100.0).toInt().coerceAtLeast(1)
            } else {
                widthField.text.toString().toIntOrNull() ?: srcW
            }
            setFields(width, height, percent)
        })
        percentField.addTextChangedListener(watcher { value ->
            val percent = value.replace(',', '.').toDoubleOrNull() ?: return@watcher
            if (percent <= 0) return@watcher
            setFields(
                (srcW * percent / 100.0).toInt().coerceAtLeast(1),
                (srcH * percent / 100.0).toInt().coerceAtLeast(1),
                percent
            )
        })
        for (preset in listOf(25, 50, 75, 100, 200)) {
            presets.addView(selectionAction("$preset%") {
                setFields(
                    (srcW * preset / 100.0).toInt().coerceAtLeast(1),
                    (srcH * preset / 100.0).toInt().coerceAtLeast(1),
                    preset.toDouble()
                )
            })
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.resize_title)
            .setView(ScrollView(this).apply { addView(column) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.resize_save_copy, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val width = widthField.text.toString().toIntOrNull() ?: 0
                val height = heightField.text.toString().toIntOrNull() ?: 0
                if (width !in 1..12000 || height !in 1..12000 ||
                    width.toLong() * height.toLong() > 50_000_000L
                ) {
                    toast(getString(R.string.resize_invalid))
                    return@setOnClickListener
                }
                dialog.dismiss()
                runResize(uri, name, mime, srcW, srcH, width, height)
            }
        }
        dialog.show()
    }

    private fun runResize(
        uri: Uri, name: String, mime: String,
        srcW: Int, srcH: Int, width: Int, height: Int
    ) {
        val progress = AlertDialog.Builder(this)
            .setTitle(R.string.resize_title)
            .setMessage(R.string.resize_working)
            .setCancelable(false)
            .create()
        progress.show()
        Executors.newSingleThreadExecutor().execute {
            try {
                val bitmap = ImageEditSupport.decodeForResize(
                    this, uri, name, width, height
                ) ?: throw Exception(getString(R.string.editor_open_error))
                val preferPng = mime == "image/png" ||
                    name.lowercase().endsWith(".png")
                val saved = try {
                    ImageEditSupport.saveCopy(
                        this, name, "redimensionada_${width}x$height",
                        bitmap, preferPng
                    )
                } finally {
                    bitmap.recycle()
                }
                runOnUiThread {
                    progress.dismiss()
                    loadGallery()
                    val options = arrayOf(
                        getString(R.string.editor_upload_selected),
                        getString(R.string.editor_upload_telegram),
                        getString(R.string.editor_close)
                    )
                    AlertDialog.Builder(this)
                        .setTitle(R.string.resize_done_title)
                        .setView(ScrollView(this).apply {
                            addView(text(
                                getString(
                                    R.string.resize_done, saved.name,
                                    srcW, srcH, saved.width, saved.height,
                                    formatSize(saved.sizeBytes)
                                ), 15f
                            ).apply {
                                setPadding(dp(22), dp(14), dp(22), dp(6))
                            })
                        })
                        .setItems(options) { _, which ->
                            if (which == 2) return@setItems
                            val item = MediaItem(
                                id = try {
                                    android.content.ContentUris.parseId(saved.uri)
                                } catch (e: Exception) {
                                    -System.currentTimeMillis()
                                },
                                uri = saved.uri,
                                name = saved.name,
                                isVideo = false,
                                dateAdded = System.currentTimeMillis() / 1000,
                                sizeBytes = saved.sizeBytes,
                                durationMs = 0,
                                mimeType = saved.mimeType,
                                bucket = "wdFotos"
                            )
                            if (which == 1) {
                                uploadToTelegram(listOf(item), onlyNew = false)
                            } else {
                                uploadToSelectedCloud(listOf(item), onlyNew = false)
                            }
                        }
                        .setCancelable(false)
                        .show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    progress.dismiss()
                    toast(e.message ?: e.toString())
                }
            }
        }
    }

    // Si el usuario lo activa en Ajustes, la subida usa copias
    // comprimidas guardadas en Pictures/wdFotos; vídeos y originales
    // locales no se tocan.
    private fun prepareUploadItems(items: List<MediaItem>): List<MediaItem> {
        val preset = ImageCompression.preset(this)
        if (preset.isOriginal || !ImageCompression.applyToUpload(this)) return items
        return items.map { item ->
            if (item.isVideo) {
                item
            } else {
                try {
                    val result = ImageCompression.compressToGallery(
                        this, item.name, item.sizeBytes,
                        { contentResolver.openInputStream(item.uri) }, preset
                    )
                    if (result == null) {
                        item
                    } else {
                        MediaItem(
                            id = try {
                                android.content.ContentUris.parseId(result.uri)
                            } catch (e: Exception) {
                                -System.currentTimeMillis()
                            },
                            uri = result.uri,
                            name = result.name,
                            isVideo = false,
                            dateAdded = System.currentTimeMillis() / 1000,
                            sizeBytes = result.sizeBytes,
                            durationMs = 0,
                            mimeType = preset.mimeType,
                            bucket = "wdFotos"
                        )
                    }
                } catch (e: Exception) {
                    item
                }
            }
        }
    }

    private fun matchingTelegramEntries(
        namesSizes: List<Pair<String, Long>>
    ): List<TelegramEntry> {
        TelegramIndex.load(this)
        return TelegramIndex.entries.filter { entry ->
            namesSizes.any { (name, size) -> entry.name == name && entry.size == size }
        }
    }

    private fun confirmDeleteLocal(alsoTelegram: Boolean) {
        val items = selectedLocalItems()
        if (items.isEmpty()) return
        val telegramMatches = if (alsoTelegram) {
            matchingTelegramEntries(items.map { it.name to it.sizeBytes })
        } else {
            emptyList()
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.delete_selected_title, items.size))
            .setMessage(
                if (alsoTelegram) {
                    getString(R.string.delete_local_telegram_body, telegramMatches.size)
                } else {
                    getString(R.string.delete_local_body)
                }
            )
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                deleteLocal(items, telegramMatches)
            }
            .show()
    }

    private fun deleteLocal(
        items: List<MediaItem>, telegramMatches: List<TelegramEntry>
    ) {
        val uris = items.map { it.uri }
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                pendingTelegramDelete = telegramMatches
                val pending = MediaStore.createDeleteRequest(contentResolver, uris)
                startIntentSenderForResult(pending.intentSender, 78, null, 0, 0, 0)
            } catch (e: Exception) {
                pendingTelegramDelete = emptyList()
                toast(e.message ?: e.toString())
            }
        } else {
            var deleted = 0
            for (uri in uris) {
                try {
                    deleted += contentResolver.delete(uri, null, null)
                } catch (e: Exception) {
                }
            }
            clearSelection()
            if (telegramMatches.isNotEmpty()) {
                runTelegram {
                    var tgDeleted = 0
                    var failed = 0
                    for (entry in telegramMatches) {
                        if (TelegramService.deleteEntry(this, entry)) tgDeleted++
                        else failed++
                    }
                    TelegramIndex.load(this)
                    WebDavService.syncReplicaQuietly(this)
                    getString(R.string.deleted_count, tgDeleted, failed) + " · Telegram"
                }
            }
            toast(getString(R.string.deleted_count, deleted, items.size - deleted))
            loadGallery()
        }
    }

    private fun confirmDeleteCloud(alsoTelegram: Boolean = false) {
        val storage = selStorage ?: return
        val items = selCloud.values.toList()
        if (items.isEmpty()) return
        val telegramMatches = if (alsoTelegram) {
            matchingTelegramEntries(items.map { item ->
                val name = item.webdav?.name ?: item.telegram?.name ?: ""
                val size = item.webdav?.size ?: item.telegram?.size ?: 0L
                name to size
            })
        } else {
            emptyList()
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.delete_selected_title, items.size))
            .setMessage(
                when {
                    storage.isTelegram -> getString(R.string.delete_telegram_body)
                    alsoTelegram -> getString(R.string.delete_webdav_body) + "\n" +
                        getString(
                            R.string.delete_local_telegram_body, telegramMatches.size
                        )
                    else -> getString(R.string.delete_webdav_body)
                }
            )
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                deleteCloud(storage, items, telegramMatches)
            }
            .show()
    }

    private fun deleteCloud(
        storage: CloudStorage,
        items: List<CloudItem>,
        telegramMatches: List<TelegramEntry>
    ) {
        val progress = AlertDialog.Builder(this)
            .setMessage(R.string.swipe_deleting)
            .setCancelable(false)
            .create()
        progress.show()
        Executors.newSingleThreadExecutor().execute {
            var deleted = 0
            var failed = 0
            for (item in items) {
                val ok = try {
                    when {
                        item.telegram != null ->
                            TelegramService.deleteEntry(this, item.telegram)
                        item.webdav != null ->
                            WebDavService.deleteEntry(this, storage, item.webdav)
                        else -> false
                    }
                } catch (e: Exception) {
                    false
                }
                if (ok) deleted++ else failed++
            }
            var tgDeleted = 0
            var tgFailed = 0
            for (entry in telegramMatches) {
                if (try {
                        TelegramService.deleteEntry(this, entry)
                    } catch (e: Exception) {
                        false
                    }
                ) tgDeleted++ else tgFailed++
            }
            TelegramIndex.load(this)
            if (storage.isTelegram || telegramMatches.isNotEmpty()) {
                WebDavService.syncReplicaQuietly(this)
            }
            if (!storage.isTelegram) {
                webdavEntries = WebDavService.cachedEntries
            }
            runOnUiThread {
                progress.dismiss()
                clearSelection()
                toast(
                    getString(R.string.deleted_count, deleted, failed) +
                        if (telegramMatches.isNotEmpty()) {
                            " · Telegram: " +
                                getString(R.string.deleted_count, tgDeleted, tgFailed)
                        } else {
                            ""
                        }
                )
                if (overlayHost.visibility == View.VISIBLE) closeOverlay()
                showTab(2)
            }
        }
    }


    // ---------- Datos locales: ancladas y álbumes ----------

    private fun pinnedIds(): Set<Long> =
        (prefs.getString("pinned", "") ?: "").split(",")
            .mapNotNull { it.toLongOrNull() }.toSet()

    private fun togglePin(id: Long) {
        val set = pinnedIds().toMutableSet()
        if (!set.add(id)) set.remove(id)
        prefs.edit().putString("pinned", set.joinToString(",")).apply()
    }

    private fun albumNames(): List<String> =
        (prefs.getString("albums", "") ?: "").split("\n").filter { it.isNotBlank() }

    private fun albumItems(name: String): List<MediaItem> {
        val ids = (prefs.getString("album:$name", "") ?: "").split(",")
            .mapNotNull { it.toLongOrNull() }.toSet()
        return allItems.filter { ids.contains(it.id) }
    }

    private fun createAlbumDialog(thenAdd: MediaItem? = null) {
        val input = EditText(this).apply { hint = getString(R.string.album_name) }
        AlertDialog.Builder(this)
            .setTitle(R.string.new_album)
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.create) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    val names = albumNames().toMutableList()
                    if (!names.contains(name)) names.add(name)
                    prefs.edit().putString("albums", names.joinToString("\n")).apply()
                    if (thenAdd != null) addToAlbum(name, thenAdd)
                    showTab(tab)
                }
            }
            .show()
    }

    private fun addToAlbum(name: String, item: MediaItem) {
        val ids = albumItems(name).map { it.id }.toMutableSet()
        ids.add(item.id)
        prefs.edit().putString("album:$name", ids.joinToString(",")).apply()
    }

    private fun addToAlbumDialog(item: MediaItem) {
        val names = albumNames()
        val options = (names + getString(R.string.new_album)).toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.add_to_album)
            .setItems(options) { _, which ->
                if (which < names.size) { addToAlbum(names[which], item); showTab(tab) }
                else createAlbumDialog(item)
            }
            .show()
    }

    // ---------- Inicio ----------

    private fun homePage(): View {
        val style = prefs.getString("homeStyle", "sections") ?: "sections"
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val viewIcon = iconButton(when (style) {
            "calendar" -> R.drawable.ic_calendar
            "mosaic" -> R.drawable.ic_mosaic
            "grid" -> R.drawable.ic_grid
            else -> R.drawable.ic_gallery
        })
        viewIcon.setOnClickListener {
            val next = when (style) {
                "sections" -> "grid"; "grid" -> "mosaic"
                "mosaic" -> "calendar"; else -> "sections"
            }
            prefs.edit().putString("homeStyle", next).apply()
            showTab(0)
        }
        val more = iconButton(R.drawable.ic_more_vert)
        more.setOnClickListener {
            PopupMenu(this, more).apply {
                menu.add(0, 1, 0, R.string.new_album)
                menu.add(0, 3, 1, R.string.swipe_delete)
                addMediaFilterItems(menu, 0, 2)
                menu.add(0, 2, 5, R.string.settings)
                setOnMenuItemClickListener { mi ->
                    when {
                        handleMediaFilter(mi.itemId, 0) -> { }
                        mi.itemId == 1 -> createAlbumDialog()
                        mi.itemId == 3 -> openSwipeLocal(
                            filteredLocal(allItems, 0),
                            getString(R.string.swipe_delete)
                        )
                        else -> openSettings()
                    }
                    true
                }
                show()
            }
        }
        root.addView(logoBar(listOf(viewIcon, more)))
        if (!hasPermission()) {
            root.addView(permissionBlock())
            return root
        }
        val homeItems = filteredLocal(allItems, 0)
        val body = when (style) {
            "grid" -> gridView(homeItems, columns("localColumns", 3))
            "mosaic" -> scrollBody { mosaicInto(it, homeItems) }
            "calendar" -> scrollBody { calendarInto(it, homeItems) }
            else -> scrollBody { sectionsInto(it, homeItems) }
        }
        root.addView(body, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        return root
    }

    private fun permissionBlock(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(48), dp(32), dp(48))
        }
        box.addView(text(getString(R.string.permission_needed), 16f, C.onVariant).apply {
            gravity = Gravity.CENTER
        })
        box.addView(Button(this).apply {
            text = getString(R.string.permission_button)
            isAllCaps = false
            setOnClickListener { requestPermissions(requiredPermissions(), 1) }
        })
        return box
    }

    private fun scrollBody(fill: (LinearLayout) -> Unit): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(110))
        }
        fill(column)
        return ScrollView(this).apply { addView(column) }
    }

    private fun horizontalRow(items: List<MediaItem>, sizeDp: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), 0, dp(16), 0)
        }
        items.forEachIndexed { i, item ->
            if (i > 0) row.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
            row.addView(thumbCell(item, dp(sizeDp), dp(sizeDp), items))
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    private fun section(column: LinearLayout, title: String, items: List<MediaItem>, sizeDp: Int = 120) {
        if (items.isEmpty()) return
        column.addView(sectionTitle(title))
        column.addView(horizontalRow(items, sizeDp))
    }

    private fun sectionsInto(column: LinearLayout, items: List<MediaItem>) {
        val now = Calendar.getInstance()
        val fmt = SimpleDateFormat("EEEE, d 'de' MMMM 'de' yyyy", Locale("es"))
        column.addView(text(fmt.format(Date()), 14f, C.onVariant).apply {
            setPadding(dp(16), dp(8), dp(16), 0)
        })
        fun cal(item: MediaItem) = Calendar.getInstance().apply {
            timeInMillis = item.dateAdded * 1000
        }
        val memories = items.filter {
            val c = cal(it)
            c.get(Calendar.YEAR) < now.get(Calendar.YEAR) &&
                c.get(Calendar.MONTH) == now.get(Calendar.MONTH)
        }.take(30)
        section(column, getString(R.string.memories), memories, 150)
        val pinned = items.filter { pinnedIds().contains(it.id) }
        if (pinned.isEmpty()) {
            column.addView(sectionTitle(getString(R.string.pinned)))
            column.addView(text(getString(R.string.no_pinned), 14f, C.onVariant).apply {
                setPadding(dp(16), 0, dp(16), 0)
            })
        } else {
            section(column, getString(R.string.pinned), pinned)
        }
        val albumsHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(20), dp(8), dp(8))
        }
        albumsHeader.addView(text(getString(R.string.albums), 22f, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        albumsHeader.addView(iconButton(R.drawable.ic_add_circle).apply {
            setOnClickListener { createAlbumDialog() }
        })
        column.addView(albumsHeader)
        val names = albumNames()
        if (names.isNotEmpty()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(16), 0, dp(16), 0)
            }
            names.forEachIndexed { i, name ->
                if (i > 0) row.addView(View(this), LinearLayout.LayoutParams(dp(10), 1))
                row.addView(albumCard(name))
            }
            column.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            })
        }
        val today = items.filter {
            val c = cal(it)
            c.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
                c.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
        }
        val week = items.filter {
            it.dateAdded * 1000 > System.currentTimeMillis() - 7L * 24 * 3600 * 1000
        }.take(30)
        section(column, getString(R.string.today), today)
        section(column, getString(R.string.this_week), week)
        section(column, getString(R.string.recent), items.take(30))
        if (items.isEmpty()) {
            column.addView(text(getString(R.string.empty), 15f, C.onVariant).apply {
                gravity = Gravity.CENTER
                setPadding(dp(32), dp(48), dp(32), 0)
            })
        }
    }

    private fun albumCard(name: String): View {
        val items = albumItems(name)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(120), ViewGroup.LayoutParams.WRAP_CONTENT)
            isClickable = true
            setOnClickListener { openAlbum(name, items) }
            setOnLongClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(R.string.delete_album)
                    .setMessage(name)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.delete) { _, _ ->
                        val names = albumNames().toMutableList()
                        names.remove(name)
                        prefs.edit().putString("albums", names.joinToString("\n"))
                            .remove("album:$name").apply()
                        showTab(tab)
                    }
                    .show()
                true
            }
        }
        if (items.isNotEmpty()) {
            card.addView(thumbCell(items.first(), dp(110), dp(110), items))
        } else {
            card.addView(FrameLayout(this).apply {
                background = rounded(C.containerHighest, 14)
                layoutParams = LinearLayout.LayoutParams(dp(110), dp(110))
                addView(ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_album)
                    setColorFilter(C.onVariant)
                }, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER))
            })
        }
        card.addView(text(name, 14f, bold = true).apply {
            maxLines = 1
            setPadding(0, dp(4), 0, 0)
        })
        card.addView(text(
            getString(R.string.photos_count, items.size), 12f, C.onVariant
        ))
        return card
    }

    private fun columns(key: String, def: Int): Int =
        if (C.tvMode) 4 else columnsMobile(key, def)

    private fun columnsMobile(key: String, def: Int): Int =
        prefs.getInt(key, def).coerceIn(2, 10)

    private fun gridView(items: List<MediaItem>, cols: Int): View {
        val adapter = object : BaseAdapter() {
            override fun getCount() = items.size
            override fun getItem(position: Int) = items[position]
            override fun getItemId(position: Int) = items[position].id
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val width = (parent.width - dp(16) - dp(4) * (cols - 1)) / cols
                val cell = thumbCell(items[position], width, width, items)
                cell.layoutParams = android.widget.AbsListView.LayoutParams(width, width)
                return cell
            }
        }
        return GridView(this).apply {
            numColumns = cols
            horizontalSpacing = dp(4)
            verticalSpacing = dp(4)
            setPadding(dp(8), dp(8), dp(8), dp(110))
            clipToPadding = false
            this.adapter = adapter
        }
    }

    private fun mosaicInto(column: LinearLayout, items: List<MediaItem>) {
        val pattern = listOf(210, 130, 160, 120, 190, 140, 170, 125)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(8), dp(8), 0)
        }
        val width = (resources.displayMetrics.widthPixels - dp(16) - dp(12)) / 3
        for (c in 0 until 3) {
            if (c > 0) row.addView(View(this), LinearLayout.LayoutParams(dp(6), 1))
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            items.forEachIndexed { i, item ->
                if (i % 3 == c) {
                    col.addView(thumbCell(item, width, dp(pattern[i % pattern.size]), items))
                    col.addView(View(this), LinearLayout.LayoutParams(1, dp(6)))
                }
            }
            row.addView(col, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ))
        }
        column.addView(row)
    }

    private fun calendarInto(column: LinearLayout, items: List<MediaItem>) {
        monthlyCalendarInto(
            column,
            items,
            dateMillis = { it.dateAdded * 1000 },
            dayCell = { dayItems, width, height ->
                thumbCell(dayItems.first(), width, height, dayItems)
            },
            onDay = { title, dayItems -> openDayPhotos(title, dayItems) }
        )
    }

    private fun openDayPhotos(title: String, items: List<MediaItem>) {
        openOverlay(title) { column ->
            val width = (resources.displayMetrics.widthPixels - dp(16) - dp(8)) / 3
            items.chunked(3).forEach { chunk ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(dp(8), 0, dp(8), dp(4))
                }
                chunk.forEachIndexed { i, item ->
                    if (i > 0) row.addView(View(this), LinearLayout.LayoutParams(dp(4), 1))
                    row.addView(thumbCell(item, width, width, items))
                }
                column.addView(row)
            }
        }
    }

    // Calendario mensual de pho: cada mes con todas sus celdas de día
    // (7 por fila), miniatura si ese día tiene fotos, número de día y
    // contador; tocar el día muestra sus fotos.
    private fun <T> monthlyCalendarInto(
        column: LinearLayout,
        items: List<T>,
        dateMillis: (T) -> Long,
        dayCell: (List<T>, Int, Int) -> View,
        onDay: (String, List<T>) -> Unit
    ) {
        if (items.isEmpty()) {
            column.addView(text(getString(R.string.empty), 15f, C.onVariant).apply {
                gravity = Gravity.CENTER
                setPadding(dp(32), dp(48), dp(32), 0)
            })
            return
        }
        val monthFmt = SimpleDateFormat("MMMM 'de' yyyy", Locale("es"))
        val dayFmt = SimpleDateFormat("EEEE, d 'de' MMMM 'de' yyyy", Locale("es"))
        val byMonth = items.groupBy {
            val c = Calendar.getInstance().apply { timeInMillis = dateMillis(it) }
            c.get(Calendar.YEAR) * 100 + c.get(Calendar.MONTH)
        }.toSortedMap(compareByDescending { it })
        val cellWidth = (resources.displayMetrics.widthPixels - dp(32) - dp(24)) / 7
        val cellHeight = (cellWidth * 1.25).toInt()
        byMonth.forEach { (monthKey, monthItems) ->
            val year = monthKey / 100
            val month = monthKey % 100
            val monthCalendar = Calendar.getInstance().apply {
                set(year, month, 1, 0, 0, 0)
            }
            column.addView(text(
                monthFmt.format(monthCalendar.time)
                    .replaceFirstChar { it.uppercase() }, 22f, bold = true
            ).apply { setPadding(dp(16), dp(20), dp(16), dp(8)) })
            val byDay = monthItems.groupBy {
                Calendar.getInstance().apply { timeInMillis = dateMillis(it) }
                    .get(Calendar.DAY_OF_MONTH)
            }
            val daysInMonth = monthCalendar.getActualMaximum(Calendar.DAY_OF_MONTH)
            var day = 1
            while (day <= daysInMonth) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(dp(16), 0, dp(16), dp(4))
                }
                for (slot in 0 until 7) {
                    if (slot > 0) {
                        row.addView(View(this), LinearLayout.LayoutParams(dp(4), 1))
                    }
                    if (day > daysInMonth) {
                        row.addView(View(this), LinearLayout.LayoutParams(cellWidth, cellHeight))
                        continue
                    }
                    val currentDay = day
                    val dayItems = byDay[currentDay].orEmpty()
                    val cell = FrameLayout(this).apply {
                        layoutParams = LinearLayout.LayoutParams(cellWidth, cellHeight)
                        background = rounded(
                            C.containerHighest, 8,
                            alpha = if (dayItems.isEmpty()) 90 else 255
                        )
                        clipToOutline = true
                        outlineProvider = object : ViewOutlineProvider() {
                            override fun getOutline(view: View, outline: Outline) {
                                outline.setRoundRect(
                                    0, 0, view.width, view.height, dp(8).toFloat()
                                )
                            }
                        }
                        if (dayItems.isNotEmpty()) {
                            isClickable = true
                            setOnClickListener {
                                val date = Calendar.getInstance().apply {
                                    set(year, month, currentDay, 0, 0, 0)
                                }
                                onDay(
                                    dayFmt.format(date.time)
                                        .replaceFirstChar { it.uppercase() },
                                    dayItems
                                )
                            }
                        }
                    }
                    if (dayItems.isNotEmpty()) {
                        cell.addView(dayCell(dayItems, cellWidth, cellHeight), match())
                    }
                    cell.addView(TextView(this).apply {
                        text = currentDay.toString()
                        textSize = 13f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(
                            if (dayItems.isEmpty()) C.onVariant else Color.WHITE
                        )
                        if (dayItems.isNotEmpty()) {
                            setShadowLayer(4f, 0f, 0f, Color.BLACK)
                        }
                        setPadding(dp(4), dp(2), dp(4), dp(2))
                    }, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.START
                    ))
                    if (dayItems.size > 1) {
                        cell.addView(TextView(this).apply {
                            text = dayItems.size.toString()
                            textSize = 11f
                            setTextColor(Color.WHITE)
                            setShadowLayer(4f, 0f, 0f, Color.BLACK)
                            setPadding(dp(4), dp(2), dp(4), dp(2))
                        }, FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            Gravity.BOTTOM or Gravity.END
                        ))
                    }
                    row.addView(cell)
                    day++
                }
                column.addView(row)
            }
        }
    }

    // ---------- Local y Nube ----------

    private fun galleryPage(local: Boolean): View {
        val styleKey = if (local) "localStyle" else "cloudStyle"
        val style = prefs.getString(styleKey, "grid") ?: "grid"
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val viewIcon = iconButton(when (style) {
            "calendar" -> R.drawable.ic_calendar
            "mosaic" -> R.drawable.ic_mosaic
            else -> R.drawable.ic_grid
        })
        viewIcon.setOnClickListener {
            val next = when (style) {
                "grid" -> "mosaic"; "mosaic" -> "calendar"; else -> "grid"
            }
            prefs.edit().putString(styleKey, next).apply()
            showTab(tab)
        }
        val more = iconButton(R.drawable.ic_more_vert)
        more.setOnClickListener { galleryMenu(more, local) }
        root.addView(logoBar(listOf(viewIcon, more)))
        if (local && localBucket != null) {
            val chipRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), 0, dp(16), dp(4))
            }
            chipRow.addView(text(localBucket!!, 15f, C.onPrimaryContainer, bold = true).apply {
                background = rounded(C.primaryContainer, 20)
                setPadding(dp(14), dp(6), dp(14), dp(6))
                isClickable = true
                setOnClickListener { localBucket = null; showTab(1) }
            })
            chipRow.addView(text("  ✕", 15f, C.onVariant))
            root.addView(chipRow)
        }
        if (!local) {
            root.addView(cloudPage(style), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            ))
            return root
        }
        if (!hasPermission()) {
            root.addView(permissionBlock())
            return root
        }
        val items = filteredLocal(
            if (localBucket == null) allItems
            else allItems.filter { it.bucket == localBucket }, 1
        )
        if (items.isEmpty()) {
            root.addView(text(getString(R.string.no_local_photos), 15f, C.onVariant).apply {
                gravity = Gravity.CENTER
                setPadding(dp(32), dp(64), dp(32), 0)
            })
            return root
        }
        val body = when (style) {
            "mosaic" -> scrollBody { mosaicInto(it, items) }
            "calendar" -> scrollBody { calendarInto(it, items) }
            else -> gridView(items, columns("localColumns", 3))
        }
        root.addView(body, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        return root
    }

    private fun galleryMenu(anchor: View, local: Boolean) {
        val colKey = if (local) "localColumns" else "cloudColumns"
        PopupMenu(this, anchor).apply {
            if (local) {
                menu.add(0, 1, 0, R.string.choose_album)
                menu.add(0, 2, 1, checkLabel(
                    R.string.show_storage_tags, prefs.getBoolean("storageTags", false)
                ))
            } else {
                menu.add(0, 3, 0, R.string.storage_setting)
            }
            menu.add(0, 4, 2, checkLabel(
                R.string.only_encrypted, prefs.getBoolean("onlyEncrypted", false)
            ))
            menu.add(0, 7, 3, R.string.swipe_delete)
            if (!local) menu.add(0, 8, 4, R.string.rescan_cloud)
            addMediaFilterItems(menu, if (local) 1 else 2, 5)
            menu.add(0, 5, 8, R.string.zoom_in)
            menu.add(0, 6, 9, R.string.zoom_out)
            setOnMenuItemClickListener { mi ->
                if (handleMediaFilter(mi.itemId, if (local) 1 else 2)) {
                    return@setOnMenuItemClickListener true
                }
                when (mi.itemId) {
                    1 -> openChooseAlbum()
                    2 -> {
                        prefs.edit().putBoolean(
                            "storageTags", !prefs.getBoolean("storageTags", false)
                        ).apply()
                        showTab(tab)
                    }
                    3 -> openStorageSettings()
                    4 -> {
                        prefs.edit().putBoolean(
                            "onlyEncrypted", !prefs.getBoolean("onlyEncrypted", false)
                        ).apply()
                        showTab(tab)
                    }
                    8 -> rescanCloud()
                    7 -> if (local) {
                        val items = filteredLocal(
                            if (localBucket == null) allItems
                            else allItems.filter { it.bucket == localBucket }, 1
                        )
                        openSwipeLocal(items, getString(R.string.swipe_delete))
                    } else {
                        openSwipeCloud()
                    }
                    5 -> {
                        prefs.edit().putInt(colKey, (columns(colKey, 3) - 1).coerceAtLeast(2)).apply()
                        showTab(tab)
                    }
                    6 -> {
                        prefs.edit().putInt(colKey, (columns(colKey, 3) + 1).coerceAtMost(10)).apply()
                        showTab(tab)
                    }
                }
                true
            }
            show()
        }
    }

    // Rescanear nube: Telegram reconstruye y crea previews sin
    // bajar vídeos grandes enteros; WebDAV relista y crea previews
    // de imágenes y vídeos ligeros. Progreso visible.
    private fun rescanCloud() {
        val storages = CloudStorages.load(this)
        val selected = CloudStorages.selected(this, storages)
        if (selected == null) {
            toast(getString(R.string.no_storages))
            return
        }
        val progress = AlertDialog.Builder(this)
            .setTitle(R.string.rescan_cloud)
            .setMessage(getString(R.string.rescan_working))
            .setCancelable(false)
            .create()
        progress.show()
        Executors.newSingleThreadExecutor().execute {
            val message = try {
                if (selected.isTelegram) {
                    TelegramService.rescanCloud(this) { done, total, name ->
                        runOnUiThread {
                            progress.setMessage(
                                if (total > 0) {
                                    getString(
                                        R.string.rescan_progress, done, total
                                    ) + "\n" + name
                                } else {
                                    name
                                }
                            )
                        }
                    }
                } else {
                    val entries = WebDavService.listEntries(this, selected)
                    var created = 0
                    var skipped = 0
                    var failed = 0
                    entries.forEachIndexed { index, entry ->
                        runOnUiThread {
                            progress.setMessage(
                                getString(
                                    R.string.rescan_progress,
                                    index + 1, entries.size
                                ) + "\n" + entry.name
                            )
                        }
                        if (WebDavService.previewFile(
                                this, selected, entry.path
                            ) != null
                        ) {
                            return@forEachIndexed
                        }
                        if (entry.isVideo && entry.size > 20L * 1024 * 1024) {
                            skipped++
                        } else if (WebDavService.ensurePreview(
                                this, selected, entry
                            ) != null
                        ) {
                            created++
                        } else {
                            failed++
                        }
                    }
                    runOnUiThread {
                        webdavEntries = entries
                        webdavLoadedFor = selected.id
                    }
                    getString(
                        R.string.rescan_webdav_done,
                        entries.size, created, skipped, failed
                    )
                }
            } catch (e: Exception) {
                friendlyError(e)
            }
            runOnUiThread {
                progress.dismiss()
                toast(message)
                if (tab == 2) showTab(2)
            }
        }
    }

    private fun checkLabel(res: Int, checked: Boolean): String =
        (if (checked) "✓ " else "") + getString(res)

    // Filtro Todo / Solo imágenes / Solo vídeos de los menús de tres
    // puntos, persistente por pestaña (Inicio, Local, Nube y
    // Sincronizar cada una con el suyo).
    private fun mediaFilter(tabIndex: Int): String =
        prefs.getString("mediaFilter$tabIndex", "all") ?: "all"

    private fun addMediaFilterItems(menu: android.view.Menu, tabIndex: Int, order: Int) {
        val current = mediaFilter(tabIndex)
        menu.add(0, 900, order, checkLabelText(R.string.filter_everything, current == "all"))
        menu.add(0, 901, order + 1, checkLabelText(R.string.filter_only_images, current == "images"))
        menu.add(0, 902, order + 2, checkLabelText(R.string.filter_only_videos, current == "videos"))
    }

    private fun checkLabelText(res: Int, checked: Boolean): String =
        (if (checked) "✓ " else "") + getString(res)

    private fun handleMediaFilter(itemId: Int, tabIndex: Int): Boolean {
        val value = when (itemId) {
            900 -> "all"; 901 -> "images"; 902 -> "videos"; else -> return false
        }
        prefs.edit().putString("mediaFilter$tabIndex", value).apply()
        clearSelection()
        showTab(tabIndex)
        return true
    }

    private fun filteredLocal(items: List<MediaItem>, tabIndex: Int): List<MediaItem> =
        when (mediaFilter(tabIndex)) {
            "images" -> items.filter { !it.isVideo }
            "videos" -> items.filter { it.isVideo }
            else -> items
        }

    private fun filteredCloud(items: List<CloudItem>, tabIndex: Int): List<CloudItem> =
        when (mediaFilter(tabIndex)) {
            "images" -> items.filter {
                !(it.telegram?.isVideo ?: it.webdav?.isVideo ?: false)
            }
            "videos" -> items.filter {
                it.telegram?.isVideo ?: it.webdav?.isVideo ?: false
            }
            else -> items
        }

    private fun cloudEmpty(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(32), dp(72), dp(32), dp(110))
        }
        box.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_cloud)
            setColorFilter(C.onVariant)
            layoutParams = LinearLayout.LayoutParams(dp(72), dp(72))
        })
        box.addView(text(getString(R.string.no_cloud_photos), 17f, C.onVariant).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(6))
        })
        box.addView(text(getString(R.string.set_remote_storage), 14f, C.onVariant).apply {
            gravity = Gravity.CENTER
        })
        box.addView(Button(this).apply {
            text = getString(R.string.storage_setting)
            isAllCaps = false
            setTextColor(C.onPrimaryContainer)
            background = rounded(C.primaryContainer, 20)
            setPadding(dp(20), dp(10), dp(20), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(20) }
            setOnClickListener { openStorageSettings() }
        })
        return box
    }

    // ---------- Sincronizar ----------

    private fun unsyncedItems(): List<MediaItem> {
        val storages = CloudStorages.load(this)
        val selected = CloudStorages.selected(this, storages) ?: return allItems
        return if (selected.isTelegram) {
            TelegramIndex.load(this)
            allItems.filter { item ->
                val date = java.text.SimpleDateFormat(
                    "yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US
                ).format(Date(item.dateAdded * 1000))
                !TelegramIndex.containsFingerprint(
                    item.name + "|" + date + "|" + item.sizeBytes
                ) && TelegramIndex.entries.none {
                    it.name == item.name && it.size == item.sizeBytes
                }
            }
        } else {
            val remotePaths = webdavEntries.map { it.path }.toSet()
            val encrypt = TelegramSettings.encryptByDefault(this)
            allItems.filter {
                !remotePaths.contains(WebDavService.remotePath(it, encrypt))
            }
        }
    }

    private fun syncPage(): View {
        val frame = FrameLayout(this)
        val storages = CloudStorages.load(this)
        val selected = CloudStorages.selected(this, storages)
        val unsynced = unsyncedItems()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(8), dp(6))
        }
        header.addView(text(getString(R.string.cloud_sync), 28f).apply {
            maxLines = 1
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val syncMore = iconButton(R.drawable.ic_more_vert)
        syncMore.setOnClickListener {
            PopupMenu(this, syncMore).apply {
                addMediaFilterItems(menu, 3, 0)
                menu.add(0, 2, 3, R.string.settings)
                setOnMenuItemClickListener { mi ->
                    if (!handleMediaFilter(mi.itemId, 3)) openSettings()
                    true
                }
                show()
            }
        }
        header.addView(syncMore)
        header.addView(text(
            getString(
                R.string.not_sync_count, filteredLocal(unsynced, 3).size
            ), 13f, C.onVariant
        ).apply { setPadding(dp(4), 0, dp(8), 0) })
        root.addView(header)
        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        row1.addView(tonalButton(R.drawable.ic_folder, R.string.local_folder) {
            openChooseAlbum()
        }, LinearLayout.LayoutParams(0, dp(52), 1f).apply { rightMargin = dp(8) })
        row1.addView(tonalButton(R.drawable.ic_cloud, R.string.cloud_storage) {
            openStorageSettings()
        }, LinearLayout.LayoutParams(0, dp(52), 1f))
        root.addView(row1)
        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        row2.addView(tonalButton(R.drawable.ic_cloud_sync, R.string.background_sync) {
            openAutoSyncSettings()
        }, LinearLayout.LayoutParams(0, dp(52), 1f).apply { rightMargin = dp(8) })
        row2.addView(tonalButton(R.drawable.ic_settings, R.string.settings) {
            openSettings()
        }, LinearLayout.LayoutParams(0, dp(52), 1f))
        root.addView(row2)
        val dividerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(8))
        }
        dividerRow.addView(text(getString(R.string.unsynchronized_photos), 12f, C.onVariant))
        dividerRow.addView(View(this).apply { setBackgroundColor(C.containerHighest) },
            LinearLayout.LayoutParams(0, dp(1), 1f).apply { leftMargin = dp(12) })
        root.addView(dividerRow)
        if (selected == null) {
            root.addView(text(
                getString(R.string.set_remote_storage), 15f, C.onVariant
            ).apply {
                gravity = Gravity.CENTER
                setPadding(dp(32), dp(72), dp(32), 0)
            })
        } else {
            root.addView(text(
                getString(R.string.sync_destination, selected.name) + "\n" +
                    getString(R.string.auto_sync) + ": " + autoSyncStatusText() +
                    "\n" + getString(
                        R.string.auto_sync_last, AutoSync.lastText(this)
                    ),
                14f, C.onVariant
            ).apply { setPadding(dp(16), 0, dp(16), dp(8)) })
            val shownUnsynced = filteredLocal(unsynced, 3)
            if (shownUnsynced.isEmpty()) {
                root.addView(text(
                    getString(R.string.all_synced), 15f, C.onVariant
                ).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(32), dp(48), dp(32), 0)
                })
            } else {
                root.addView(
                    gridView(shownUnsynced, columns("localColumns", 3)),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
                    )
                )
            }
        }
        frame.addView(root, match())
        val fabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fabs.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_refresh)
            setColorFilter(C.onPrimaryContainer)
            background = rounded(C.primaryContainer, 16)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            elevation = dp(4).toFloat()
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56))
            isClickable = true
            setOnClickListener {
                webdavLoadedFor = ""
                WebDavService.syncReplicaQuietly(this@MainActivity)
                if (selected != null && !selected.isTelegram) {
                    Executors.newSingleThreadExecutor().execute {
                        try {
                            val entries = WebDavService.listEntries(
                                this@MainActivity, selected
                            )
                            runOnUiThread {
                                webdavEntries = entries
                                webdavLoadedFor = selected.id
                                if (tab == 3) showTab(3)
                            }
                        } catch (e: Exception) {
                            runOnUiThread {
                                toast(e.message ?: e.toString())
                            }
                        }
                    }
                } else {
                    showTab(3)
                }
            }
        })
        fabs.addView(Button(this).apply {
            text = "⟳  " + getString(R.string.sync)
            isAllCaps = false
            textSize = 15f
            setTextColor(C.onPrimaryContainer)
            background = rounded(C.primaryContainer, 16)
            setPadding(dp(20), dp(14), dp(20), dp(14))
            elevation = dp(4).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(56)
            ).apply { leftMargin = dp(16) }
            setOnClickListener {
                if (selected == null) {
                    openStorageSettings()
                } else {
                    uploadToSelectedCloud(unsynced, onlyNew = true)
                }
            }
        })
        frame.addView(fabs, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END
        ).apply { setMargins(0, 0, dp(16), dp(96)) })
        return frame
    }

    private fun tonalButton(icon: Int, label: Int, onClick: () -> Unit): View {
        val button = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = rounded(C.secondaryContainer, 20)
            setPadding(dp(8), 0, dp(8), 0)
            isClickable = true
            setOnClickListener { onClick() }
        }
        button.addView(ImageView(this).apply {
            setImageResource(icon)
            setColorFilter(C.onSecondaryContainer)
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
        })
        button.addView(text(getString(label), 14f, C.onSecondaryContainer).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            setPadding(dp(8), 0, 0, 0)
        })
        return button
    }

    // ---------- Pantallas superpuestas ----------

    private fun openOverlay(title: String, fill: (LinearLayout) -> Unit) {
        overlayHost.removeAllViews()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C.surface)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(16), dp(6))
        }
        header.addView(iconButton(R.drawable.ic_back).apply {
            setOnClickListener { closeOverlay() }
        })
        header.addView(text(title, 22f, bold = true))
        root.addView(header)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(150))
        }
        fill(column)
        root.addView(ScrollView(this).apply {
            clipToPadding = false
            isFocusable = true
            addView(column)
        },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        overlayHost.addView(root, match())
        overlayHost.visibility = View.VISIBLE
    }

    private fun closeOverlay() {
        overlayHost.visibility = View.GONE
        overlayHost.removeAllViews()
        showTab(tab)
    }

    private fun listRow(
        icon: Int, title: String, subtitle: String? = null, onClick: (() -> Unit)? = null
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(14))
            if (onClick != null) {
                isClickable = true
                focusable(this)
                setOnClickListener { onClick() }
            }
        }
        row.addView(ImageView(this).apply {
            setImageResource(icon)
            setColorFilter(C.onVariant)
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
        })
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), 0, 0, 0)
        }
        texts.addView(text(title, 17f))
        if (subtitle != null) texts.addView(text(subtitle, 13f, C.onVariant))
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun openSettings() {
        openOverlay(getString(R.string.settings)) { column ->
            column.addView(listRow(R.drawable.ic_folder, getString(R.string.choose_album)) {
                openChooseAlbum()
            })
            column.addView(listRow(R.drawable.ic_cloud, getString(R.string.cloud_storage)) {
                openStorageSettings()
            })
            column.addView(listRow(
                R.drawable.ic_send, getString(R.string.telegram),
                getString(R.string.telegram_desc)
            ) { openTelegram() })
            column.addView(listRow(
                R.drawable.ic_cloud_sync, getString(R.string.background_sync),
                autoSyncStatusText()
            ) { openAutoSyncSettings() })
            column.addView(listRow(
                R.drawable.ic_tv, getString(R.string.view_mode),
                if (prefs.getString("viewMode", "mobile") == "tv") {
                    getString(R.string.view_mode_tv)
                } else {
                    getString(R.string.view_mode_mobile)
                }
            ) { chooseViewMode() })
            column.addView(listRow(
                R.drawable.ic_brightness, getString(R.string.theme_mode),
                when (prefs.getString("themeMode", "dark")) {
                    "light" -> getString(R.string.theme_light)
                    "system" -> getString(R.string.theme_system)
                    else -> getString(R.string.theme_dark)
                }
            ) { chooseTheme() })
            column.addView(listRow(
                R.drawable.ic_palette, getString(R.string.accent_color),
                accentLabel(prefs.getString("accentColor", "turquoise") ?: "turquoise")
            ) { chooseAccent() })
            column.addView(listRow(
                R.drawable.ic_gallery, getString(R.string.compression),
                compressionSummary()
            ) { openCompressionSettings() })
            column.addView(listRow(
                R.drawable.ic_bell, getString(R.string.notifications),
                getString(R.string.notifications_desc)
            ))
            column.addView(listRow(
                R.drawable.ic_lock, getString(R.string.encryption),
                getString(R.string.encryption_desc)
            ) { openTelegram() })
            column.addView(listRow(
                R.drawable.ic_lock, getString(R.string.export_backup),
                getString(R.string.export_backup_desc)
            ) {
                askBackupPassword { password ->
                    backupPassword = password
                    startActivityForResult(
                        Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "application/octet-stream"
                            putExtra(Intent.EXTRA_TITLE, "wdfotos-copia.wdfotos")
                        }, 41
                    )
                }
            })
            column.addView(listRow(
                R.drawable.ic_refresh, getString(R.string.import_backup),
                getString(R.string.import_backup_desc)
            ) {
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }, 42
                )
            })
            column.addView(listRow(
                R.drawable.ic_album, getString(R.string.about),
                getString(R.string.version_label)
            ) {
                AlertDialog.Builder(this)
                    .setTitle(R.string.about)
                    .setMessage(
                        getString(R.string.version_label) + "\nwdFotos · Ángel"
                    )
                    .setPositiveButton("OK", null)
                    .show()
            })
        }
    }

    private fun accentLabel(value: String): String = getString(
        when (value) {
            "blue" -> R.string.accent_blue
            "violet" -> R.string.accent_violet
            "orange" -> R.string.accent_orange
            "pink" -> R.string.accent_pink
            "green" -> R.string.accent_green
            else -> R.string.accent_default
        }
    )

    private fun chooseViewMode() {
        val values = arrayOf("mobile", "tv")
        val labels = arrayOf(
            getString(R.string.view_mode_mobile),
            getString(R.string.view_mode_tv)
        )
        val current = values.indexOf(
            prefs.getString("viewMode", "mobile")
        ).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.view_mode)
            .setSingleChoiceItems(labels, current) { dialog, which ->
                prefs.edit().putString("viewMode", values[which]).apply()
                dialog.dismiss()
                recreate()
            }
            .show()
    }

    private fun chooseTheme() {
        val values = arrayOf("dark", "light", "system")
        val labels = arrayOf(
            getString(R.string.theme_dark),
            getString(R.string.theme_light),
            getString(R.string.theme_system)
        )
        val current = values.indexOf(
            prefs.getString("themeMode", "dark")
        ).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.theme_mode)
            .setSingleChoiceItems(labels, current) { dialog, which ->
                prefs.edit().putString("themeMode", values[which]).apply()
                dialog.dismiss()
                recreate()
            }
            .show()
    }

    private fun chooseAccent() {
        val values = arrayOf(
            "turquoise", "blue", "violet", "orange", "pink", "green"
        )
        val labels = values.map { accentLabel(it) }.toTypedArray()
        val current = values.indexOf(
            prefs.getString("accentColor", "turquoise")
        ).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.accent_color)
            .setSingleChoiceItems(labels, current) { dialog, which ->
                prefs.edit().putString("accentColor", values[which]).apply()
                dialog.dismiss()
                recreate()
            }
            .show()
    }


    private fun compressionSummary(): String {
        val preset = ImageCompression.preset(this)
        return when (preset.mode) {
            "original" -> getString(R.string.compression_original)
            "medium" -> getString(R.string.compression_medium)
            "custom" -> getString(
                R.string.compression_custom_summary,
                preset.maxSide, preset.quality, preset.format.uppercase(Locale.US)
            )
            else -> getString(R.string.compression_high)
        }
    }

    private fun openCompressionSettings() {
        openOverlay(getString(R.string.compression)) { column ->
            column.addView(text(
                getString(R.string.compression_explanation), 14f, C.onVariant
            ).apply { setPadding(dp(20), dp(8), dp(20), dp(12)) })
            val modes = listOf(
                "original" to R.string.compression_original,
                "high" to R.string.compression_high,
                "medium" to R.string.compression_medium,
                "custom" to R.string.compression_custom
            )
            val current = ImageCompression.preset(this).mode
            modes.forEach { (mode, label) ->
                column.addView(listRow(
                    if (mode == current) R.drawable.ic_check else R.drawable.ic_gallery,
                    getString(label),
                    when (mode) {
                        "original" -> getString(R.string.compression_original_desc)
                        "high" -> getString(R.string.compression_high_desc)
                        "medium" -> getString(R.string.compression_medium_desc)
                        else -> compressionSummary()
                    }
                ) {
                    prefs.edit().putString("compressionMode", mode).apply()
                    openCompressionSettings()
                })
            }
            val preset = ImageCompression.preset(this)
            if (preset.mode == "custom") {
                column.addView(listRow(
                    R.drawable.ic_gallery,
                    getString(R.string.compression_max_side),
                    preset.maxSide.toString() + " px"
                ) { chooseCompressionNumber(true) })
                column.addView(listRow(
                    R.drawable.ic_gallery,
                    getString(R.string.compression_quality),
                    preset.quality.toString()
                ) { chooseCompressionNumber(false) })
                column.addView(listRow(
                    R.drawable.ic_gallery,
                    getString(R.string.compression_format),
                    preset.format.uppercase(Locale.US)
                ) { chooseCompressionFormat() })
            }
            column.addView(listRow(
                if (ImageCompression.applyToUpload(this)) {
                    R.drawable.ic_check
                } else {
                    R.drawable.ic_cloud
                },
                getString(R.string.compression_upload),
                getString(
                    if (ImageCompression.applyToUpload(this)) {
                        R.string.compression_upload_on
                    } else {
                        R.string.compression_upload_off
                    }
                )
            ) {
                prefs.edit().putBoolean(
                    "compressionUpload", !ImageCompression.applyToUpload(this)
                ).apply()
                openCompressionSettings()
            })
        }
    }

    private fun chooseCompressionNumber(maxSide: Boolean) {
        val preset = ImageCompression.preset(this)
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(
                if (maxSide) preset.maxSide.toString() else preset.quality.toString()
            )
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle(
                if (maxSide) R.string.compression_max_side
                else R.string.compression_quality
            )
            .setMessage(
                if (maxSide) R.string.compression_max_side_desc
                else R.string.compression_quality_desc
            )
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("OK") { _, _ ->
                val value = input.text.toString().toIntOrNull()
                if (value != null) {
                    if (maxSide) {
                        prefs.edit().putInt(
                            "compressionMaxSide", value.coerceIn(320, 12000)
                        ).apply()
                    } else {
                        prefs.edit().putInt(
                            "compressionQuality", value.coerceIn(1, 100)
                        ).apply()
                    }
                    openCompressionSettings()
                }
            }
            .show()
    }

    private fun chooseCompressionFormat() {
        val values = arrayOf("jpeg", "webp")
        val labels = arrayOf("JPEG", "WebP")
        val current = values.indexOf(
            ImageCompression.preset(this).format
        ).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.compression_format)
            .setSingleChoiceItems(labels, current) { dialog, which ->
                prefs.edit().putString("compressionFormat", values[which]).apply()
                dialog.dismiss()
                openCompressionSettings()
            }
            .show()
    }

    private fun openStorageSettings() {
        openOverlay(getString(R.string.storage_setting)) { column ->
            val storages = CloudStorages.load(this)
            val selected = CloudStorages.selected(this, storages)
            column.addView(text(
                getString(R.string.storages_first), 14f, C.onVariant
            ).apply { setPadding(dp(20), dp(8), dp(20), dp(4)) })
            if (storages.isEmpty()) {
                column.addView(text(
                    getString(R.string.no_storages), 15f, C.onVariant
                ).apply { setPadding(dp(20), dp(16), dp(20), dp(8)) })
            }
            storages.forEach { storage ->
                val isSelected = selected?.id == storage.id
                val subtitle = storage.summary + if (isSelected) {
                    "\n" + getString(R.string.storage_selected)
                } else {
                    ""
                }
                val row = listRow(
                    if (storage.isTelegram) R.drawable.ic_send else R.drawable.ic_cloud,
                    (if (isSelected) "✓ " else "") + storage.name,
                    subtitle
                ) {
                    CloudStorages.select(this, storage.id)
                    webdavLoadedFor = ""
                    toast(
                        getString(R.string.storage_selected) + ": " + storage.name
                    )
                    openStorageSettings()
                }
                row.setOnLongClickListener {
                    val options = if (storage.isTelegram) {
                        arrayOf(getString(R.string.telegram))
                    } else {
                        arrayOf(
                            getString(R.string.edit),
                            getString(R.string.delete)
                        )
                    }
                    AlertDialog.Builder(this)
                        .setTitle(storage.name)
                        .setItems(options) { _, which ->
                            when {
                                storage.isTelegram -> openTelegram()
                                which == 0 -> openWebDavForm(storage)
                                else -> {
                                    val remaining = CloudStorages.load(this)
                                        .filter { it.id != storage.id }
                                    CloudStorages.save(this, remaining)
                                    CloudStorages.savePassword(this, storage, "")
                                    if (selected?.id == storage.id) {
                                        remaining.firstOrNull()?.let {
                                            CloudStorages.select(this, it.id)
                                        }
                                    }
                                    webdavLoadedFor = ""
                                    openStorageSettings()
                                }
                            }
                        }
                        .show()
                    true
                }
                column.addView(row)
            }
            column.addView(listRow(
                R.drawable.ic_cloud, getString(R.string.add_webdav),
                getString(R.string.webdav_desc)
            ) { openWebDavForm(null) })
            column.addView(listRow(
                R.drawable.ic_send, getString(R.string.telegram),
                if (TelegramSettings.configured(this)) {
                    TelegramSettings.targetChatTitle(this)
                        .ifEmpty { getString(R.string.tg_saved_messages) }
                } else {
                    getString(R.string.telegram_desc)
                }
            ) { openTelegram() })
            column.addView(listRow(
                R.drawable.ic_cloud_sync, getString(R.string.auto_sync),
                autoSyncStatusText()
            ) { openAutoSyncSettings() })
            column.addView(listRow(
                R.drawable.ic_refresh, getString(R.string.replica_sync),
                getString(R.string.replica_desc)
            ) {
                runTelegram {
                    val message = WebDavService.syncReplica(this)
                    TelegramIndex.load(this)
                    runOnUiThread { if (tab == 2) showTab(2) }
                    message
                }
            })
        }
    }


    private fun autoSyncStatusText(): String =
        if (AutoSync.enabled(this)) {
            getString(R.string.auto_sync_on, AutoSync.intervalHours(this))
        } else {
            getString(R.string.auto_sync_off)
        }

    private fun openAutoSyncSettings() {
        openOverlay(getString(R.string.auto_sync)) { column ->
            column.addView(text(
                getString(R.string.auto_sync_desc), 14f, C.onVariant
            ).apply { setPadding(dp(20), dp(8), dp(20), dp(8)) })
            var enabled = AutoSync.enabled(this)
            var wifi = AutoSync.wifiOnly(this)
            var charging = AutoSync.chargingOnly(this)
            var hours = AutoSync.intervalHours(this)
            fun save() {
                AutoSync.save(this, enabled, wifi, charging, hours)
                toast(autoSyncStatusText())
            }
            fun switchRow(label: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
                column.addView(Switch(this).apply {
                    text = getString(label)
                    setTextColor(C.onSurface)
                    textSize = 16f
                    isChecked = checked
                    setPadding(dp(20), dp(14), dp(20), dp(14))
                    setOnCheckedChangeListener { _, value -> onChange(value) }
                })
            }
            switchRow(R.string.auto_sync, enabled) { value ->
                enabled = value
                save()
            }
            switchRow(R.string.auto_sync_wifi, wifi) { value ->
                wifi = value
                save()
            }
            switchRow(R.string.auto_sync_charging, charging) { value ->
                charging = value
                save()
            }
            column.addView(text(
                getString(R.string.auto_sync_interval), 16f, bold = true
            ).apply { setPadding(dp(20), dp(16), dp(20), dp(4)) })
            val options = listOf(1, 3, 6, 12, 24, 72, 168)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(16), dp(4), dp(16), dp(4))
            }
            options.forEach { option ->
                row.addView(text(
                    getString(R.string.hours, option), 14f,
                    if (option == hours) C.onPrimaryContainer else C.onVariant,
                    bold = option == hours
                ).apply {
                    background = rounded(
                        if (option == hours) C.primaryContainer else C.container, 18
                    )
                    setPadding(dp(12), dp(7), dp(12), dp(7))
                    isClickable = true
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { rightMargin = dp(8) }
                    setOnClickListener {
                        hours = option
                        save()
                        openAutoSyncSettings()
                    }
                })
            }
            column.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            })
            column.addView(text(
                getString(R.string.auto_sync_last, AutoSync.lastText(this)),
                14f, C.onVariant
            ).apply { setPadding(dp(20), dp(16), dp(20), dp(8)) })
            column.addView(tgButton(getString(R.string.sync)) {
                runTelegram {
                    val result = AutoSync.run(this)
                    runOnUiThread { openAutoSyncSettings() }
                    result
                }
            })
        }
    }

    private fun openWebDavForm(existing: CloudStorage?) {
        openOverlay(
            if (existing == null) getString(R.string.add_webdav)
            else getString(R.string.edit) + " · " + existing.name
        ) { column ->
            val name = tgField(
                getString(R.string.storage_name), existing?.name ?: ""
            )
            val url = tgField(
                getString(R.string.webdav_url),
                existing?.fields?.get("url") ?: ""
            )
            val username = tgField(
                getString(R.string.username),
                existing?.fields?.get("username") ?: ""
            )
            val password = tgField(
                getString(R.string.password),
                if (existing != null) CloudStorages.password(this, existing) else "",
                obscure = true
            )
            val root = tgField(
                getString(R.string.webdav_root),
                existing?.fields?.get("root") ?: ""
            )
            column.addView(name)
            column.addView(url)
            column.addView(username)
            column.addView(password)
            column.addView(root)
            val insecure = Switch(this).apply {
                text = getString(R.string.webdav_insecure)
                setTextColor(C.onSurface)
                textSize = 16f
                isChecked = (existing?.fields?.get("insecure") ?: "true") != "false"
                setPadding(dp(20), dp(18), dp(20), 0)
            }
            column.addView(insecure)
            column.addView(text(
                getString(R.string.webdav_insecure_desc), 13f, C.onVariant
            ).apply { setPadding(dp(20), dp(4), dp(20), 0) })

            fun build(): CloudStorage {
                val fields = hashMapOf(
                    "url" to url.text.toString().trim(),
                    "username" to username.text.toString().trim(),
                    "root" to root.text.toString().trim(),
                    "insecure" to insecure.isChecked.toString()
                )
                return CloudStorage(
                    existing?.id ?: CloudStorages.newId(),
                    name.text.toString().trim().ifEmpty { "WebDAV" },
                    "WebDAV",
                    fields
                )
            }
            val buttons = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            buttons.addView(tgButton(getString(R.string.tg_test)) {
                if (url.text.isBlank()) {
                    toast(getString(R.string.webdav_missing_url))
                } else {
                    val candidate = build()
                    val candidatePassword = password.text.toString()
                    runTelegram {
                        val client = WebDavClient(
                            WebDavClient.joinUrl(
                                candidate.fields["url"] ?: "",
                                candidate.fields["root"] ?: ""
                            ),
                            candidate.fields["username"] ?: "",
                            candidatePassword,
                            insecure.isChecked
                        )
                        client.test()
                        val count = WebDavService.listEntries(
                            this,
                            candidate.also {
                                CloudStorages.savePassword(
                                    this, it, candidatePassword
                                )
                            }
                        ).size
                        getString(R.string.tg_connection_ok) +
                            " · " + getString(R.string.photos_count, count)
                    }
                }
            })
            buttons.addView(tgButton(getString(R.string.tg_save)) {
                if (url.text.isBlank()) {
                    toast(getString(R.string.webdav_missing_url))
                } else {
                    val saved = build()
                    val list = CloudStorages.load(this)
                        .filter { it.id != saved.id }.toMutableList()
                    list.add(saved)
                    CloudStorages.save(this, list)
                    CloudStorages.savePassword(this, saved, password.text.toString())
                    CloudStorages.select(this, saved.id)
                    webdavLoadedFor = ""
                    toast(getString(R.string.tg_saved) + ": " + saved.name)
                    openStorageSettings()
                }
            })
            column.addView(buttons)
        }
    }

    private fun openChooseAlbum() {
        val buckets = allItems.groupBy { it.bucket.ifEmpty { getString(R.string.local_folder) } }
            .entries.sortedByDescending { it.value.size }
        openOverlay(getString(R.string.choose_album)) { column ->
            if (buckets.isEmpty()) {
                column.addView(text(getString(R.string.no_local_photos), 15f, C.onVariant)
                    .apply { setPadding(dp(20), dp(16), dp(20), 0) })
            }
            buckets.forEach { (name, items) ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(16), dp(8), dp(20), dp(8))
                    isClickable = true
                    setOnClickListener {
                        localBucket = name
                        closeOverlay()
                        showTab(1)
                    }
                }
                row.addView(thumbCell(items.first(), dp(56), dp(56), items))
                val texts = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), 0, 0, 0)
                }
                texts.addView(text(name, 16f))
                texts.addView(text(
                    getString(R.string.photos_count, items.size), 13f, C.onVariant
                ))
                row.addView(texts, LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ))
                row.addView(iconButton(R.drawable.ic_gallery).apply {
                    contentDescription = getString(R.string.swipe_delete)
                    setOnClickListener {
                        openSwipeLocal(
                            items,
                            getString(R.string.swipe_delete) + " · " + name
                        )
                    }
                })
                column.addView(row)
            }
        }
    }

    private fun openAlbum(name: String, items: List<MediaItem>) {
        openOverlay(name) { column ->
            column.addView(listRow(
                R.drawable.ic_gallery, getString(R.string.swipe_delete)
            ) {
                openSwipeLocal(
                    items, getString(R.string.swipe_delete) + " · " + name
                )
            })
            if (items.isEmpty()) {
                column.addView(text(getString(R.string.no_local_photos), 15f, C.onVariant)
                    .apply { setPadding(dp(20), dp(16), dp(20), 0) })
            } else {
                val width = (resources.displayMetrics.widthPixels - dp(16) - dp(8)) / 3
                items.chunked(3).forEach { chunk ->
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(dp(8), 0, dp(8), dp(4))
                    }
                    chunk.forEachIndexed { i, item ->
                        if (i > 0) row.addView(View(this), LinearLayout.LayoutParams(dp(4), 1))
                        row.addView(thumbCell(item, width, width, items))
                    }
                    column.addView(row)
                }
            }
        }
    }
    // ---------- Telegram (fase 2) ----------

    private fun tgField(
        label: String, value: String, obscure: Boolean = false,
        inputType: Int = InputType.TYPE_CLASS_TEXT
    ): EditText {
        return EditText(this).apply {
            hint = label
            setText(value)
            setTextColor(C.onSurface)
            setHintTextColor(C.onVariant)
            background = rounded(C.container, 12)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(16), dp(8), dp(16), 0) }
            this.inputType = if (obscure) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            } else {
                inputType
            }
            isSingleLine = true
        }
    }

    private fun tgButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(C.onPrimaryContainer)
            background = rounded(C.primaryContainer, 20)
            setPadding(dp(20), dp(10), dp(20), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(16), dp(12), dp(8), 0) }
            setOnClickListener { onClick() }
        }
    }

    // Nunca enseñar rutas internas (/data/data/...) al usuario.
    private fun friendlyError(e: Exception): String {
        if (e is javax.crypto.AEADBadTagException) {
            return "No se pudo descifrar: contraseña de cifrado " +
                "incorrecta o archivo dañado en Telegram."
        }
        val msg = e.message ?: ""
        return if (msg.contains("/data/") || msg.contains("cacheDir") ||
            e is java.io.FileNotFoundException
        ) {
            getString(R.string.error_open)
        } else if (msg.isNotEmpty()) {
            msg
        } else {
            getString(R.string.error_open)
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun runTelegram(work: () -> String) {
        Executors.newSingleThreadExecutor().execute {
            val message = try {
                work()
            } catch (e: Exception) {
                e.message ?: e.toString()
            }
            runOnUiThread {
                if (message.isNotEmpty()) toast(message)
                refreshTelegramStatus()
            }
        }
    }

    private fun refreshTelegramStatus() {
        val state = TdTelegram.authState
        tgStatusText?.text = when (state) {
            "ready" -> getString(R.string.tg_session_ready)
            "waitCode" -> getString(R.string.tg_wait_code)
            "waitPassword" -> getString(R.string.tg_wait_password)
            "connecting", "waitParameters", "waitPhone" ->
                getString(R.string.tg_connecting)
            else -> getString(R.string.tg_session_closed)
        } + if (TdTelegram.lastError.isNotEmpty()) {
            "\n" + TdTelegram.lastError
        } else {
            ""
        }
        tgCodeRow?.visibility = if (state == "waitCode") View.VISIBLE else View.GONE
        tgPasswordRow?.visibility =
            if (state == "waitPassword") View.VISIBLE else View.GONE
        tgDestinationRow?.visibility =
            if (state == "ready") View.VISIBLE else View.GONE
        tgDiagText?.text = diagnosticText()
    }

    private fun diagnosticText(): String {
        val base = getString(
            R.string.tg_diagnostic,
            TelegramIndex.entries.size,
            TelegramIndex.countLocalPreviews(this)
        )
        return if (TelegramIndex.lastError.isNotEmpty()) {
            base + "\n" + getString(R.string.tg_last_error, TelegramIndex.lastError)
        } else {
            base
        }
    }

    private fun openTelegram() {
        TelegramIndex.load(this)
        if (TelegramSettings.clientConfigured(this)) TdTelegram.start(this)
        openOverlay(getString(R.string.telegram)) { column ->
            column.addView(listRow(
                R.drawable.ic_send, getString(R.string.tg_client_title),
                getString(R.string.tg_client_desc)
            ))
            val apiId = tgField(
                getString(R.string.tg_api_id), TelegramSettings.apiId(this),
                inputType = InputType.TYPE_CLASS_NUMBER
            )
            val apiHash = tgField(
                getString(R.string.tg_api_hash), TelegramSettings.apiHash(this),
                obscure = true
            )
            val phone = tgField(
                getString(R.string.tg_phone), TelegramSettings.phone(this),
                inputType = InputType.TYPE_CLASS_PHONE
            )
            column.addView(apiId)
            column.addView(apiHash)
            column.addView(phone)
            tgStatusText = text("", 15f, C.onVariant).apply {
                setPadding(dp(20), dp(14), dp(20), 0)
            }
            column.addView(tgStatusText)
            val code = tgField(
                getString(R.string.tg_code), "",
                inputType = InputType.TYPE_CLASS_NUMBER
            )
            tgCodeRow = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(code)
                addView(tgButton(getString(R.string.tg_send_code)) {
                    runTelegram {
                        TdTelegram.submitCode(code.text.toString())
                        runOnUiThread { code.setText("") }
                        ""
                    }
                })
            }
            column.addView(tgCodeRow)
            val password2fa = tgField(
                getString(R.string.tg_password2fa), "", obscure = true
            )
            tgPasswordRow = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(password2fa)
                addView(tgButton(getString(R.string.tg_send_code)) {
                    runTelegram {
                        TdTelegram.submitPassword(password2fa.text.toString())
                        runOnUiThread { password2fa.setText("") }
                        ""
                    }
                })
            }
            column.addView(tgPasswordRow)
            val connectRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            connectRow.addView(tgButton(getString(R.string.tg_connect)) {
                if (apiId.text.isBlank() || apiHash.text.isBlank() ||
                    phone.text.isBlank()
                ) {
                    toast(getString(R.string.tg_missing_fields))
                } else {
                    TelegramSettings.saveClient(
                        this, apiId.text.toString(),
                        apiHash.text.toString(), phone.text.toString()
                    )
                    phone.setText(TelegramSettings.phone(this))
                    TdTelegram.start(this)
                    refreshTelegramStatus()
                }
            })
            connectRow.addView(tgButton(getString(R.string.tg_logout)) {
                runTelegram {
                    TdTelegram.logout()
                    ""
                }
            })
            column.addView(connectRow)
            tgDestinationRow = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(listRow(
                    R.drawable.ic_folder, getString(R.string.tg_destination),
                    TelegramSettings.targetChatTitle(this@MainActivity)
                        .ifEmpty { getString(R.string.tg_saved_messages) }
                ) { openDestinationPicker() })
            }
            column.addView(tgDestinationRow)

            val encryptSwitch = Switch(this).apply {
                text = getString(R.string.tg_encrypt_default)
                setTextColor(C.onSurface)
                textSize = 16f
                isChecked = TelegramSettings.encryptByDefault(this@MainActivity)
                setPadding(dp(20), dp(18), dp(20), 0)
                setOnCheckedChangeListener { _, checked ->
                    TelegramSettings.saveEncryptByDefault(this@MainActivity, checked)
                }
            }
            column.addView(encryptSwitch)
            column.addView(text(
                getString(R.string.tg_encrypt_desc), 13f, C.onVariant
            ).apply { setPadding(dp(20), dp(4), dp(20), 0) })
            val encPassword = tgField(
                getString(R.string.tg_encryption_password),
                TelegramSettings.encryptionPassword(this), obscure = true
            )
            column.addView(encPassword)

            column.addView(listRow(
                R.drawable.ic_send, getString(R.string.tg_bot_title)
            ))
            val botToken = tgField(
                getString(R.string.tg_bot_token),
                TelegramSettings.botToken(this), obscure = true
            )
            val botChat = tgField(
                getString(R.string.tg_bot_chat), TelegramSettings.botChatId(this)
            )
            val topic = tgField(
                getString(R.string.tg_topic),
                TelegramSettings.topicId(this)?.toString() ?: "",
                inputType = InputType.TYPE_CLASS_NUMBER
            )
            column.addView(botToken)
            column.addView(botChat)
            column.addView(topic)

            fun saveAll() {
                if (apiId.text.isNotBlank() || apiHash.text.isNotBlank() ||
                    phone.text.isNotBlank()
                ) {
                    TelegramSettings.saveClient(
                        this, apiId.text.toString(),
                        apiHash.text.toString(), phone.text.toString()
                    )
                }
                TelegramSettings.saveBot(
                    this, botToken.text.toString(),
                    botChat.text.toString(), topic.text.toString()
                )
                TelegramSettings.saveEncryptionPassword(
                    this, encPassword.text.toString()
                )
                TelegramSettings.saveEncryptByDefault(this, encryptSwitch.isChecked)
            }
            val saveRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            saveRow.addView(tgButton(getString(R.string.tg_save)) {
                saveAll()
                toast(getString(R.string.tg_saved))
            })
            saveRow.addView(tgButton(getString(R.string.tg_test)) {
                saveAll()
                runTelegram {
                    if (TelegramSettings.botConfigured(this)) {
                        val bot = TelegramService.testBot(this)
                        getString(R.string.tg_connection_ok) +
                            if (bot.isNotEmpty()) ": @$bot" else ""
                    } else if (TdTelegram.ensureAuthorized(this)) {
                        getString(R.string.tg_session_ready)
                    } else {
                        getString(R.string.tg_session_closed)
                    }
                }
            })
            column.addView(saveRow)

            val uploadRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            uploadRow.addView(tgButton(getString(R.string.tg_upload_new)) {
                saveAll()
                uploadToTelegram(allItems, onlyNew = true)
            })
            uploadRow.addView(tgButton(getString(R.string.tg_upload_all)) {
                saveAll()
                uploadToTelegram(allItems, onlyNew = false)
            })
            column.addView(uploadRow)
            column.addView(tgButton(getString(R.string.tg_rebuild)) {
                saveAll()
                runTelegram {
                    val changed = TelegramService.rebuildFromHistory(this)
                    TelegramIndex.load(this)
                    "Índice reconstruido: $changed entradas nuevas o completadas."
                }
            })

            column.addView(listRow(
                R.drawable.ic_cloud, getString(R.string.replica_sync),
                getString(R.string.replica_desc)
            ))
            val replicaUrl = tgField(
                getString(R.string.replica_url), CloudStorages.replicaUrl(this)
            )
            val replicaUser = tgField(
                getString(R.string.username), CloudStorages.replicaUser(this)
            )
            val replicaPassword = tgField(
                getString(R.string.password), "", obscure = true
            )
            column.addView(replicaUrl)
            column.addView(replicaUser)
            column.addView(replicaPassword)
            val replicaRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            replicaRow.addView(tgButton(getString(R.string.tg_save)) {
                CloudStorages.saveReplica(
                    this, replicaUrl.text.toString(),
                    replicaUser.text.toString(), replicaPassword.text.toString()
                )
                toast(getString(R.string.tg_saved))
            })
            replicaRow.addView(tgButton(getString(R.string.replica_sync)) {
                CloudStorages.saveReplica(
                    this, replicaUrl.text.toString(),
                    replicaUser.text.toString(), replicaPassword.text.toString()
                )
                runTelegram {
                    val message = WebDavService.syncReplica(this)
                    TelegramIndex.load(this)
                    message
                }
            })
            column.addView(replicaRow)
            column.addView(listRow(
                R.drawable.ic_cloud, getString(R.string.tg_history),
                TelegramIndex.entries.size.toString()
            ))
            tgDiagText = text(diagnosticText(), 13f, C.onVariant).apply {
                setPadding(dp(20), dp(4), dp(20), dp(12))
            }
            column.addView(tgDiagText)
        }
        refreshTelegramStatus()
    }

    private fun openDestinationPicker() {
        openOverlay(getString(R.string.tg_destination)) { column ->
            val status = text(getString(R.string.tg_connecting), 15f, C.onVariant)
                .apply { setPadding(dp(20), dp(16), dp(20), 0) }
            column.addView(status)
            val listHost = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            column.addView(listHost)
            fun render(choices: List<TelegramChatChoice>, header: String) {
                listHost.removeAllViews()
                listHost.addView(sectionTitle(header))
                val search = tgField(getString(R.string.tg_search_destination), "")
                listHost.addView(search)
                val rows = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                }
                listHost.addView(rows)
                fun fill(filter: String) {
                    rows.removeAllViews()
                    choices.filter {
                        filter.isEmpty() || it.title.contains(filter, ignoreCase = true)
                    }.forEach { choice ->
                        val kind = when (choice.kind) {
                            "saved" -> getString(R.string.tg_kind_saved)
                            "group" -> getString(R.string.tg_kind_group)
                            "channel" -> getString(R.string.tg_kind_channel)
                            else -> getString(R.string.tg_kind_private)
                        }
                        rows.addView(listRow(
                            R.drawable.ic_folder, choice.title, kind
                        ) {
                            TelegramSettings.saveTarget(
                                this, choice.id,
                                if (choice.kind == "saved") "" else choice.title
                            )
                            toast(
                                getString(R.string.tg_destination) + ": " +
                                    choice.title
                            )
                            openTelegram()
                        })
                    }
                }
                fill("")
                search.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(
                        s: CharSequence?, start: Int, count: Int, after: Int
                    ) { }
                    override fun onTextChanged(
                        s: CharSequence?, start: Int, before: Int, count: Int
                    ) {
                        fill(s?.toString() ?: "")
                    }
                    override fun afterTextChanged(s: android.text.Editable?) { }
                })
            }
            fun load(limit: Int, header: String) {
                status.visibility = View.VISIBLE
                Executors.newSingleThreadExecutor().execute {
                    try {
                        val choices = TdTelegram.listChats(limit)
                        runOnUiThread {
                            status.visibility = View.GONE
                            render(choices, header)
                            if (limit < 200) {
                                listHost.addView(
                                    tgButton(getString(R.string.tg_see_all)) {
                                        load(200, getString(R.string.tg_see_all))
                                    }
                                )
                            }
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            status.text = e.message ?: e.toString()
                        }
                    }
                }
            }
            load(50, getString(R.string.tg_last50))
        }
    }

    private fun uploadToTelegram(items: List<MediaItem>, onlyNew: Boolean) {
        if (items.isEmpty()) {
            toast(getString(R.string.no_local_photos))
            return
        }
        val progress = AlertDialog.Builder(this)
            .setTitle(R.string.upload_telegram)
            .setMessage(getString(R.string.tg_uploading, 0, items.size))
            .setCancelable(false)
            .create()
        progress.show()
        Executors.newSingleThreadExecutor().execute {
            try {
                val uploadItems = prepareUploadItems(items)
                val result = TelegramService.uploadItems(this, uploadItems, onlyNew) {
                        done, total, _ ->
                    runOnUiThread {
                        progress.setMessage(
                            getString(R.string.tg_uploading, done, total)
                        )
                    }
                }
                TelegramIndex.load(this)
                WebDavService.syncReplicaQuietly(this)
                runOnUiThread {
                    progress.dismiss()
                    toast(
                        getString(
                            R.string.tg_upload_done,
                            result.uploaded, result.skipped, result.failed
                        ) + if (result.errors.isNotEmpty()) {
                            "\n" + result.errors.first()
                        } else {
                            ""
                        }
                    )
                    refreshTelegramStatus()
                    if (tab == 2) showTab(2)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    progress.dismiss()
                    toast(e.message ?: e.toString())
                }
            }
        }
    }

    // Elemento de Nube, venga de Telegram o de una nube WebDAV.
    private data class CloudItem(
        val dateMillis: Long,
        val telegram: TelegramEntry?,
        val webdav: WebDavEntry?
    )

    private fun cloudItems(storage: CloudStorage): List<CloudItem> {
        val onlyEncrypted = prefs.getBoolean("onlyEncrypted", false)
        val items = if (storage.isTelegram) {
            TelegramIndex.load(this)
            TelegramIndex.entries
                .filter { !onlyEncrypted || it.encrypted }
                .map {
                    CloudItem(
                        parseIsoMillis(it.date), it, null
                    )
                }
        } else {
            webdavEntries
                .filter { !onlyEncrypted || it.encrypted }
                .map { CloudItem(it.dateMillis, null, it) }
        }
        return filteredCloud(items, 2)
    }

    private fun parseIsoMillis(text: String): Long {
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd HH:mm:ss"
        )
        for (pattern in patterns) {
            try {
                return SimpleDateFormat(pattern, Locale.US).parse(text)?.time ?: 0L
            } catch (e: Exception) {
            }
        }
        return 0L
    }

    // Nube: primero las nubes de almacenamiento para elegir, la
    // seleccionada se ve y es el destino de subida. Telegram muestra
    // previews del índice; WebDAV lista el servidor. Tocar una foto o
    // vídeo lo descarga, lo descifra si hace falta y lo abre a
    // pantalla completa.
    private fun cloudPage(style: String): View {
        val storages = CloudStorages.load(this)
        if (storages.isEmpty()) return cloudEmpty()
        val selected = CloudStorages.selected(this, storages) ?: return cloudEmpty()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        // Nubes primero, como etiquetas tocables.
        val chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(4), dp(16), dp(8))
        }
        storages.forEachIndexed { index, storage ->
            if (index > 0) chips.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
            val isSelected = storage.id == selected.id
            chips.addView(text(
                (if (isSelected) "✓ " else "") + storage.name, 15f,
                if (isSelected) C.onPrimaryContainer else C.onVariant,
                bold = isSelected
            ).apply {
                background = rounded(
                    if (isSelected) C.primaryContainer else C.container, 20
                )
                setPadding(dp(14), dp(7), dp(14), dp(7))
                isClickable = true
                setOnClickListener {
                    clearSelection()
                    CloudStorages.select(this@MainActivity, storage.id)
                    webdavLoadedFor = ""
                    showTab(2)
                }
            })
        }
        column.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        })
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(2), dp(8), dp(4))
        }
        header.addView(text(selected.name, 20f, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (selected.isTelegram) {
            header.addView(tgButton(getString(R.string.tg_rebuild)) {
                runTelegram {
                    val changed = TelegramService.rebuildFromHistory(this)
                    TelegramIndex.load(this)
                    WebDavService.syncReplicaQuietly(this)
                    runOnUiThread { if (tab == 2) showTab(2) }
                    "Índice reconstruido: $changed entradas nuevas o completadas."
                }
            })
        } else {
            header.addView(tgButton(getString(R.string.refresh)) {
                webdavLoadedFor = ""
                showTab(2)
            })
        }
        column.addView(header)
        column.addView(text(
            if (selected.isTelegram) diagnosticText()
            else getString(
                R.string.webdav_diagnostic, webdavEntries.size, selected.summary
            ) + if (webdavError.isNotEmpty()) {
                "\n" + getString(R.string.tg_last_error, webdavError)
            } else {
                ""
            },
            13f, C.onVariant
        ).apply { setPadding(dp(16), 0, dp(16), dp(8)) })

        if (!selected.isTelegram && webdavLoadedFor != selected.id) {
            if (webdavLoadingFor != selected.id) {
                webdavLoadingFor = selected.id
                Executors.newSingleThreadExecutor().execute {
                    try {
                        val entries = WebDavService.listEntries(this, selected)
                        runOnUiThread {
                            webdavEntries = entries
                            webdavLoadedFor = selected.id
                            webdavLoadingFor = ""
                            webdavError = ""
                            if (tab == 2 && overlayHost.visibility != View.VISIBLE) {
                                showTab(2)
                            }
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            webdavEntries = emptyList()
                            webdavLoadedFor = selected.id
                            webdavLoadingFor = ""
                            webdavError = e.message ?: e.toString()
                            if (tab == 2 && overlayHost.visibility != View.VISIBLE) {
                                showTab(2)
                            }
                        }
                    }
                }
            }
            column.addView(text(
                getString(R.string.webdav_loading), 15f, C.onVariant
            ).apply {
                gravity = Gravity.CENTER
                setPadding(dp(32), dp(48), dp(32), 0)
            })
            return column
        }

        val items = cloudItems(selected)
        if (items.isEmpty()) {
            column.addView(text(
                if (selected.isTelegram) getString(R.string.tg_no_entries)
                else getString(R.string.webdav_no_entries),
                15f, C.onVariant
            ).apply {
                gravity = Gravity.CENTER
                setPadding(dp(32), dp(48), dp(32), 0)
            })
            return column
        }
        val body: View = when (style) {
            "calendar" -> scrollBody { calColumn ->
                monthlyCalendarInto(
                    calColumn,
                    items,
                    dateMillis = { it.dateMillis },
                    dayCell = { dayItems, width, height ->
                        cloudItemCell(selected, dayItems.first(), width, height, dayItems)
                    },
                    onDay = { title, dayItems ->
                        openCloudDay(selected, title, dayItems)
                    }
                )
            }
            "mosaic" -> scrollBody { mosaicColumn ->
                cloudMosaicInto(mosaicColumn, selected, items)
            }
            else -> cloudGrid(selected, items)
        }
        column.addView(body, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        return column
    }

    private fun openCloudDay(
        storage: CloudStorage, title: String, items: List<CloudItem>
    ) {
        openOverlay(title) { column ->
            val width = (resources.displayMetrics.widthPixels - dp(16) - dp(8)) / 3
            items.chunked(3).forEach { chunk ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(dp(8), 0, dp(8), dp(4))
                }
                chunk.forEachIndexed { i, item ->
                    if (i > 0) row.addView(View(this), LinearLayout.LayoutParams(dp(4), 1))
                    row.addView(cloudItemCell(storage, item, width, width, items))
                }
                column.addView(row)
            }
        }
    }

    private fun cloudGrid(storage: CloudStorage, items: List<CloudItem>): View {
        val cols = columns("cloudColumns", 3)
        val adapter = object : BaseAdapter() {
            override fun getCount() = items.size
            override fun getItem(position: Int) = items[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(
                position: Int, convertView: View?, parent: ViewGroup
            ): View {
                val width = (parent.width - dp(16) - dp(4) * (cols - 1)) / cols
                val cell = cloudItemCell(storage, items[position], width, width, items)
                cell.layoutParams =
                    android.widget.AbsListView.LayoutParams(width, width)
                return cell
            }
        }
        return GridView(this).apply {
            numColumns = cols
            horizontalSpacing = dp(4)
            verticalSpacing = dp(4)
            setPadding(dp(8), dp(4), dp(8), dp(110))
            clipToPadding = false
            this.adapter = adapter
        }
    }

    private fun cloudMosaicInto(
        column: LinearLayout, storage: CloudStorage, items: List<CloudItem>
    ) {
        val pattern = listOf(210, 130, 160, 120, 190, 140, 170, 125)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(8), dp(8), 0)
        }
        val width = (resources.displayMetrics.widthPixels - dp(16) - dp(12)) / 3
        for (c in 0 until 3) {
            if (c > 0) row.addView(View(this), LinearLayout.LayoutParams(dp(6), 1))
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            items.forEachIndexed { i, item ->
                if (i % 3 == c) {
                    col.addView(
                        cloudItemCell(storage, item, width, dp(pattern[i % pattern.size]), items)
                    )
                    col.addView(View(this), LinearLayout.LayoutParams(1, dp(6)))
                }
            }
            row.addView(col, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ))
        }
        column.addView(row)
    }

    private fun cloudItemCell(
        storage: CloudStorage, item: CloudItem, width: Int, height: Int,
        siblings: List<CloudItem> = listOf(item)
    ): View {
        val telegram = item.telegram
        if (telegram != null) {
            val cell = cloudCell(storage, item, telegram, width, siblings)
            cell.layoutParams = LinearLayout.LayoutParams(width, height)
            return cell
        }
        val entry = item.webdav ?: return View(this)
        lateinit var badge: View
        val cell = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(width, height)
            background = rounded(C.containerHighest, 14)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(14).toFloat())
                }
            }
            isClickable = true
            focusable(this)
            setOnClickListener {
                if (isSelecting()) {
                    toggleCloudSelection(storage, item, siblings, badge)
                } else {
                    openWebDavEntry(storage, entry, item, siblings)
                }
            }
            setOnLongClickListener {
                if (isSelecting()) {
                    toggleCloudSelection(storage, item, siblings, badge)
                } else {
                    cloudMenu(this, storage, item, siblings)
                }
                true
            }
        }
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            tag = entry.path
        }
        cell.addView(image, match())
        val preview = WebDavService.previewFile(this, storage, entry.path)
        if (preview != null) {
            loadPreviewBitmap(image, preview, entry.path)
        } else {
            cell.addView(ImageView(this).apply {
                setImageResource(
                    if (entry.encrypted) R.drawable.ic_lock else R.drawable.ic_cloud
                )
                setColorFilter(C.onVariant)
                tag = "placeholder"
            }, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER))
            // Genera la preview una vez y la deja en interno.
            Executors.newSingleThreadExecutor().execute {
                val generated = WebDavService.ensurePreview(this, storage, entry)
                if (generated != null) {
                    runOnUiThread {
                        if (image.tag == entry.path) {
                            loadPreviewBitmap(image, generated, entry.path)
                        }
                    }
                }
            }
        }
        if (entry.isVideo) {
            cell.addView(TextView(this).apply {
                text = "▶"
                textSize = 16f
                setTextColor(Color.WHITE)
                background = rounded(Color.BLACK, 8, alpha = 140)
                setPadding(dp(6), dp(2), dp(6), dp(2))
            }, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END
            ).apply { setMargins(0, 0, dp(6), dp(6)) })
        }
        if (entry.encrypted) {
            cell.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_lock)
                setColorFilter(Color.WHITE)
            }, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.BOTTOM or Gravity.START)
                .apply { setMargins(dp(6), 0, 0, dp(6)) })
        }
        if (prefs.getBoolean("storageTags", false)) {
            cell.addView(TextView(this).apply {
                text = storage.name
                textSize = 10f
                setTextColor(Color.WHITE)
                background = rounded(Color.BLACK, 8, alpha = 140)
                setPadding(dp(5), dp(1), dp(5), dp(1))
            }, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END
            ).apply { setMargins(0, dp(5), dp(5), 0) })
        }
        badge = selectionBadge(
            cloudKey(item), selKind == 2 && selCloud.containsKey(cloudKey(item))
        )
        cell.addView(badge)
        return cell
    }

    private fun cloudMenu(
        anchor: View, storage: CloudStorage, item: CloudItem,
        siblings: List<CloudItem>
    ) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, R.string.select)
            menu.add(0, 2, 1, R.string.share)
            menu.add(0, 6, 2, R.string.edit)
            menu.add(0, 7, 3, R.string.copy_clipboard)
            menu.add(0, 8, 4, R.string.show_on_map)
            menu.add(0, 9, 5, R.string.resize)
            menu.add(0, 10, 6, R.string.properties)
            menu.add(0, 11, 7, R.string.delete_exif)
            menu.add(0, 3, 6, R.string.encrypt)
            menu.add(
                0, 4, 7,
                if (storage.isTelegram) R.string.delete_from_telegram
                else R.string.delete_from_webdav
            )
            if (!storage.isTelegram) {
                menu.add(0, 5, 8, R.string.delete_also_telegram)
            }
            setOnMenuItemClickListener { mi ->
                when (mi.itemId) {
                    1 -> startCloudSelection(storage, item, siblings)
                    2 -> {
                        startCloudSelection(storage, item, siblings)
                        shareSelected()
                    }
                    3 -> {
                        startCloudSelection(storage, item, siblings)
                        encryptSelected()
                    }
                    6 -> {
                        clearSelection()
                        startCloudSelection(storage, item, siblings)
                        withSingleSelectedImage { uri, name, mime, _, _ ->
                            launchEditor(uri, name, mime)
                        }
                    }
                    7 -> {
                        clearSelection()
                        startCloudSelection(storage, item, siblings)
                        withSingleSelectedImage { _, name, _, copyUri, _ ->
                            copyToClipboard(copyUri, name)
                        }
                    }
                    8 -> {
                        clearSelection()
                        startCloudSelection(storage, item, siblings)
                        withSingleSelectedImage { uri, name, _, _, isLocal ->
                            showOnMap(uri, name, isLocal)
                        }
                    }
                    9 -> {
                        clearSelection()
                        startCloudSelection(storage, item, siblings)
                        withSingleSelectedImage { uri, name, mime, _, _ ->
                            resizeDialog(uri, name, mime)
                        }
                    }
                    10 -> {
                        clearSelection()
                        startCloudSelection(storage, item, siblings)
                        withSingleSelectedImage { uri, name, mime, _, _ ->
                            propertiesDialog(uri, name, mime, 0L)
                        }
                    }
                    11 -> {
                        clearSelection()
                        startCloudSelection(storage, item, siblings)
                        withSingleSelectedImage { uri, name, mime, _, _ ->
                            confirmDeleteExif(uri, name, mime)
                        }
                    }
                    4 -> {
                        startCloudSelection(storage, item, siblings)
                        confirmDeleteCloud()
                    }
                    5 -> {
                        startCloudSelection(storage, item, siblings)
                        confirmDeleteCloud(alsoTelegram = true)
                    }
                }
                true
            }
            show()
        }
    }

    // Páginas del visor deslizable para Nube: la tocada ya abierta,
    // las demás se abren al llegar a ellas (vídeo WDF2 de Telegram
    // en streaming; el resto se descarga y descifra entero).
    private fun setupCloudViewer(
        storage: CloudStorage, siblings: List<CloudItem>,
        current: CloudItem, currentUri: String
    ) {
        val list = siblings.ifEmpty { listOf(current) }
        ViewerActivity.pages = list.map { item ->
            val tg = item.telegram
            val wd = item.webdav
            ViewerPage(
                uri = if (cloudKey(item) == cloudKey(current)) currentUri else null,
                name = tg?.name ?: wd?.name ?: "",
                isVideo = tg?.isVideo ?: wd?.isVideo ?: false,
                size = tg?.size ?: wd?.size ?: 0L,
                dateSeconds = item.dateMillis / 1000,
                mime = tg?.mimeType ?: wd?.mimeType
                    ?: if (tg?.isVideo == true || wd?.isVideo == true) {
                        "video/*"
                    } else {
                        "image/*"
                    },
                cloud = storage.name,
                info = listOf(
                    when {
                        tg?.format == "WDF2" -> "Cifrado WDF2 · streaming"
                        tg?.format == "WDF1" || wd?.encrypted == true ->
                            "Cifrado WDF1"
                        tg?.encrypted == true -> "Cifrado"
                        else -> "Sin cifrar"
                    },
                    if (wd != null) "Ruta: ${wd.path}" else "",
                    if (tg?.chatTitle != null) "Chat: ${tg.chatTitle}" else "",
                    if (tg?.originalMessageId != null) {
                        "Mensaje: ${tg.originalMessageId}"
                    } else {
                        ""
                    }
                ).filter { it.isNotEmpty() }.joinToString("\n"),
                ref = cloudKey(item)
            )
        }
        ViewerActivity.startIndex =
            list.indexOfFirst { cloudKey(it) == cloudKey(current) }.coerceAtLeast(0)
        val byRef = list.associateBy { cloudKey(it) }
        fun loadPage(
            page: ViewerPage,
            callback: (String?, String?) -> Unit,
            streamFirst: Boolean
        ) {
            val item = byRef[page.ref]
            if (item == null) {
                callback(null, getString(R.string.error_open))
                return
            }
            Executors.newSingleThreadExecutor().execute {
                try {
                    if (streamFirst && item.telegram != null) {
                        // Si la sonda de streaming falla, no se aborta:
                        // se descarga entero y se reproduce igual.
                        val streamUri = try {
                            TelegramService.openVideoStream(
                                this, item.telegram
                            )
                        } catch (e: Exception) {
                            TelegramIndex.recordError(
                                "Streaming de «${item.telegram.name}» no " +
                                    "arrancó (${e.message}); se descarga " +
                                    "entero."
                            )
                            null
                        }
                        if (streamUri != null) {
                            callback(streamUri, null)
                            return@execute
                        }
                    }
                    val file = when {
                        item.telegram != null -> TelegramService.downloadEntry(
                            this, item.telegram
                        ) { received, total ->
                            ViewerActivity.pageProgress?.invoke(
                                getString(R.string.tg_downloading) + " " +
                                    formatSize(received) +
                                    if (total > 0) {
                                        " / " + formatSize(total)
                                    } else {
                                        ""
                                    }
                            )
                        }
                        item.webdav != null -> WebDavService.downloadEntry(
                            this, storage, item.webdav
                        )
                        else -> throw Exception(getString(R.string.error_open))
                    }
                    callback(Uri.fromFile(file).toString(), null)
                } catch (e: Exception) {
                    callback(null, friendlyError(e))
                }
            }
        }
        ViewerActivity.pageLoader = { page, callback ->
            loadPage(page, callback, streamFirst = true)
        }
        ViewerActivity.fullPageLoader = { page, callback ->
            loadPage(page, callback, streamFirst = false)
        }
    }

    private fun loadPreviewBitmap(image: ImageView, file: java.io.File, tag: String) {
        Executors.newSingleThreadExecutor().execute {
            val bitmap = try {
                BitmapFactory.decodeFile(file.absolutePath)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (bitmap != null && image.tag == tag) image.setImageBitmap(bitmap)
            }
        }
    }

    // Tocar en Nube: descarga, descifra y abre a pantalla completa.
    private fun openWebDavEntry(
        storage: CloudStorage, entry: WebDavEntry,
        item: CloudItem, siblings: List<CloudItem>
    ) {
        val progress = AlertDialog.Builder(this)
            .setTitle(entry.name)
            .setMessage(getString(R.string.webdav_downloading))
            .setCancelable(false)
            .create()
        progress.show()
        Executors.newSingleThreadExecutor().execute {
            try {
                val file = WebDavService.downloadEntry(this, storage, entry) { received ->
                    runOnUiThread {
                        progress.setMessage(
                            getString(R.string.webdav_downloading) + " " +
                                formatSize(received) +
                                if (entry.size > 0) " / " + formatSize(entry.size) else ""
                        )
                    }
                }
                runOnUiThread {
                    progress.dismiss()
                    setupCloudViewer(
                        storage, siblings, item, Uri.fromFile(file).toString()
                    )
                    startActivity(Intent(this, ViewerActivity::class.java).apply {
                        putExtra(
                            ViewerActivity.EXTRA_URI,
                            android.net.Uri.fromFile(file).toString()
                        )
                        putExtra(ViewerActivity.EXTRA_NAME, entry.name)
                        putExtra(ViewerActivity.EXTRA_VIDEO, entry.isVideo)
                        putExtra(ViewerActivity.EXTRA_SIZE, file.length())
                        putExtra(ViewerActivity.EXTRA_DATE, entry.dateMillis / 1000)
                        putExtra(ViewerActivity.EXTRA_MIME, entry.mimeType)
                        putExtra(ViewerActivity.EXTRA_CLOUD, storage.name)
                    })
                }
            } catch (e: Exception) {
                webdavError = e.message ?: e.toString()
                runOnUiThread {
                    progress.dismiss()
                    toast(e.message ?: e.toString())
                }
            }
        }
    }

    // Subida a la nube seleccionada: Telegram o WebDAV.
    private fun uploadToSelectedCloud(items: List<MediaItem>, onlyNew: Boolean) {
        val storages = CloudStorages.load(this)
        val selected = CloudStorages.selected(this, storages)
        if (selected == null) {
            toast(getString(R.string.no_storages))
            openStorageSettings()
            return
        }
        if (selected.isTelegram) {
            uploadToTelegram(items, onlyNew)
        } else {
            uploadToWebDav(selected, items, onlyNew)
        }
    }

    private fun uploadToWebDav(
        storage: CloudStorage, items: List<MediaItem>, onlyNew: Boolean
    ) {
        if (items.isEmpty()) {
            toast(getString(R.string.no_local_photos))
            return
        }
        val progress = AlertDialog.Builder(this)
            .setTitle(getString(R.string.upload_cloud) + " · " + storage.name)
            .setMessage(getString(R.string.webdav_uploading, 0, items.size))
            .setCancelable(false)
            .create()
        progress.show()
        Executors.newSingleThreadExecutor().execute {
            try {
                val uploadItems = prepareUploadItems(items)
                val result = WebDavService.uploadItems(
                    this, storage, uploadItems, onlyNew
                ) { done, total ->
                    runOnUiThread {
                        progress.setMessage(
                            getString(R.string.webdav_uploading, done, total)
                        )
                    }
                }
                runOnUiThread {
                    progress.dismiss()
                    webdavEntries = WebDavService.cachedEntries
                    webdavLoadedFor = storage.id
                    toast(
                        getString(
                            R.string.webdav_upload_done,
                            result.uploaded, result.skipped, result.failed
                        ) + if (result.errors.isNotEmpty()) {
                            "\n" + result.errors.first()
                        } else {
                            ""
                        }
                    )
                    if (tab == 2 || tab == 3) showTab(tab)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    progress.dismiss()
                    toast(e.message ?: e.toString())
                }
            }
        }
    }

    private fun cloudCell(
        storage: CloudStorage, item: CloudItem, entry: TelegramEntry,
        width: Int, siblings: List<CloudItem>
    ): View {
        lateinit var badge: View
        val cell = FrameLayout(this).apply {
            background = rounded(C.containerHighest, 14)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(14).toFloat())
                }
            }
            isClickable = true
            focusable(this)
            setOnClickListener {
                if (isSelecting()) {
                    toggleCloudSelection(storage, item, siblings, badge)
                } else {
                    openCloudEntry(storage, entry, item, siblings)
                }
            }
            setOnLongClickListener {
                if (isSelecting()) {
                    toggleCloudSelection(storage, item, siblings, badge)
                } else {
                    cloudMenu(this, storage, item, siblings)
                }
                true
            }
        }
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        cell.addView(image, match())
        val preview = TelegramIndex.previewFile(this, entry)
        if (preview != null) {
            Executors.newSingleThreadExecutor().execute {
                val bitmap = try {
                    BitmapFactory.decodeFile(preview.absolutePath)
                } catch (e: Exception) {
                    null
                }
                runOnUiThread { if (bitmap != null) image.setImageBitmap(bitmap) }
            }
        } else {
            cell.addView(ImageView(this).apply {
                setImageResource(
                    if (entry.encrypted) R.drawable.ic_lock else R.drawable.ic_cloud
                )
                setColorFilter(C.onVariant)
            }, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER))
        }
        if (entry.isVideo) {
            cell.addView(TextView(this).apply {
                text = "▶"
                textSize = 16f
                setTextColor(Color.WHITE)
                background = rounded(Color.BLACK, 8, alpha = 140)
                setPadding(dp(6), dp(2), dp(6), dp(2))
            }, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END
            ).apply { setMargins(0, 0, dp(6), dp(6)) })
        }
        if (entry.encrypted) {
            cell.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_lock)
                setColorFilter(Color.WHITE)
            }, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.BOTTOM or Gravity.START)
                .apply { setMargins(dp(6), 0, 0, dp(6)) })
        }
        badge = selectionBadge(
            cloudKey(item), selKind == 1 && selCloud.containsKey(cloudKey(item))
        )
        cell.addView(badge)
        return cell
    }

    // Tocar en Nube → Telegram: un vídeo WDF2 se reproduce en
    // streaming sin descargar el archivo entero; un vídeo antiguo
    // WDF1 o una imagen se descargan y descifran como hasta ahora.
    private fun openCloudEntry(
        storage: CloudStorage, entry: TelegramEntry,
        item: CloudItem, siblings: List<CloudItem>
    ) {
        val maybeStreaming = entry.encrypted && entry.format != "WDF1"
        val progress = AlertDialog.Builder(this)
            .setTitle(entry.name)
            .setMessage(
                getString(
                    if (maybeStreaming) R.string.tg_streaming
                    else R.string.tg_downloading
                )
            )
            .setCancelable(false)
            .create()
        progress.show()
        Executors.newSingleThreadExecutor().execute {
            try {
                val streamUri = try {
                    TelegramService.openVideoStream(this, entry)
                } catch (e: Exception) {
                    TelegramIndex.recordError(
                        "Streaming de «${entry.name}» no arrancó " +
                            "(${e.message}); se descarga entero."
                    )
                    null
                }
                val resultUri = streamUri ?: Uri.fromFile(
                    TelegramService.downloadEntry(this, entry) { received, total ->
                        runOnUiThread {
                            progress.setMessage(
                                getString(R.string.tg_downloading) + " " +
                                    formatSize(received) +
                                    if (total > 0) {
                                        " / " + formatSize(total)
                                    } else {
                                        ""
                                    }
                            )
                        }
                    }
                ).toString()
                TelegramIndex.load(this)
                val corrected = TelegramIndex.entries.firstOrNull {
                    it.key == entry.key
                } ?: entry
                val actualVideo = corrected.isVideo ||
                    WdfStreamServer.isStreamUri(resultUri)
                runOnUiThread {
                    progress.dismiss()
                    setupCloudViewer(storage, siblings, item, resultUri)
                    startActivity(Intent(this, ViewerActivity::class.java).apply {
                        putExtra(ViewerActivity.EXTRA_URI, resultUri)
                        putExtra(ViewerActivity.EXTRA_NAME, corrected.name)
                        putExtra(ViewerActivity.EXTRA_VIDEO, actualVideo)
                        putExtra(ViewerActivity.EXTRA_SIZE, entry.size)
                        putExtra(
                            ViewerActivity.EXTRA_DATE,
                            parseIsoMillis(entry.date) / 1000
                        )
                        putExtra(ViewerActivity.EXTRA_CLOUD, "Telegram")
                        putExtra(
                            ViewerActivity.EXTRA_MIME,
                            corrected.mimeType
                                ?: if (actualVideo) "video/mp4" else "image/*"
                        )
                    })
                }
            } catch (e: Exception) {
                TelegramIndex.recordError(e.message ?: e.toString())
                runOnUiThread {
                    progress.dismiss()
                    toast(friendlyError(e))
                }
            }
        }
    }

}
