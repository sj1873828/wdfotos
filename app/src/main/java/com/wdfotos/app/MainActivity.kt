package com.wdfotos.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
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
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

// Colores del tema oscuro de pho (semilla turquesa 02FED1, Material 3).
object C {
    val surface = Color.rgb(14, 21, 19)
    val container = Color.rgb(27, 36, 33)
    val containerHigh = Color.rgb(37, 48, 44)
    val containerHighest = Color.rgb(46, 54, 51)
    val onSurface = Color.rgb(222, 228, 224)
    val onVariant = Color.rgb(191, 201, 197)
    val primary = Color.rgb(79, 216, 192)
    val primaryContainer = Color.rgb(0, 80, 74)
    val onPrimaryContainer = Color.rgb(111, 247, 227)
    val secondaryContainer = Color.rgb(58, 74, 70)
    val onSecondaryContainer = Color.rgb(210, 232, 226)
}

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private var allItems: List<MediaItem> = emptyList()
    private var tab = 0
    private lateinit var pageHost: FrameLayout
    private lateinit var overlayHost: FrameLayout
    private val navItems = ArrayList<LinearLayout>()
    private var localBucket: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("wdfotos", Context.MODE_PRIVATE)
        val root = FrameLayout(this).apply { setBackgroundColor(C.surface) }
        pageHost = FrameLayout(this)
        root.addView(pageHost, match())
        root.addView(buildNavBar(), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(64), Gravity.BOTTOM
        ).apply { setMargins(dp(28), 0, dp(28), dp(12)) })
        overlayHost = FrameLayout(this).apply { visibility = View.GONE }
        root.addView(overlayHost, match())
        setContentView(root)
        showTab(0)
        if (hasPermission()) loadGallery() else requestPermissions(requiredPermissions(), 1)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (hasPermission()) loadGallery() else showTab(tab)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (overlayHost.visibility == View.VISIBLE) closeOverlay()
        else super.onBackPressed()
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
            runOnUiThread { allItems = items; showTab(tab) }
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
                setOnClickListener { showTab(index) }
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

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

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
            textSize = 32f
            setTextColor(C.onSurface)
            typeface = Typeface.create("cursive", Typeface.NORMAL)
            setPadding(dp(6), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        actions.forEach { bar.addView(it) }
        return bar
    }

    private fun sectionTitle(s: String): View = text(s, 22f, bold = true).apply {
        setPadding(dp(16), dp(20), dp(16), dp(8))
    }

    private fun thumbCell(item: MediaItem, width: Int, height: Int): View {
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
            setOnClickListener { openViewer(item) }
            setOnLongClickListener { thumbMenu(it, item); true }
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
        Thumbnails.load(this, item) { bitmap ->
            if (image.tag == item.id && bitmap != null) image.setImageBitmap(bitmap)
        }
        return cell
    }

    private fun openViewer(item: MediaItem) {
        startActivity(Intent(this, ViewerActivity::class.java).apply {
            putExtra(ViewerActivity.EXTRA_URI, item.uri.toString())
            putExtra(ViewerActivity.EXTRA_NAME, item.name)
            putExtra(ViewerActivity.EXTRA_VIDEO, item.isVideo)
            putExtra(ViewerActivity.EXTRA_SIZE, item.sizeBytes)
            putExtra(ViewerActivity.EXTRA_DATE, item.dateAdded)
            putExtra(ViewerActivity.EXTRA_MIME, item.mimeType)
        })
    }

    private fun thumbMenu(anchor: View, item: MediaItem) {
        val pinned = pinnedIds().contains(item.id)
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, if (pinned) R.string.unpin else R.string.pin)
            menu.add(0, 2, 1, R.string.add_to_album)
            menu.add(0, 3, 2, R.string.share)
            setOnMenuItemClickListener { mi ->
                when (mi.itemId) {
                    1 -> { togglePin(item.id); showTab(tab) }
                    2 -> addToAlbumDialog(item)
                    3 -> share(item)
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
            else -> R.drawable.ic_collections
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
                menu.add(0, 2, 1, R.string.settings)
                setOnMenuItemClickListener { mi ->
                    if (mi.itemId == 1) createAlbumDialog() else openSettings()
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
        val body = when (style) {
            "grid" -> gridView(allItems, columns("localColumns", 3))
            "mosaic" -> scrollBody { mosaicInto(it, allItems) }
            "calendar" -> scrollBody { calendarInto(it, allItems) }
            else -> scrollBody { sectionsInto(it) }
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
            row.addView(thumbCell(item, dp(sizeDp), dp(sizeDp)))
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

    private fun sectionsInto(column: LinearLayout) {
        val now = Calendar.getInstance()
        val fmt = SimpleDateFormat("EEEE, d 'de' MMMM 'de' yyyy", Locale("es"))
        column.addView(text(fmt.format(Date()), 14f, C.onVariant).apply {
            setPadding(dp(16), dp(8), dp(16), 0)
        })
        fun cal(item: MediaItem) = Calendar.getInstance().apply {
            timeInMillis = item.dateAdded * 1000
        }
        val memories = allItems.filter {
            val c = cal(it)
            c.get(Calendar.YEAR) < now.get(Calendar.YEAR) &&
                c.get(Calendar.MONTH) == now.get(Calendar.MONTH)
        }.take(30)
        section(column, getString(R.string.memories), memories, 150)
        val pinned = allItems.filter { pinnedIds().contains(it.id) }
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
        val today = allItems.filter {
            val c = cal(it)
            c.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
                c.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
        }
        val week = allItems.filter {
            it.dateAdded * 1000 > System.currentTimeMillis() - 7L * 24 * 3600 * 1000
        }.take(30)
        section(column, getString(R.string.today), today)
        section(column, getString(R.string.this_week), week)
        section(column, getString(R.string.recent), allItems.take(30))
        if (allItems.isEmpty()) {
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
            card.addView(thumbCell(items.first(), dp(110), dp(110)))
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
        prefs.getInt(key, def).coerceIn(2, 10)

    private fun gridView(items: List<MediaItem>, cols: Int): View {
        val adapter = object : BaseAdapter() {
            override fun getCount() = items.size
            override fun getItem(position: Int) = items[position]
            override fun getItemId(position: Int) = items[position].id
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val width = (parent.width - dp(16) - dp(4) * (cols - 1)) / cols
                val cell = thumbCell(items[position], width, width)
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
                    col.addView(thumbCell(item, width, dp(pattern[i % pattern.size])))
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
        val monthFmt = SimpleDateFormat("MMMM 'de' yyyy", Locale("es"))
        val dayFmt = SimpleDateFormat("EEEE, d 'de' MMMM", Locale("es"))
        val byMonth = items.groupBy {
            val c = Calendar.getInstance().apply { timeInMillis = it.dateAdded * 1000 }
            c.get(Calendar.YEAR) * 100 + c.get(Calendar.MONTH)
        }.toSortedMap(compareByDescending { it })
        val width = (resources.displayMetrics.widthPixels - dp(16) - dp(12)) / 4
        byMonth.values.forEach { monthItems ->
            column.addView(text(
                monthFmt.format(Date(monthItems.first().dateAdded * 1000))
                    .replaceFirstChar { it.uppercase() }, 22f, bold = true
            ).apply { setPadding(dp(16), dp(20), dp(16), dp(4)) })
            val byDay = monthItems.groupBy {
                Calendar.getInstance().apply { timeInMillis = it.dateAdded * 1000 }
                    .get(Calendar.DAY_OF_MONTH)
            }.toSortedMap(compareByDescending { it })
            byDay.values.forEach { dayItems ->
                column.addView(text(
                    dayFmt.format(Date(dayItems.first().dateAdded * 1000))
                        .replaceFirstChar { it.uppercase() }, 16f
                ).apply { setPadding(dp(16), dp(10), dp(16), dp(6)) })
                dayItems.chunked(4).forEach { chunk ->
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(dp(8), 0, dp(8), dp(4))
                    }
                    chunk.forEachIndexed { i, item ->
                        if (i > 0) row.addView(View(this), LinearLayout.LayoutParams(dp(4), 1))
                        row.addView(thumbCell(item, width, width))
                    }
                    column.addView(row)
                }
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
            root.addView(cloudEmpty(), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            ))
            return root
        }
        if (!hasPermission()) {
            root.addView(permissionBlock())
            return root
        }
        val items = if (localBucket == null) allItems
            else allItems.filter { it.bucket == localBucket }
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
            menu.add(0, 5, 3, R.string.zoom_in)
            menu.add(0, 6, 4, R.string.zoom_out)
            setOnMenuItemClickListener { mi ->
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

    private fun checkLabel(res: Int, checked: Boolean): String =
        (if (checked) "✓ " else "") + getString(res)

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

    private fun syncPage(): View {
        val frame = FrameLayout(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(8), dp(6))
        }
        header.addView(text(getString(R.string.cloud_sync), 28f).apply {
            maxLines = 1
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(iconButton(R.drawable.ic_settings).apply {
            setOnClickListener { openSettings() }
        })
        header.addView(text(
            getString(R.string.not_sync_count, 0), 13f, C.onVariant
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
            toastPhase(3)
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
        root.addView(text(getString(R.string.set_remote_storage), 15f, C.onVariant).apply {
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(72), dp(32), 0)
        })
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
            setOnClickListener { toastPhase(3) }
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
            setOnClickListener { openStorageSettings() }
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
            setPadding(0, 0, 0, dp(32))
        }
        fill(column)
        root.addView(ScrollView(this).apply { addView(column) },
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
            ) { toastPhase(2) })
            column.addView(listRow(
                R.drawable.ic_cloud_sync, getString(R.string.background_sync)
            ) { toastPhase(3) })
            column.addView(listRow(
                R.drawable.ic_tv, getString(R.string.view_mode),
                getString(R.string.view_mode_mobile)
            ) { toastPhase(4) })
            column.addView(listRow(
                R.drawable.ic_brightness, getString(R.string.theme_mode),
                getString(R.string.theme_dark)
            ))
            column.addView(listRow(
                R.drawable.ic_palette, getString(R.string.accent_color),
                getString(R.string.accent_default)
            ))
            column.addView(listRow(
                R.drawable.ic_bell, getString(R.string.notifications),
                getString(R.string.notifications_desc)
            ) { toastPhase(3) })
            column.addView(listRow(
                R.drawable.ic_lock, getString(R.string.encryption),
                getString(R.string.encryption_desc)
            ) { toastPhase(3) })
            column.addView(listRow(
                R.drawable.ic_album, getString(R.string.about),
                getString(R.string.version_label)
            ))
        }
    }

    private fun openStorageSettings() {
        openOverlay(getString(R.string.storage_setting)) { column ->
            column.addView(text(
                getString(R.string.no_storages), 15f, C.onVariant
            ).apply { setPadding(dp(20), dp(16), dp(20), dp(8)) })
            column.addView(listRow(
                R.drawable.ic_cloud, getString(R.string.add_webdav),
                getString(R.string.webdav_desc)
            ) { toastPhase(3) })
            column.addView(listRow(
                R.drawable.ic_send, getString(R.string.telegram),
                getString(R.string.telegram_desc)
            ) { toastPhase(2) })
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
                row.addView(thumbCell(items.first(), dp(56), dp(56)))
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
                column.addView(row)
            }
        }
    }

    private fun openAlbum(name: String, items: List<MediaItem>) {
        openOverlay(name) { column ->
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
                        row.addView(thumbCell(item, width, width))
                    }
                    column.addView(row)
                }
            }
        }
    }
}
