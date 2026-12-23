package com.wdfotos.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Editor de imágenes de wdFotos, pantalla completa y nativo
// (Views/Canvas, sin Compose y sin librerías de edición).
//
// La disposición está inspirada en el editor de wdgallery-android
// (uGeek, GPL-3.0): acciones primarias abajo (Filtros,
// Recortar/Girar, Dibujar) y guardar como copia. No se ha copiado
// código de ese proyecto: esta es una reimplementación propia con el
// tema, el acento y el modo TV de wdFotos. Ver README.md.
class ImageEditorActivity : Activity() {

    companion object {
        const val EXTRA_URI = "editor_uri"
        const val EXTRA_NAME = "editor_name"
        const val EXTRA_MIME = "editor_mime"
        const val RESULT_URI = "saved_uri"
        const val RESULT_NAME = "saved_name"
        const val RESULT_SIZE = "saved_size"
        const val RESULT_MIME = "saved_mime"
        const val RESULT_UPLOAD = "saved_upload"
        const val UPLOAD_NONE = "none"
        const val UPLOAD_SELECTED = "selected"
        const val UPLOAD_TELEGRAM = "telegram"
        private const val MAX_SIDE = 2048
        private const val MAX_UNDO = 10
    }

    private enum class Mode { FILTERS, CROP, DRAW }

    private data class Stroke(
        val points: MutableList<PointF>,
        val color: Int,
        val widthPx: Float
    )

    private data class UndoEntry(val bitmap: Bitmap, val changes: List<String>)

    private var sourceUri: Uri? = null
    private var sourceName: String = ""
    private var sourceMime: String = "image/*"

    private var original: Bitmap? = null
    private var bitmap: Bitmap? = null
    private val undoStack = ArrayDeque<UndoEntry>()
    private val changes = ArrayList<String>()
    private var mode = Mode.FILTERS

    // Ajustes con vista previa (se aplican al cambiar de panel o guardar).
    private var brightness = 0
    private var contrast = 0
    private var saturation = 0

    // Recorte: rectángulo en coordenadas del bitmap y proporción
    // elegida (null = libre).
    private var cropRatio: Float? = null
    private var cropRatioLabel = "Libre"
    private var cropRect = RectF()
    private var cropResizeWithDpad = false

    // Dibujo: trazos aún sin aplicar sobre el bitmap.
    private val strokes = ArrayList<Stroke>()
    private var drawColor = Color.RED
    private var drawWidth = 12 // 1..50, relativo al tamaño de la imagen
    private var cursorPoint: PointF? = null
    private var penDown = false

    private var savedCopy: ImageEditSupport.SavedCopy? = null
    private var savedChangesCount = -1

    private lateinit var canvasView: EditorCanvas
    private lateinit var panelHost: FrameLayout
    private lateinit var hintView: TextView
    private lateinit var undoButton: ImageView
    private val primaryButtons = ArrayList<LinearLayout>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        C.load(this)
        sourceUri = intent.getStringExtra(EXTRA_URI)?.let { Uri.parse(it) }
        sourceName = intent.getStringExtra(EXTRA_NAME) ?: ""
        sourceMime = intent.getStringExtra(EXTRA_MIME) ?: "image/*"
        setContentView(buildLayout())
        loadImage()
    }

    // ---------- Diseño ----------

    private fun buildLayout(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
            )
            view.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }

        // Cabecera: volver, título con el nombre, deshacer y guardar.
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(C.primary)
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        top.addView(iconButton(R.drawable.ic_back, getString(R.string.editor_back)) {
            onBackPressed()
        })
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        titles.addView(text(getString(R.string.editor_title), 19f, Color.BLACK, bold = true))
        titles.addView(text(sourceName, 12f, Color.argb(190,0,0,0)).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
        })
        top.addView(titles)
        undoButton = iconButton(R.drawable.ic_undo, getString(R.string.editor_undo)) {
            undoLast()
        }
        top.addView(undoButton)
        // Guardar como (✓) y Compartir en la barra, como wdgallery.
        top.addView(iconButton(R.drawable.ic_check, getString(R.string.editor_save_as)) {
            saveCopy()
        })
        top.addView(iconButton(R.drawable.ic_share, getString(R.string.share)) {
            shareEdited()
        })
        top.addView(iconButton(R.drawable.ic_more_vert, getString(R.string.more_options)) {
            showEditorMenu(it)
        })
        root.addView(top)

        // Lienzo a pantalla completa entre cabecera y paneles.
        canvasView = EditorCanvas()
        val canvasHost = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(canvasView, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        root.addView(canvasHost, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        hintView = text("", 12f, Color.rgb(170,170,170)).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), 0)
        }
        root.addView(hintView)

        panelHost = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        root.addView(panelHost)

        // Acciones primarias, como en el editor de referencia:
        // Filtros, Recortar/Girar y Dibujar.
        val primary = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.argb(235, 0, 0, 0))
            setPadding(dp(10), dp(6), dp(10), dp(8))
        }
        val defs = listOf(
            Triple(R.drawable.ic_filter, R.string.editor_filters, Mode.FILTERS),
            Triple(R.drawable.ic_crop, R.string.editor_crop_rotate, Mode.CROP),
            Triple(R.drawable.ic_draw, R.string.editor_draw, Mode.DRAW)
        )
        for ((icon, label, target) in defs) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                isClickable = true
                focusable(this)
                setOnClickListener { switchMode(target) }
            }
            item.contentDescription = getString(label)
            item.addView(ImageView(this).apply {
                setImageResource(icon)
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            })
            primaryButtons.add(item)
            primary.addView(item, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
        root.addView(primary)
        refreshPrimary()
        showPanel()
        root.requestApplyInsets()
        return root
    }

    private fun refreshPrimary() {
        val modes = listOf(Mode.FILTERS, Mode.CROP, Mode.DRAW)
        primaryButtons.forEachIndexed { index, item ->
            val selected = modes[index] == mode
            item.background = null
            val color = if (selected) C.primary else Color.WHITE
            (item.getChildAt(0) as ImageView).setColorFilter(color)
        }
        hintView.text = when (mode) {
            Mode.FILTERS -> getString(R.string.editor_hint_filters)
            Mode.CROP -> getString(R.string.editor_hint_crop)
            Mode.DRAW -> getString(R.string.editor_hint_draw)
        }
        undoButton.alpha = if (canUndo()) 1f else 0.35f
    }

    private fun canUndo(): Boolean =
        strokes.isNotEmpty() || brightness != 0 || contrast != 0 ||
            saturation != 0 || undoStack.isNotEmpty()

    // ---------- Paneles ----------

    private fun showPanel() {
        panelHost.removeAllViews()
        val panel = when (mode) {
            Mode.FILTERS -> filtersPanel()
            Mode.CROP -> cropPanel()
            Mode.DRAW -> drawPanel()
        }
        panelHost.addView(panel)
        refreshPrimary()
    }

    private fun filtersPanel(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(2))
        }
        // Filtros con miniatura de la propia foto, en fila
        // horizontal como el editor de wdgallery.
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val filters = listOf<Triple<Int, ColorMatrix?, () -> Unit>>(
            Triple(R.string.editor_filter_original, null) { applyOriginal() },
            Triple(R.string.editor_filter_bw, saturationMatrix(0f)) {
                applyFilter(getString(R.string.editor_filter_bw), saturationMatrix(0f))
            },
            Triple(R.string.editor_filter_sepia, sepiaMatrix()) {
                applyFilter(getString(R.string.editor_filter_sepia), sepiaMatrix())
            },
            Triple(R.string.editor_filter_warm, warmMatrix()) {
                applyFilter(getString(R.string.editor_filter_warm), warmMatrix())
            },
            Triple(R.string.editor_filter_cold, coldMatrix()) {
                applyFilter(getString(R.string.editor_filter_cold), coldMatrix())
            },
            Triple(R.string.editor_filter_vintage, vintageMatrix()) {
                applyFilter(getString(R.string.editor_filter_vintage), vintageMatrix())
            },
            Triple(R.string.editor_filter_contrast, contrastMatrix()) {
                applyFilter(getString(R.string.editor_filter_contrast), contrastMatrix())
            },
            Triple(R.string.editor_filter_invert, invertMatrix()) {
                applyFilter(getString(R.string.editor_filter_invert), invertMatrix())
            }
        )
        for ((labelRes, matrix, action) in filters) {
            chips.addView(filterThumb(getString(labelRes), matrix, action))
        }
        column.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        })
        column.addView(sliderRow(R.string.editor_brightness, brightness) {
            brightness = it
            canvasView.invalidate()
            refreshPrimary()
        })
        column.addView(sliderRow(R.string.editor_contrast, contrast) {
            contrast = it
            canvasView.invalidate()
            refreshPrimary()
        })
        column.addView(sliderRow(R.string.editor_saturation, saturation) {
            saturation = it
            canvasView.invalidate()
            refreshPrimary()
        })
        return column
    }

    private fun cropPanel(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(2))
        }
        val ratios = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val defs = listOf(
            getString(R.string.editor_crop_free) to null,
            "1:1" to 1f,
            "4:3" to 4f / 3f,
            "16:9" to 16f / 9f
        )
        for ((label, ratio) in defs) {
            ratios.addView(chip(label, selected = cropRatioLabel == label ||
                (ratio == null && cropRatio == null)) {
                cropRatio = ratio
                cropRatioLabel = label
                centerCropRect()
                canvasView.invalidate()
                showPanel()
            })
        }
        column.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(ratios)
        })
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        // Fila de iconos de transformar, como wdgallery: girar,
        // voltear H/V, centrar y aplicar recorte.
        actions.gravity = Gravity.CENTER
        actions.addView(panelIcon(R.drawable.ic_rotate_right, R.string.editor_rotate) { rotate90() })
        actions.addView(panelIcon(R.drawable.ic_flip_h, R.string.editor_flip_h) { flip(horizontal = true) })
        actions.addView(panelIcon(R.drawable.ic_flip_v, R.string.editor_flip_v) { flip(horizontal = false) })
        actions.addView(panelIcon(R.drawable.ic_crop, R.string.editor_crop_center) {
            centerCropRect()
            canvasView.invalidate()
        })
        actions.addView(panelIcon(R.drawable.ic_check, R.string.editor_crop_apply) { applyCrop() })
        column.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(actions)
        })
        return column
    }

    private fun drawPanel(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(2))
        }
        val colors = listOf(
            Color.WHITE, Color.BLACK, Color.RED, Color.rgb(255, 140, 0),
            Color.YELLOW, Color.rgb(40, 200, 90), C.primary,
            Color.rgb(40, 130, 255), Color.rgb(150, 80, 255),
            Color.rgb(255, 90, 170)
        )
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (color in colors) {
            row.addView(View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    setStroke(
                        dp(if (color == drawColor) 3 else 1),
                        if (color == drawColor) C.primary else Color.rgb(190,190,190)
                    )
                }
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                    rightMargin = dp(8)
                }
                isClickable = true
                focusable(this)
                contentDescription = getString(R.string.editor_draw_color)
                setOnClickListener {
                    drawColor = color
                    showPanel()
                }
            })
        }
        column.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        })
        val widthRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        widthRow.addView(text(getString(R.string.editor_draw_width), 13f, Color.rgb(190,190,190)))
        val seek = SeekBar(this).apply {
            max = 49
            progress = drawWidth - 1
            progressTintList = ColorStateList.valueOf(C.primary)
            thumbTintList = ColorStateList.valueOf(C.primary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    drawWidth = value + 1
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        widthRow.addView(seek)
        widthRow.addView(chip(getString(R.string.editor_draw_undo_stroke)) {
            if (strokes.isNotEmpty()) strokes.removeAt(strokes.size - 1)
            canvasView.invalidate()
            refreshPrimary()
        })
        widthRow.addView(chip(getString(R.string.editor_draw_clear)) {
            strokes.clear()
            penDown = false
            canvasView.invalidate()
            refreshPrimary()
        })
        column.addView(widthRow)
        return column
    }

    private fun panelIcon(icon: Int, labelRes: Int, onClick: () -> Unit): View =
        ImageView(this).apply {
            setImageResource(icon)
            setColorFilter(Color.WHITE)
            contentDescription = getString(labelRes)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(48)).apply {
                rightMargin = dp(6)
            }
            isClickable = true
            focusable(this)
            setOnClickListener { onClick() }
        }

    private fun chip(
        label: String,
        selected: Boolean = false,
        accent: Boolean = false,
        onClick: () -> Unit
    ): View = text(
        label, 14f,
        if (selected || accent) Color.BLACK else Color.WHITE,
        bold = selected || accent
    ).apply {
        background = rounded(
            if (selected || accent) C.primary else Color.rgb(38,38,38), 18
        )
        setPadding(dp(14), dp(9), dp(14), dp(9))
        isClickable = true
        focusable(this)
        setOnClickListener { onClick(this) }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(8) }
    }

    private fun sliderRow(
        labelRes: Int, value: Int, onChange: (Int) -> Unit
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(text(getString(labelRes), 13f, Color.rgb(190,190,190)).apply {
            layoutParams = LinearLayout.LayoutParams(dp(92), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        val valueView = text(value.toString(), 13f, Color.rgb(190,190,190)).apply {
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(dp(36), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val seek = SeekBar(this).apply {
            max = 200
            progress = value + 100
            progressTintList = ColorStateList.valueOf(C.primary)
            thumbTintList = ColorStateList.valueOf(C.primary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val newValue = progress - 100
                    valueView.text = newValue.toString()
                    onChange(newValue)
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        row.addView(seek)
        row.addView(valueView)
        return row
    }

    // ---------- Carga y cambios ----------

    private fun loadImage() {
        val uri = sourceUri
        if (uri == null) {
            toast(getString(R.string.editor_open_error))
            finish()
            return
        }
        val progress = AlertDialog.Builder(this)
            .setTitle(R.string.edit)
            .setMessage(R.string.editor_loading)
            .setCancelable(false)
            .create()
        progress.show()
        Executors.newSingleThreadExecutor().execute {
            val loaded = try {
                ImageEditSupport.decodeOriented(this, uri, sourceName, MAX_SIDE)
            } catch (e: Throwable) {
                null
            }
            runOnUiThread {
                progress.dismiss()
                if (loaded == null) {
                    toast(getString(R.string.editor_open_error))
                    finish()
                } else {
                    original = loaded
                    bitmap = loaded
                    centerCropRect()
                    canvasView.invalidate()
                    refreshPrimary()
                    if (C.tvMode) primaryButtons.firstOrNull()?.requestFocus()
                }
            }
        }
    }

    private fun switchMode(target: Mode) {
        if (target == mode) return
        // Al salir de un panel se aplica lo que estaba en vista previa.
        if (mode == Mode.FILTERS) bakeAdjustments()
        if (mode == Mode.DRAW) bakeStrokes()
        mode = target
        if (mode == Mode.CROP) centerCropRect()
        if (mode == Mode.DRAW && cursorPoint == null) {
            bitmap?.let { cursorPoint = PointF(it.width / 2f, it.height / 2f) }
        }
        showPanel()
        canvasView.invalidate()
    }

    private fun pushUndo() {
        val current = bitmap ?: return
        undoStack.addLast(UndoEntry(current, changes.toList()))
        while (undoStack.size > MAX_UNDO) {
            val dropped = undoStack.removeFirst()
            if (dropped.bitmap !== original && dropped.bitmap !== bitmap) {
                dropped.bitmap.recycle()
            }
        }
    }

    private fun applyBitmap(newBitmap: Bitmap, changeLabel: String) {
        pushUndo()
        bitmap = newBitmap
        changes.add(changeLabel)
        centerCropRect()
        canvasView.invalidate()
        refreshPrimary()
    }

    private fun undoLast() {
        when {
            mode == Mode.DRAW && strokes.isNotEmpty() -> {
                strokes.removeAt(strokes.size - 1)
                penDown = false
            }
            brightness != 0 || contrast != 0 || saturation != 0 -> {
                brightness = 0
                contrast = 0
                saturation = 0
                if (mode == Mode.FILTERS) showPanel()
            }
            undoStack.isNotEmpty() -> {
                val entry = undoStack.removeLast()
                val replaced = bitmap
                bitmap = entry.bitmap
                changes.clear()
                changes.addAll(entry.changes)
                if (replaced != null && replaced !== original &&
                    replaced !== entry.bitmap &&
                    undoStack.none { it.bitmap === replaced }
                ) {
                    replaced.recycle()
                }
                centerCropRect()
            }
            else -> toast(getString(R.string.editor_nothing_undo))
        }
        canvasView.invalidate()
        refreshPrimary()
    }

    // ---------- Filtros y ajustes ----------

    private fun saturationMatrix(saturation: Float): ColorMatrix =
        ColorMatrix().apply { setSaturation(saturation) }

    private fun sepiaMatrix(): ColorMatrix = ColorMatrix(
        floatArrayOf(
            0.393f, 0.769f, 0.189f, 0f, 0f,
            0.349f, 0.686f, 0.168f, 0f, 0f,
            0.272f, 0.534f, 0.131f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
    )

    private fun invertMatrix(): ColorMatrix = ColorMatrix(
        floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f
        )
    )

    private fun warmMatrix(): ColorMatrix = ColorMatrix(
        floatArrayOf(
            1.12f, 0f, 0f, 0f, 8f,
            0f, 1.02f, 0f, 0f, 2f,
            0f, 0f, 0.88f, 0f, -8f,
            0f, 0f, 0f, 1f, 0f
        )
    )

    private fun coldMatrix(): ColorMatrix = ColorMatrix(
        floatArrayOf(
            0.9f, 0f, 0f, 0f, -6f,
            0f, 1.0f, 0f, 0f, 0f,
            0f, 0f, 1.14f, 0f, 10f,
            0f, 0f, 0f, 1f, 0f
        )
    )

    private fun vintageMatrix(): ColorMatrix {
        val matrix = sepiaMatrix()
        matrix.postConcat(saturationMatrix(0.65f))
        return matrix
    }

    private fun contrastMatrix(): ColorMatrix = ColorMatrix(
        floatArrayOf(
            1.3f, 0f, 0f, 0f, -38f,
            0f, 1.3f, 0f, 0f, -38f,
            0f, 0f, 1.3f, 0f, -38f,
            0f, 0f, 0f, 1f, 0f
        )
    )

    private fun filterThumb(
        label: String, matrix: ColorMatrix?, onClick: () -> Unit
    ): View {
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            focusable(this)
            contentDescription = label
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(10) }
        }
        val thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
            background = rounded(Color.rgb(38, 38, 38), 8)
            clipToOutline = true
            if (matrix != null) {
                colorFilter = ColorMatrixColorFilter(matrix)
            }
        }
        val source = bitmap ?: original
        if (source != null) {
            val side = min(160, min(source.width, source.height))
            val cropped = Bitmap.createBitmap(
                source, (source.width - side) / 2,
                (source.height - side) / 2, side, side
            )
            thumb.setImageBitmap(cropped)
        }
        item.addView(thumb)
        item.addView(text(label, 11.5f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(0, dp(4), 0, 0)
        })
        return item
    }

    private fun showEditorMenu(anchor: View) {
        android.widget.PopupMenu(this, anchor).apply {
            menu.add(getString(R.string.editor_save_as))
            menu.add(getString(R.string.share))
            menu.add(getString(R.string.editor_undo))
            setOnMenuItemClickListener { item ->
                when (item.title) {
                    getString(R.string.editor_save_as) -> saveCopy()
                    getString(R.string.share) -> shareEdited()
                    else -> undoLast()
                }
                true
            }
            show()
        }
    }

    private fun shareEdited() {
        if (bitmap == null) return
        if (mode == Mode.CROP && !cropIsFull()) applyCrop() else {
            bakeAdjustments()
            bakeStrokes()
        }
        val current = bitmap ?: return
        Executors.newSingleThreadExecutor().execute {
            try {
                val dir = java.io.File(cacheDir, "share").apply { mkdirs() }
                val file = java.io.File(dir, "wdFotos-editada.jpg")
                java.io.FileOutputStream(file).use { out ->
                    current.compress(Bitmap.CompressFormat.JPEG, 92, out)
                }
                runOnUiThread {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "image/jpeg"
                        putExtra(Intent.EXTRA_STREAM, ShareProvider.uriFor(file))
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(send, getString(R.string.share)))
                }
            } catch (e: Exception) {
                runOnUiThread { toast(e.message ?: e.toString()) }
            }
        }
    }

    private fun adjustMatrix(): ColorMatrix {
        val matrix = ColorMatrix()
        matrix.setSaturation((100 + saturation) / 100f)
        val factor = (100 + contrast) / 100f
        val translate = (1f - factor) * 127.5f + brightness * 2.55f
        val contrastMatrix = ColorMatrix(
            floatArrayOf(
                factor, 0f, 0f, 0f, translate,
                0f, factor, 0f, 0f, translate,
                0f, 0f, factor, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        matrix.postConcat(contrastMatrix)
        return matrix
    }

    private fun bakeMatrix(matrix: ColorMatrix): Bitmap? {
        val current = bitmap ?: return null
        val result = Bitmap.createBitmap(
            current.width, current.height, Bitmap.Config.ARGB_8888
        )
        val paint = Paint().apply {
            colorFilter = ColorMatrixColorFilter(matrix)
        }
        Canvas(result).drawBitmap(current, 0f, 0f, paint)
        return result
    }

    private fun applyFilter(label: String, matrix: ColorMatrix) {
        bakeAdjustments()
        bakeStrokes()
        val result = bakeMatrix(matrix) ?: return
        applyBitmap(result, getString(R.string.editor_change_filter, label))
    }

    private fun applyOriginal() {
        val source = original ?: return
        brightness = 0
        contrast = 0
        saturation = 0
        strokes.clear()
        penDown = false
        if (bitmap === source && changes.isEmpty()) {
            toast(getString(R.string.editor_already_original))
            showPanel()
            canvasView.invalidate()
            refreshPrimary()
            return
        }
        applyBitmap(source, getString(R.string.editor_filter_original))
        if (mode == Mode.FILTERS) showPanel()
    }

    private fun bakeAdjustments() {
        if (brightness == 0 && contrast == 0 && saturation == 0) return
        val label = getString(
            R.string.editor_change_adjust, brightness, contrast, saturation
        )
        val result = bakeMatrix(adjustMatrix()) ?: return
        brightness = 0
        contrast = 0
        saturation = 0
        applyBitmap(result, label)
    }

    // ---------- Recortar, girar y voltear ----------

    private fun centerCropRect() {
        val current = bitmap ?: return
        val ratio = cropRatio
        if (ratio == null) {
            val marginX = current.width * 0.1f
            val marginY = current.height * 0.1f
            cropRect.set(
                marginX, marginY,
                current.width - marginX, current.height - marginY
            )
            return
        }
        var width = current.width.toFloat()
        var height = width / ratio
        if (height > current.height) {
            height = current.height.toFloat()
            width = height * ratio
        }
        val left = (current.width - width) / 2f
        val top = (current.height - height) / 2f
        cropRect.set(left, top, left + width, top + height)
    }

    private fun cropIsFull(): Boolean {
        val current = bitmap ?: return true
        return cropRect.left <= 2f && cropRect.top <= 2f &&
            cropRect.right >= current.width - 2f &&
            cropRect.bottom >= current.height - 2f
    }

    private fun applyCrop() {
        bitmap ?: return
        val chosenRect = RectF(cropRect)
        val chosenLabel = cropRatioLabel
        bakeAdjustments()
        bakeStrokes()
        cropRect.set(chosenRect)
        cropRatioLabel = chosenLabel
        val base = bitmap ?: return
        if (cropIsFull()) {
            toast(getString(R.string.editor_crop_full))
            return
        }
        val left = cropRect.left.roundToInt().coerceIn(0, base.width - 1)
        val top = cropRect.top.roundToInt().coerceIn(0, base.height - 1)
        val width = cropRect.width().roundToInt()
            .coerceIn(1, base.width - left)
        val height = cropRect.height().roundToInt()
            .coerceIn(1, base.height - top)
        val cropped = Bitmap.createBitmap(base, left, top, width, height)
        val copy = if (cropped.config == Bitmap.Config.ARGB_8888) cropped
            else cropped.copy(Bitmap.Config.ARGB_8888, false)
        if (copy !== cropped) cropped.recycle()
        applyBitmap(
            copy,
            getString(R.string.editor_change_crop, cropRatioLabel, width, height)
        )
        toast(getString(R.string.editor_crop_done, width, height))
    }

    private fun transformBitmap(matrix: Matrix, label: String) {
        bakeAdjustments()
        bakeStrokes()
        val current = bitmap ?: return
        val result = Bitmap.createBitmap(
            current, 0, 0, current.width, current.height, matrix, true
        )
        applyBitmap(result, label)
    }

    private fun rotate90() =
        transformBitmap(
            Matrix().apply { postRotate(90f) },
            getString(R.string.editor_change_rotate)
        )

    private fun flip(horizontal: Boolean) =
        transformBitmap(
            Matrix().apply {
                if (horizontal) postScale(-1f, 1f) else postScale(1f, -1f)
            },
            getString(
                if (horizontal) R.string.editor_change_flip_h
                else R.string.editor_change_flip_v
            )
        )

    // ---------- Dibujo ----------

    private fun strokeWidthPx(): Float {
        val current = bitmap ?: return drawWidth.toFloat()
        return drawWidth * max(1f, current.width / 800f)
    }

    private fun bakeStrokes() {
        if (strokes.isEmpty()) return
        val current = bitmap ?: return
        val result = current.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(result)
        for (stroke in strokes) {
            val paint = Paint().apply {
                color = stroke.color
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = stroke.widthPx
                isAntiAlias = true
            }
            if (stroke.points.size == 1) {
                val point = stroke.points[0]
                canvas.drawPoint(point.x, point.y, paint)
            } else {
                val path = Path()
                path.moveTo(stroke.points[0].x, stroke.points[0].y)
                for (point in stroke.points.drop(1)) {
                    path.lineTo(point.x, point.y)
                }
                canvas.drawPath(path, paint)
            }
        }
        val count = strokes.size
        strokes.clear()
        penDown = false
        applyBitmap(result, getString(R.string.editor_change_draw, count))
    }

    // ---------- Guardar copia ----------

    private fun saveCopy() {
        if (bitmap == null) return
        if (mode == Mode.CROP && !cropIsFull()) {
            applyCrop()
        } else {
            bakeAdjustments()
            bakeStrokes()
        }
        val current = bitmap ?: return
        if (mode == Mode.FILTERS) showPanel()
        val progress = AlertDialog.Builder(this)
            .setTitle(R.string.editor_save)
            .setMessage(R.string.editor_saving)
            .setCancelable(false)
            .create()
        progress.show()
        val preferPng = sourceMime == "image/png" ||
            sourceName.lowercase().endsWith(".png")
        val changeSummary = changes.toList()
        Executors.newSingleThreadExecutor().execute {
            try {
                val saved = ImageEditSupport.saveCopy(
                    this, sourceName, "editada", current, preferPng
                )
                runOnUiThread {
                    progress.dismiss()
                    savedCopy = saved
                    savedChangesCount = changes.size
                    showSavedDialog(saved, changeSummary)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    progress.dismiss()
                    toast(e.message ?: e.toString())
                }
            }
        }
    }

    private fun showSavedDialog(
        saved: ImageEditSupport.SavedCopy, changeSummary: List<String>
    ) {
        val summary = getString(
            R.string.editor_saved_summary,
            saved.name, saved.width, saved.height, formatSize(saved.sizeBytes)
        ) + "\n\n" + if (changeSummary.isEmpty()) {
            getString(R.string.editor_saved_no_changes)
        } else {
            getString(R.string.editor_changes) + "\n" +
                changeSummary.joinToString("\n") { "• $it" }
        }
        val options = arrayOf(
            getString(R.string.editor_upload_selected),
            getString(R.string.editor_upload_telegram),
            getString(R.string.editor_keep_editing),
            getString(R.string.editor_close)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.editor_saved_title)
            .setView(android.widget.ScrollView(this).apply {
                addView(text(summary, 15f).apply {
                    setPadding(dp(22), dp(14), dp(22), dp(6))
                })
            })
            .setItems(options) { _, which ->
                when (which) {
                    0 -> finishWithSaved(UPLOAD_SELECTED)
                    1 -> finishWithSaved(UPLOAD_TELEGRAM)
                    2 -> Unit // seguir editando; guardar otra vez crea otra copia
                    else -> finishWithSaved(UPLOAD_NONE)
                }
            }
            .setCancelable(false)
            .show()
    }

    private fun finishWithSaved(upload: String) {
        val saved = savedCopy
        if (saved != null) {
            setResult(RESULT_OK, Intent().apply {
                putExtra(RESULT_URI, saved.uri.toString())
                putExtra(RESULT_NAME, saved.name)
                putExtra(RESULT_SIZE, saved.sizeBytes)
                putExtra(RESULT_MIME, saved.mimeType)
                putExtra(RESULT_UPLOAD, upload)
            })
        }
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::canvasView.isInitialized && canvasView.hasFocus()) {
            // En TV, atrás sale primero del lienzo hacia los botones.
            primaryButtons.firstOrNull()?.requestFocus()
            return
        }
        val unsaved = strokes.isNotEmpty() || brightness != 0 ||
            contrast != 0 || saturation != 0 ||
            (changes.isNotEmpty() && changes.size != savedChangesCount)
        if (!unsaved) {
            finishWithSaved(UPLOAD_NONE)
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.edit)
            .setMessage(R.string.editor_discard_body)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.editor_discard) { _, _ ->
                finishWithSaved(UPLOAD_NONE)
            }
            .show()
    }

    // ---------- Piezas comunes ----------

    private fun dp(v: Int): Int =
        (v * resources.displayMetrics.density *
            if (C.tvMode) 1.35f else 1f).toInt()

    private fun focusable(view: View): View {
        view.isFocusable = true
        view.isFocusableInTouchMode = false
        view.setOnFocusChangeListener { v, hasFocus ->
            v.alpha = if (hasFocus) 1f else 0.88f
            val scale = if (hasFocus && C.tvMode) 1.05f else 1f
            v.scaleX = scale
            v.scaleY = scale
        }
        return view
    }

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
        }

    private fun text(
        s: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false
    ) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun iconButton(icon: Int, description: String, onClick: (View) -> Unit) =
        ImageView(this).apply {
            setImageResource(icon)
            setColorFilter(Color.BLACK)
            contentDescription = description
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
            isClickable = true
            focusable(this)
            setOnClickListener { onClick(this) }
        }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    // ---------- Lienzo: imagen, trazos, marco de recorte y D-pad ----------

    private inner class EditorCanvas : View(this@ImageEditorActivity) {

        private var scale = 1f
        private var offsetX = 0f
        private var offsetY = 0f
        private var dragHandle = -1 // 0..3 esquinas, 4 mover, -1 nada
        private var dragStart = PointF()
        private var dragStartRect = RectF()
        private var currentStroke: Stroke? = null

        init {
            isFocusable = true
            isFocusableInTouchMode = false
            contentDescription = getString(R.string.editor_canvas)
        }

        private fun computeTransform() {
            val current = bitmap ?: return
            val pad = dp(10).toFloat()
            val availW = max(1f, width - pad * 2)
            val availH = max(1f, height - pad * 2)
            scale = min(availW / current.width, availH / current.height)
            offsetX = (width - current.width * scale) / 2f
            offsetY = (height - current.height * scale) / 2f
        }

        private fun toBitmapX(viewX: Float): Float = (viewX - offsetX) / scale
        private fun toBitmapY(viewY: Float): Float = (viewY - offsetY) / scale
        private fun toViewX(bitmapX: Float): Float = offsetX + bitmapX * scale
        private fun toViewY(bitmapY: Float): Float = offsetY + bitmapY * scale

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val current = bitmap
            if (current == null) {
                val paint = Paint().apply {
                    color = Color.rgb(190,190,190)
                    textSize = dp(16).toFloat()
                    textAlign = Paint.Align.CENTER
                    isAntiAlias = true
                }
                canvas.drawText(
                    getString(R.string.editor_loading),
                    width / 2f, height / 2f, paint
                )
                return
            }
            computeTransform()
            val dst = RectF(
                offsetX, offsetY,
                offsetX + current.width * scale,
                offsetY + current.height * scale
            )
            val bitmapPaint = Paint().apply {
                isFilterBitmap = true
                if (brightness != 0 || contrast != 0 || saturation != 0) {
                    colorFilter = ColorMatrixColorFilter(adjustMatrix())
                }
            }
            canvas.drawBitmap(current, null, dst, bitmapPaint)

            // Trazos aún sin aplicar.
            for (stroke in strokes) drawStroke(canvas, stroke)
            currentStroke?.let { drawStroke(canvas, it) }

            if (mode == Mode.CROP) drawCropOverlay(canvas, dst)
            if (mode == Mode.DRAW) drawCursor(canvas)
            if (hasFocus() && C.tvMode) {
                val border = Paint().apply {
                    color = C.primary
                    style = Paint.Style.STROKE
                    strokeWidth = dp(3).toFloat()
                }
                canvas.drawRect(
                    dp(2).toFloat(), dp(2).toFloat(),
                    width - dp(2).toFloat(), height - dp(2).toFloat(), border
                )
            }
        }

        private fun drawStroke(canvas: Canvas, stroke: Stroke) {
            if (stroke.points.isEmpty()) return
            val paint = Paint().apply {
                color = stroke.color
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = max(1f, stroke.widthPx * scale)
                isAntiAlias = true
            }
            if (stroke.points.size == 1) {
                val point = stroke.points[0]
                canvas.drawPoint(toViewX(point.x), toViewY(point.y), paint)
                return
            }
            val path = Path()
            path.moveTo(toViewX(stroke.points[0].x), toViewY(stroke.points[0].y))
            for (point in stroke.points.drop(1)) {
                path.lineTo(toViewX(point.x), toViewY(point.y))
            }
            canvas.drawPath(path, paint)
        }

        private fun drawCropOverlay(canvas: Canvas, dst: RectF) {
            val rect = RectF(
                toViewX(cropRect.left), toViewY(cropRect.top),
                toViewX(cropRect.right), toViewY(cropRect.bottom)
            )
            val dim = Paint().apply { color = Color.argb(150, 0, 0, 0) }
            canvas.drawRect(dst.left, dst.top, dst.right, rect.top, dim)
            canvas.drawRect(dst.left, rect.bottom, dst.right, dst.bottom, dim)
            canvas.drawRect(dst.left, rect.top, rect.left, rect.bottom, dim)
            canvas.drawRect(rect.right, rect.top, dst.right, rect.bottom, dim)
            val border = Paint().apply {
                color = C.primary
                style = Paint.Style.STROKE
                strokeWidth = dp(2).toFloat()
                isAntiAlias = true
            }
            canvas.drawRect(rect, border)
            val thirds = Paint().apply {
                color = Color.argb(120, 255, 255, 255)
                strokeWidth = 1f
            }
            for (i in 1..2) {
                val x = rect.left + rect.width() * i / 3f
                val y = rect.top + rect.height() * i / 3f
                canvas.drawLine(x, rect.top, x, rect.bottom, thirds)
                canvas.drawLine(rect.left, y, rect.right, y, thirds)
            }
            val handle = Paint().apply {
                color = C.primary
                style = Paint.Style.FILL
                isAntiAlias = true
            }
            val corners = listOf(
                rect.left to rect.top, rect.right to rect.top,
                rect.left to rect.bottom, rect.right to rect.bottom
            )
            for ((x, y) in corners) {
                canvas.drawCircle(x, y, dp(9).toFloat(), handle)
            }
        }

        private fun drawCursor(canvas: Canvas) {
            val cursor = cursorPoint ?: return
            if (!C.tvMode && !hasFocus()) return
            val x = toViewX(cursor.x)
            val y = toViewY(cursor.y)
            val paint = Paint().apply {
                color = drawColor
                style = Paint.Style.STROKE
                strokeWidth = dp(2).toFloat()
                isAntiAlias = true
            }
            val radius = max(dp(8).toFloat(), strokeWidthPx() * scale / 2f)
            canvas.drawCircle(x, y, radius, paint)
            canvas.drawLine(x - radius - dp(6), y, x - radius, y, paint)
            canvas.drawLine(x + radius, y, x + radius + dp(6), y, paint)
            canvas.drawLine(x, y - radius - dp(6), x, y - radius, paint)
            canvas.drawLine(x, y + radius, x, y + radius + dp(6), paint)
            if (penDown) {
                canvas.drawCircle(x, y, dp(4).toFloat(), Paint().apply {
                    color = drawColor
                    style = Paint.Style.FILL
                })
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val current = bitmap ?: return false
            computeTransform()
            val bx = toBitmapX(event.x).coerceIn(0f, current.width.toFloat())
            val by = toBitmapY(event.y).coerceIn(0f, current.height.toFloat())
            when (mode) {
                Mode.DRAW -> {
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            currentStroke = Stroke(
                                arrayListOf(PointF(bx, by)), drawColor, strokeWidthPx()
                            )
                            cursorPoint = PointF(bx, by)
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val stroke = currentStroke
                            if (stroke != null) {
                                val last = stroke.points.last()
                                if (abs(bx - last.x) + abs(by - last.y) > 2f) {
                                    stroke.points.add(PointF(bx, by))
                                }
                            }
                            cursorPoint = PointF(bx, by)
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            currentStroke?.let { strokes.add(it) }
                            currentStroke = null
                            refreshPrimary()
                        }
                    }
                    invalidate()
                    return true
                }
                Mode.CROP -> {
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            dragHandle = handleAt(event.x, event.y)
                            dragStart = PointF(bx, by)
                            dragStartRect = RectF(cropRect)
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        MotionEvent.ACTION_MOVE -> {
                            if (dragHandle == 4) {
                                moveCrop(bx - dragStart.x, by - dragStart.y)
                            } else if (dragHandle in 0..3) {
                                resizeCrop(dragHandle, bx, by)
                            }
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            dragHandle = -1
                        }
                    }
                    invalidate()
                    return true
                }
                Mode.FILTERS -> return false
            }
        }

        private fun handleAt(viewX: Float, viewY: Float): Int {
            val corners = listOf(
                cropRect.left to cropRect.top,
                cropRect.right to cropRect.top,
                cropRect.left to cropRect.bottom,
                cropRect.right to cropRect.bottom
            )
            val tolerance = dp(30).toFloat()
            corners.forEachIndexed { index, (cx, cy) ->
                if (abs(viewX - toViewX(cx)) <= tolerance &&
                    abs(viewY - toViewY(cy)) <= tolerance
                ) {
                    return index
                }
            }
            val bx = toBitmapX(viewX)
            val by = toBitmapY(viewY)
            return if (cropRect.contains(bx, by)) 4 else -1
        }

        private fun moveCrop(dx: Float, dy: Float) {
            val current = bitmap ?: return
            val width = dragStartRect.width()
            val height = dragStartRect.height()
            val left = (dragStartRect.left + dx)
                .coerceIn(0f, max(0f, current.width - width))
            val top = (dragStartRect.top + dy)
                .coerceIn(0f, max(0f, current.height - height))
            cropRect.set(left, top, left + width, top + height)
        }

        private fun resizeCrop(handle: Int, bx: Float, by: Float) {
            val current = bitmap ?: return
            val minSize = max(32f, min(current.width, current.height) * 0.05f)
            val anchorX = if (handle == 0 || handle == 2) {
                dragStartRect.right
            } else {
                dragStartRect.left
            }
            val anchorY = if (handle == 0 || handle == 1) {
                dragStartRect.bottom
            } else {
                dragStartRect.top
            }
            var width = abs(bx - anchorX)
            var height = abs(by - anchorY)
            val ratio = cropRatio
            if (ratio != null) {
                // Con proporción fija manda el lado que más se mueve.
                if (width / ratio >= height) height = width / ratio
                else width = height * ratio
            }
            width = width.coerceIn(minSize, current.width.toFloat())
            height = height.coerceIn(minSize, current.height.toFloat())
            if (ratio != null) {
                if (width / ratio > current.height) {
                    height = current.height.toFloat()
                    width = height * ratio
                } else {
                    height = width / ratio
                }
            }
            val left = if (handle == 0 || handle == 2) anchorX - width else anchorX
            val top = if (handle == 0 || handle == 1) anchorY - height else anchorY
            val clampedLeft = left.coerceIn(0f, max(0f, current.width - width))
            val clampedTop = top.coerceIn(0f, max(0f, current.height - height))
            cropRect.set(
                clampedLeft, clampedTop,
                clampedLeft + width, clampedTop + height
            )
        }

        // D-pad (Android TV): en Recortar mueve el marco y el botón
        // central alterna mover/redimensionar; en Dibujar mueve el
        // cursor y el central baja o levanta el lápiz.
        override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
            val current = bitmap ?: return super.onKeyDown(keyCode, event)
            val stepX = max(4f, current.width / 40f)
            val stepY = max(4f, current.height / 40f)
            when (mode) {
                Mode.CROP -> {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            cropResizeWithDpad = !cropResizeWithDpad
                            toast(
                                getString(
                                    if (cropResizeWithDpad) {
                                        R.string.editor_crop_dpad_resize
                                    } else {
                                        R.string.editor_crop_dpad_move
                                    }
                                )
                            )
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT ->
                            dpadCrop(-stepX, 0f)
                        KeyEvent.KEYCODE_DPAD_RIGHT ->
                            dpadCrop(stepX, 0f)
                        KeyEvent.KEYCODE_DPAD_UP ->
                            dpadCrop(0f, -stepY)
                        KeyEvent.KEYCODE_DPAD_DOWN ->
                            dpadCrop(0f, stepY)
                        else -> return super.onKeyDown(keyCode, event)
                    }
                    invalidate()
                    return true
                }
                Mode.DRAW -> {
                    val cursor = cursorPoint ?: PointF(
                        current.width / 2f, current.height / 2f
                    ).also { cursorPoint = it }
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            if (penDown) {
                                penDown = false
                                refreshPrimary()
                            } else {
                                penDown = true
                                strokes.add(
                                    Stroke(
                                        arrayListOf(PointF(cursor.x, cursor.y)),
                                        drawColor, strokeWidthPx()
                                    )
                                )
                            }
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT ->
                            dpadDraw(cursor, -stepX, 0f)
                        KeyEvent.KEYCODE_DPAD_RIGHT ->
                            dpadDraw(cursor, stepX, 0f)
                        KeyEvent.KEYCODE_DPAD_UP ->
                            dpadDraw(cursor, 0f, -stepY)
                        KeyEvent.KEYCODE_DPAD_DOWN ->
                            dpadDraw(cursor, 0f, stepY)
                        else -> return super.onKeyDown(keyCode, event)
                    }
                    invalidate()
                    return true
                }
                Mode.FILTERS -> return super.onKeyDown(keyCode, event)
            }
        }

        private fun dpadCrop(dx: Float, dy: Float) {
            val current = bitmap ?: return
            if (!cropResizeWithDpad) {
                dragStartRect = RectF(cropRect)
                moveCrop(dx, dy)
                return
            }
            val ratio = cropRatio
            var width = (cropRect.width() + dx)
                .coerceIn(32f, current.width.toFloat())
            var height = if (ratio != null) width / ratio
                else (cropRect.height() + dy)
                    .coerceIn(32f, current.height.toFloat())
            if (height > current.height) {
                height = current.height.toFloat()
                if (ratio != null) width = height * ratio
            }
            val centerX = cropRect.centerX()
            val centerY = cropRect.centerY()
            val left = (centerX - width / 2f)
                .coerceIn(0f, max(0f, current.width - width))
            val top = (centerY - height / 2f)
                .coerceIn(0f, max(0f, current.height - height))
            cropRect.set(left, top, left + width, top + height)
        }

        private fun dpadDraw(cursor: PointF, dx: Float, dy: Float) {
            val current = bitmap ?: return
            cursor.x = (cursor.x + dx).coerceIn(0f, current.width.toFloat())
            cursor.y = (cursor.y + dy).coerceIn(0f, current.height.toFloat())
            if (penDown && strokes.isNotEmpty()) {
                strokes.last().points.add(PointF(cursor.x, cursor.y))
            }
        }
    }
}
