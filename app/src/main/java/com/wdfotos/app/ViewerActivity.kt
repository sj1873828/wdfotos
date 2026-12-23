package com.wdfotos.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.text.InputType
import android.graphics.PointF
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.EditText
import android.widget.MediaController
import android.widget.PopupMenu
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// Una página del visor. En local trae su URI; en nube puede venir sin
// URI y se descarga/descifra al llegar a ella (pageLoader).
data class ViewerPage(
    val uri: String?,
    val name: String,
    val isVideo: Boolean,
    val size: Long,
    val dateSeconds: Long,
    val mime: String,
    val cloud: String,
    val info: String,
    val ref: String = ""
)

// Visor a pantalla completa deslizable entre fotos y vídeos, como en
// pho: deslizar a izquierda/derecha o flechas laterales, contador,
// cabecera con flecha ← sola, compartir e información completa.
// Imagen con zoom de dedos; vídeo reproduciendo con controles.
class ViewerActivity : Activity() {

    companion object {
        const val EXTRA_URI = "uri"
        const val EXTRA_NAME = "name"
        const val EXTRA_VIDEO = "video"
        const val EXTRA_SIZE = "size"
        const val EXTRA_DATE = "date"
        const val EXTRA_MIME = "mime"
        const val EXTRA_CLOUD = "cloud"

        var pages: List<ViewerPage> = emptyList()
        var startIndex: Int = 0
        // Abre una página de nube y devuelve su URI: archivo local
        // descargado o, en un vídeo WDF2 de Telegram, la URI del
        // servidor local de streaming.
        var pageLoader: ((ViewerPage, (String?, String?) -> Unit) -> Unit)? = null
        // Descarga entera una página de nube (compartir o reproductor
        // externo, donde la URI de streaming no sirve).
        var fullPageLoader: ((ViewerPage, (String?, String?) -> Unit) -> Unit)? = null
        // Progreso de descarga de la página en curso, visible en el
        // visor mientras llega de la nube.
        var pageProgress: ((String) -> Unit)? = null
    }

    private lateinit var header: LinearLayout
    private lateinit var footer: LinearLayout
    private lateinit var footerName: TextView
    private lateinit var footerMeta: TextView
    private lateinit var infoPanel: HorizontalScrollView
    private lateinit var pageHost: FrameLayout
    private lateinit var statusText: TextView
    private var headerVisible = true
    private var index = 0
    private var videoView: VideoView? = null
    private var activeStreamUri: String? = null
    private var loadToken = 0
    private var touchDownX = 0f
    private var touchDownY = 0f

    private fun currentPages(): List<ViewerPage> {
        if (pages.isNotEmpty()) return pages
        val isVideo = intent.getBooleanExtra(EXTRA_VIDEO, false)
        return listOf(
            ViewerPage(
                uri = intent.getStringExtra(EXTRA_URI),
                name = intent.getStringExtra(EXTRA_NAME) ?: "",
                isVideo = isVideo,
                size = intent.getLongExtra(EXTRA_SIZE, 0L),
                dateSeconds = intent.getLongExtra(EXTRA_DATE, 0L),
                mime = intent.getStringExtra(EXTRA_MIME)
                    ?: if (isVideo) "video/*" else "image/*",
                cloud = intent.getStringExtra(EXTRA_CLOUD) ?: "",
                info = ""
            )
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        C.load(this)
        index = startIndex.coerceIn(0, max(0, currentPages().size - 1))
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        pageHost = FrameLayout(this)
        root.addView(pageHost, match())
        statusText = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        root.addView(statusText, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ))

        header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.argb(160, 0, 0, 0))
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val back = ImageView(this).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(Color.WHITE)
            contentDescription = getString(R.string.back)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            isClickable = true
            setOnClickListener { finish() }
        }
        header.addView(back)
        // La cabecera lleva solo iconos; nombre, fecha y datos van
        // a pie de página, en horizontal abajo.
        header.addView(View(this), LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ))
        // Rotar a la izquierda, a la derecha y 180 grados, iconos
        // planos arriba; guardan copia nueva sin pisar el original.
        header.addView(headerIcon(R.drawable.ic_rotate_left, R.string.rotate_left) {
            rotateCurrent(-90)
        })
        header.addView(headerIcon(R.drawable.ic_rotate_right, R.string.rotate_right) {
            rotateCurrent(90)
        })
        header.addView(TextView(this).apply {
            text = "180°"
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            contentDescription = getString(R.string.rotate_180)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            isClickable = true
            isFocusable = true
            setOnClickListener { rotateCurrent(180) }
        })
        // Información y compartir como iconos planos, sin fondo de
        // botón, igual que la flecha de atrás.
        header.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_info)
            setColorFilter(Color.WHITE)
            contentDescription = getString(R.string.info)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            isClickable = true
            setOnClickListener { showProperties() }
        })
        header.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_share)
            setColorFilter(Color.WHITE)
            contentDescription = getString(R.string.share)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            isClickable = true
            setOnClickListener { shareCurrent() }
        })
        // Tres puntos verticales arriba a la derecha: Editar y
        // Redimensionar la imagen que se está viendo.
        header.addView(headerIcon(R.drawable.ic_more_vert, R.string.more_options) { anchor ->
            showOverflowMenu(anchor)
        })
        root.addView(header, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP
        ))

        // Flechas laterales para pasar de foto sin deslizar.
        root.addView(sideArrow("‹", Gravity.START or Gravity.CENTER_VERTICAL) {
            move(-1)
        })
        root.addView(sideArrow("›", Gravity.END or Gravity.CENTER_VERTICAL) {
            move(1)
        })

        // Pie de página horizontal: nombre en una línea y, debajo,
        // fecha/hora, nube, contador y tamaño en una sola línea.
        footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(175, 0, 0, 0))
            setPadding(dp(16), dp(8), dp(16), dp(10))
        }
        footerName = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        footerMeta = TextView(this).apply {
            textSize = 12.5f
            setTextColor(Color.rgb(205, 205, 205))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        footer.addView(footerName)
        footer.addView(footerMeta)
        // Información extra en fila horizontal desplazable sobre el
        // pie, nunca en columna vertical ocupando la pantalla.
        infoPanel = HorizontalScrollView(this).apply {
            setBackgroundColor(Color.argb(210, 10, 14, 13))
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
        }
        val bottomStack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        bottomStack.addView(infoPanel)
        bottomStack.addView(footer)
        root.addView(bottomStack, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ))

        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
            )
            header.setPadding(dp(8), dp(6) + bars.top, dp(8), dp(6))
            footer.setPadding(dp(16), dp(8), dp(16), dp(10) + bars.bottom)
            insets
        }
        setContentView(root)
        root.requestApplyInsets()
        enterFullscreen()
        render()
    }

    private fun match() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
    )

    private fun sideArrow(symbol: String, sideGravity: Int, onClick: () -> Unit): View =
        TextView(this).apply {
            text = symbol
            textSize = 40f
            setTextColor(Color.argb(200, 255, 255, 255))
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(18), dp(10), dp(18))
            isClickable = true
            setOnClickListener { onClick() }
        }.also { arrow ->
            arrow.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, sideGravity
            )
        }

    // D-pad Android TV: izquierda/derecha página, centro
    // reproducir/pausar, atrás salir (lo hace el sistema).
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> { move(-1); true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { move(1); true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                videoView?.let {
                    if (it.isPlaying) it.pause() else it.start()
                } ?: toggleHeader()
                true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { videoView?.start(); true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { videoView?.pause(); true }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    private fun move(delta: Int) {
        val list = currentPages()
        val next = index + delta
        if (next < 0 || next >= list.size) return
        index = next
        render()
    }

    private fun render() {
        val list = currentPages()
        if (list.isEmpty()) return
        val page = list[index]
        // Al cambiar de página se cierra el servidor de streaming de
        // la anterior y su URI caduca: si se vuelve a ella, se abre
        // de nuevo en vez de apuntar a un puerto ya cerrado.
        val previousStream = activeStreamUri
        if (previousStream != null && page.uri != previousStream) {
            WdfStreamServer.closeCurrent()
            pages = pages.map {
                if (it.uri == previousStream) it.copy(uri = null) else it
            }
            activeStreamUri = null
        }
        if (WdfStreamServer.isStreamUri(page.uri)) {
            activeStreamUri = page.uri
        }
        loadToken++
        val token = loadToken
        videoView?.stopPlayback()
        videoView = null
        pageHost.removeAllViews()
        infoPanel.visibility = View.GONE
        val dateText = if (page.dateSeconds > 0) {
            SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
                .format(Date(page.dateSeconds * 1000))
        } else {
            ""
        }
        footerName.text = page.name.substringAfterLast('/')
        footerMeta.text = listOf(
            dateText,
            page.cloud,
            getString(R.string.viewer_counter, index + 1, list.size),
            if (page.size > 0) formatSize(page.size) else ""
        ).filter { it.isNotEmpty() }.joinToString("  ·  ")
        buildInfo(page, dateText)
        val uriText = page.uri
        if (uriText.isNullOrEmpty()) {
            statusText.text = getString(
                when {
                    page.cloud == "Telegram" && page.isVideo ->
                        R.string.tg_streaming
                    page.cloud == "Telegram" -> R.string.tg_downloading
                    else -> R.string.webdav_downloading
                }
            )
            statusText.visibility = View.VISIBLE
            pageProgress = { text ->
                runOnUiThread {
                    if (token == loadToken) {
                        statusText.text = text
                        statusText.visibility = View.VISIBLE
                    }
                }
            }
            val loader = pageLoader
            if (loader == null) {
                statusText.text = getString(R.string.error_open)
                return
            }
            loader(page) { loadedUri, error ->
                runOnUiThread {
                    if (token != loadToken) return@runOnUiThread
                    if (loadedUri != null) {
                        pages = pages.mapIndexed { i, p ->
                            if (i == index) p.copy(uri = loadedUri) else p
                        }
                        render()
                    } else {
                        statusText.text = error ?: getString(R.string.error_open)
                    }
                }
            }
            return
        }
        statusText.visibility = View.GONE
        showMedia(page, Uri.parse(uriText), token)
    }

    private fun buildInfo(page: ViewerPage, dateText: String) {
        val lines = ArrayList<String>()
        lines.add(page.name)
        if (page.cloud.isNotEmpty()) lines.add("Nube: ${page.cloud}")
        if (dateText.isNotEmpty()) lines.add("Fecha: $dateText")
        if (page.size > 0) lines.add("Tamaño: ${formatSize(page.size)}")
        lines.add("Tipo: ${page.mime}")
        if (page.info.isNotEmpty()) lines.add(page.info)
        infoPanel.removeAllViews()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        for (line in lines) {
            row.addView(TextView(this).apply {
                text = line
                textSize = 13.5f
                setTextColor(Color.WHITE)
                maxLines = 1
                setPadding(dp(12), dp(7), dp(12), dp(7))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(Color.argb(70, 255, 255, 255))
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(8) }
            })
        }
        infoPanel.addView(row)
    }

    private fun headerIcon(
        icon: Int, descriptionRes: Int, onClick: (View) -> Unit
    ): ImageView = ImageView(this).apply {
        setImageResource(icon)
        setColorFilter(Color.WHITE)
        contentDescription = getString(descriptionRes)
        setPadding(dp(10), dp(10), dp(10), dp(10))
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick(this) }
    }

    private fun showOverflowMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, R.string.edit)
            menu.add(0, 2, 1, R.string.resize)
            menu.add(0, 3, 2, R.string.properties)
            menu.add(0, 4, 3, R.string.delete_exif)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> withCurrentImageFile { uri, page ->
                        try {
                            startActivityForResult(
                                Intent(
                                    this@ViewerActivity,
                                    ImageEditorActivity::class.java
                                ).apply {
                                    putExtra(
                                        ImageEditorActivity.EXTRA_URI,
                                        uri.toString()
                                    )
                                    putExtra(
                                        ImageEditorActivity.EXTRA_NAME, page.name
                                    )
                                    putExtra(
                                        ImageEditorActivity.EXTRA_MIME, page.mime
                                    )
                                    addFlags(
                                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                                    )
                                },
                                90
                            )
                        } catch (e: Exception) {
                            Toast.makeText(
                                this@ViewerActivity,
                                getString(R.string.editor_open_error) + " " +
                                    (e.message ?: ""),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                    2 -> withCurrentImageFile { uri, page ->
                        resizeCurrent(uri, page)
                    }
                    3 -> showProperties()
                    4 -> withCurrentImageFile { uri, page ->
                        confirmDeleteExif(uri, page)
                    }
                }
                true
            }
            show()
        }
    }

    // URI local de la imagen actual; en Nube descarga/descifra
    // primero con progreso visible. Vídeos: aviso claro.
    private fun withCurrentImageFile(action: (Uri, ViewerPage) -> Unit) {
        val page = currentPages().getOrNull(index) ?: return
        if (page.isVideo || page.mime.startsWith("video/")) {
            Toast.makeText(
                this, R.string.action_video_not_image, Toast.LENGTH_LONG
            ).show()
            return
        }
        val uriText = page.uri
        if (!uriText.isNullOrEmpty() &&
            !WdfStreamServer.isStreamUri(uriText)
        ) {
            action(Uri.parse(uriText), page)
            return
        }
        val loader = fullPageLoader ?: pageLoader
        if (loader == null) {
            Toast.makeText(this, R.string.error_open, Toast.LENGTH_LONG).show()
            return
        }
        statusText.text = getString(
            if (page.cloud == "Telegram") R.string.tg_downloading
            else R.string.webdav_downloading
        )
        statusText.visibility = View.VISIBLE
        loader(page) { loadedUri, error ->
            runOnUiThread {
                statusText.visibility = View.GONE
                if (loadedUri != null) {
                    pages = pages.mapIndexed { i, p ->
                        if (i == index) p.copy(uri = loadedUri) else p
                    }
                    action(Uri.parse(loadedUri), page)
                } else {
                    Toast.makeText(
                        this,
                        error ?: getString(R.string.error_open),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    // Ventana Propiedades como en wdgallery: datos del archivo y
    // EXIF completos, con Eliminar el EXIF dentro.
    private fun showProperties() {
        val page = currentPages().getOrNull(index) ?: return
        if (page.isVideo || page.mime.startsWith("video/")) {
            toggleInfo()
            return
        }
        withCurrentImageFile { uri, current ->
            statusText.text = getString(R.string.editor_loading)
            statusText.visibility = View.VISIBLE
            Executors.newSingleThreadExecutor().execute {
                try {
                    val extra = ArrayList<Pair<String, String>>()
                    if (current.cloud.isNotEmpty()) {
                        extra.add("Nube" to current.cloud)
                    }
                    if (current.dateSeconds > 0) {
                        extra.add(
                            "Fecha" to SimpleDateFormat(
                                "dd/MM/yyyy HH:mm", Locale.getDefault()
                            ).format(Date(current.dateSeconds * 1000))
                        )
                    }
                    if (current.info.isNotEmpty()) {
                        extra.add("Datos" to current.info)
                    }
                    val props = ImageEditSupport.properties(
                        this, uri, current.name, current.mime,
                        current.size, extra
                    )
                    runOnUiThread {
                        statusText.visibility = View.GONE
                        val text = props.lines.joinToString("\n") {
                            it.first + ": " + it.second
                        }
                        AlertDialog.Builder(this)
                            .setTitle(R.string.properties)
                            .setView(ScrollView(this).apply {
                                addView(TextView(this@ViewerActivity).apply {
                                    this.text = text
                                    textSize = 15f
                                    setTextIsSelectable(true)
                                    setPadding(dp(22), dp(14), dp(22), dp(8))
                                })
                            })
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(R.string.delete_exif) { _, _ ->
                                confirmDeleteExif(uri, current)
                            }
                            .show()
                    }
                } catch (e: Throwable) {
                    runOnUiThread {
                        statusText.visibility = View.GONE
                        Toast.makeText(
                            this, e.message ?: getString(R.string.editor_open_error),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    private fun confirmDeleteExif(uri: Uri, page: ViewerPage) {
        AlertDialog.Builder(this)
            .setTitle(R.string.delete_exif)
            .setMessage(R.string.delete_exif_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.delete_exif) { _, _ ->
                statusText.text = getString(R.string.delete_exif_working)
                statusText.visibility = View.VISIBLE
                Executors.newSingleThreadExecutor().execute {
                    try {
                        val saved = ImageEditSupport.stripExif(
                            this, uri, page.name, page.mime
                        )
                        runOnUiThread {
                            statusText.visibility = View.GONE
                            pages = pages.mapIndexed { i, p ->
                                if (i == index) {
                                    p.copy(
                                        uri = saved.uri.toString(),
                                        name = saved.name,
                                        size = saved.sizeBytes,
                                        mime = saved.mimeType
                                    )
                                } else p
                            }
                            Toast.makeText(
                                this, R.string.delete_exif_done, Toast.LENGTH_LONG
                            ).show()
                            render()
                        }
                    } catch (e: Throwable) {
                        runOnUiThread {
                            statusText.visibility = View.GONE
                            Toast.makeText(
                                this,
                                e.message ?: getString(R.string.editor_open_error),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
            .show()
    }

    private fun rotateCurrent(degrees: Int) {
        withCurrentImageFile { uri, page ->
            statusText.text = getString(R.string.resize_working)
            statusText.visibility = View.VISIBLE
            Executors.newSingleThreadExecutor().execute {
                try {
                    val source = ImageEditSupport.decodeOriented(
                        this, uri, page.name, 4096
                    ) ?: throw Exception(getString(R.string.editor_open_error))
                    val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
                    val rotated = android.graphics.Bitmap.createBitmap(
                        source, 0, 0, source.width, source.height, matrix, true
                    )
                    if (rotated !== source) source.recycle()
                    val preferPng = page.mime == "image/png" ||
                        page.name.lowercase().endsWith(".png")
                    val suffix = when (degrees) {
                        90 -> "girada_derecha"
                        -90 -> "girada_izquierda"
                        else -> "girada_180"
                    }
                    val saved = try {
                        ImageEditSupport.saveCopy(
                            this, page.name, suffix, rotated, preferPng
                        )
                    } finally {
                        rotated.recycle()
                    }
                    runOnUiThread {
                        statusText.visibility = View.GONE
                        pages = pages.mapIndexed { i, p ->
                            if (i == index) {
                                p.copy(
                                    uri = saved.uri.toString(),
                                    name = saved.name,
                                    size = saved.sizeBytes,
                                    mime = saved.mimeType
                                )
                            } else {
                                p
                            }
                        }
                        Toast.makeText(
                            this, R.string.rotated_saved, Toast.LENGTH_LONG
                        ).show()
                        render()
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        statusText.visibility = View.GONE
                        Toast.makeText(
                            this,
                            e.message ?: getString(R.string.editor_open_error),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    private fun resizeCurrent(uri: Uri, page: ViewerPage) {
        statusText.text = getString(R.string.editor_loading)
        statusText.visibility = View.VISIBLE
        Executors.newSingleThreadExecutor().execute {
            val size = try {
                ImageEditSupport.orientedSize(this, uri, page.name)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                statusText.visibility = View.GONE
                if (size == null) {
                    Toast.makeText(
                        this, R.string.editor_open_error, Toast.LENGTH_LONG
                    ).show()
                } else {
                    showResizeDialog(uri, page, size.first, size.second)
                }
            }
        }
    }

    private fun showResizeDialog(
        uri: Uri, page: ViewerPage, srcW: Int, srcH: Int
    ) {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        column.addView(TextView(this).apply {
            text = getString(R.string.resize_current, srcW, srcH)
            textSize = 14f
        })
        fun field(labelRes: Int, initial: String): EditText {
            column.addView(TextView(this).apply {
                text = getString(labelRes)
                textSize = 13f
                setPadding(0, dp(12), 0, 0)
            })
            val edit = EditText(this).apply {
                setText(initial)
                inputType = InputType.TYPE_CLASS_NUMBER
                selectAll()
            }
            column.addView(edit)
            return edit
        }
        val widthField = field(R.string.resize_width, srcW.toString())
        val heightField = field(R.string.resize_height, srcH.toString())
        val percentField = field(R.string.resize_percent, "100")
        var updating = false
        fun setFields(width: Int, height: Int, percent: Int) {
            updating = true
            widthField.setText(width.toString())
            heightField.setText(height.toString())
            percentField.setText(percent.toString())
            updating = false
        }
        fun watcher(onChange: (Int) -> Unit) =
            object : android.text.TextWatcher {
                override fun beforeTextChanged(
                    s: CharSequence?, a: Int, b: Int, c: Int
                ) {}
                override fun onTextChanged(
                    s: CharSequence?, a: Int, b: Int, c: Int
                ) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    if (!updating) {
                        s?.toString()?.toIntOrNull()?.let(onChange)
                    }
                }
            }
        widthField.addTextChangedListener(watcher { width ->
            if (width > 0) {
                val percent = width * 100 / srcW
                setFields(width, max(1, srcH * percent / 100), percent)
            }
        })
        heightField.addTextChangedListener(watcher { height ->
            if (height > 0) {
                val percent = height * 100 / srcH
                setFields(max(1, srcW * percent / 100), height, percent)
            }
        })
        percentField.addTextChangedListener(watcher { percent ->
            if (percent > 0) {
                setFields(
                    max(1, srcW * percent / 100),
                    max(1, srcH * percent / 100),
                    percent
                )
            }
        })
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.resize_title)
            .setView(ScrollView(this).apply { addView(column) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.resize_save_copy, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener {
                    val width = widthField.text.toString().toIntOrNull() ?: 0
                    val height =
                        heightField.text.toString().toIntOrNull() ?: 0
                    if (width !in 1..12000 || height !in 1..12000 ||
                        width.toLong() * height.toLong() > 50_000_000L
                    ) {
                        Toast.makeText(
                            this, R.string.resize_invalid, Toast.LENGTH_LONG
                        ).show()
                        return@setOnClickListener
                    }
                    dialog.dismiss()
                    runResize(uri, page, width, height)
                }
        }
        dialog.show()
    }

    private fun runResize(uri: Uri, page: ViewerPage, width: Int, height: Int) {
        statusText.text = getString(R.string.resize_working)
        statusText.visibility = View.VISIBLE
        Executors.newSingleThreadExecutor().execute {
            try {
                val bitmap = ImageEditSupport.decodeForResize(
                    this, uri, page.name, width, height
                ) ?: throw Exception(getString(R.string.editor_open_error))
                val preferPng = page.mime == "image/png" ||
                    page.name.lowercase().endsWith(".png")
                val saved = try {
                    ImageEditSupport.saveCopy(
                        this, page.name,
                        "redimensionada_${width}x$height", bitmap, preferPng
                    )
                } finally {
                    bitmap.recycle()
                }
                runOnUiThread {
                    statusText.visibility = View.GONE
                    pages = pages.mapIndexed { i, p ->
                        if (i == index) {
                            p.copy(
                                uri = saved.uri.toString(),
                                name = saved.name,
                                size = saved.sizeBytes,
                                mime = saved.mimeType
                            )
                        } else {
                            p
                        }
                    }
                    Toast.makeText(
                        this, R.string.resize_done_title, Toast.LENGTH_LONG
                    ).show()
                    render()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.visibility = View.GONE
                    Toast.makeText(
                        this,
                        e.message ?: getString(R.string.editor_open_error),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    override fun onActivityResult(
        requestCode: Int, resultCode: Int, data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 90 && resultCode == RESULT_OK && data != null) {
            val savedUri = data.getStringExtra(ImageEditorActivity.RESULT_URI)
            if (savedUri != null) {
                pages = pages.mapIndexed { i, p ->
                    if (i == index) {
                        p.copy(
                            uri = savedUri,
                            name = data.getStringExtra(
                                ImageEditorActivity.RESULT_NAME
                            ) ?: p.name,
                            size = data.getLongExtra(
                                ImageEditorActivity.RESULT_SIZE, p.size
                            ),
                            mime = data.getStringExtra(
                                ImageEditorActivity.RESULT_MIME
                            ) ?: p.mime
                        )
                    } else {
                        p
                    }
                }
                render()
            }
        }
    }

    private fun toggleInfo() {
        infoPanel.visibility =
            if (infoPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    private fun shareCurrent() {
        val page = currentPages().getOrNull(index) ?: return
        val uriText = page.uri ?: run {
            Toast.makeText(this, R.string.error_open, Toast.LENGTH_SHORT).show()
            return
        }
        // La URI de streaming solo vale dentro de la app: compartir
        // descarga el archivo entero descifrado y comparte ese.
        if (WdfStreamServer.isStreamUri(uriText)) {
            val loader = fullPageLoader
            if (loader == null) {
                Toast.makeText(this, R.string.error_open, Toast.LENGTH_LONG).show()
                return
            }
            statusText.text = getString(R.string.tg_downloading)
            statusText.visibility = View.VISIBLE
            loader(page) { loadedUri, error ->
                runOnUiThread {
                    statusText.visibility = View.GONE
                    if (loadedUri != null) {
                        shareUri(page, loadedUri)
                    } else {
                        Toast.makeText(
                            this,
                            error ?: getString(R.string.error_open),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
            return
        }
        shareUri(page, uriText)
    }

    private fun shareUri(page: ViewerPage, uriText: String) {
        var uri = Uri.parse(uriText)
        if (uri.scheme == "file") {
            val file = java.io.File(uri.path ?: "")
            if (file.exists()) uri = ShareProvider.uriFor(file)
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = page.mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, getString(R.string.share)))
    }

    // Vídeo aunque el índice dijera imagen: URI de streaming WDF2,
    // MIME de vídeo o extensión de vídeo del archivo descargado.
    private fun effectiveVideo(page: ViewerPage, uri: Uri): Boolean {
        if (page.isVideo) return true
        if (WdfStreamServer.isStreamUri(uri.toString())) return true
        if (page.mime.startsWith("video/")) return true
        val ext = (uri.path ?: "").substringAfterLast('.', "").lowercase()
        return ext in setOf("mp4", "mov", "mkv", "webm", "avi", "m4v", "3gp")
    }

    private fun showMedia(page: ViewerPage, uri: Uri, token: Int) {
        if (effectiveVideo(page, uri)) {
            val video = VideoView(this).apply {
                setVideoURI(uri)
                val controller = MediaController(this@ViewerActivity)
                controller.setAnchorView(this)
                setMediaController(controller)
                setOnPreparedListener { player ->
                    player.isLooping = false
                    start()
                }
                setOnErrorListener { _, what, extra ->
                    if (WdfStreamServer.isStreamUri(uri.toString())) {
                        // Fallo de streaming: se descarga entero y se
                        // reproduce desde el archivo, en vez de dejar
                        // el vídeo sin abrir.
                        val reason = WdfStreamServer.lastError
                        statusText.text =
                            getString(R.string.tg_downloading) +
                                if (reason.isNotEmpty()) {
                                    "\n$reason"
                                } else {
                                    ""
                                }
                        statusText.visibility = View.VISIBLE
                        val loader = fullPageLoader
                        if (loader != null && page.ref.isNotEmpty()) {
                            loader(page) { loadedUri, error ->
                                runOnUiThread {
                                    if (token != loadToken) {
                                        return@runOnUiThread
                                    }
                                    if (loadedUri != null) {
                                        pages = pages.mapIndexed { i, p ->
                                            if (i == index) {
                                                p.copy(uri = loadedUri)
                                            } else {
                                                p
                                            }
                                        }
                                        render()
                                    } else {
                                        statusText.text = error
                                            ?: getString(R.string.error_open)
                                        statusText.visibility = View.VISIBLE
                                    }
                                }
                            }
                        }
                        return@setOnErrorListener true
                    }
                    // Códec no soportado por el reproductor interno:
                    // ofrecer abrirlo con un reproductor externo.
                    Toast.makeText(
                        this@ViewerActivity,
                        getString(R.string.error_open) + " ($what/$extra)",
                        Toast.LENGTH_LONG
                    ).show()
                    try {
                        val external = Intent(Intent.ACTION_VIEW).apply {
                            val shareUri = if (uri.scheme == "file") {
                                ShareProvider.uriFor(java.io.File(uri.path ?: ""))
                            } else {
                                uri
                            }
                            setDataAndType(shareUri, page.mime)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(external)
                    } catch (e: Exception) {
                    }
                    true
                }
            }
            videoView = video
            pageHost.addView(video, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER
            ))
            attachPageSwipe(video)
        } else {
            val image = ZoomImageView(this).apply {
                contentDescription = page.name
                onTap = { toggleHeader() }
                onSwipe = { delta -> move(delta) }
            }
            pageHost.addView(image, match())
            val maxSide = maxOf(
                resources.displayMetrics.widthPixels,
                resources.displayMetrics.heightPixels
            ) * 2
            Executors.newSingleThreadExecutor().execute {
                val bitmap = try {
                    if (uri.scheme == "file") {
                        val f = java.io.File(uri.path ?: "")
                        if (f.isFile && f.length() > 0) {
                            Thumbnails.decodeSampledFile(f, maxSide)
                        } else null
                    } else {
                        Thumbnails.decodeSampled(this, uri, maxSide)
                    }
                } catch (e: Exception) {
                    null
                }
                runOnUiThread {
                    if (token != loadToken) return@runOnUiThread
                    if (bitmap != null) {
                        image.setBitmap(bitmap)
                        val pageNow = currentPages().getOrNull(index)
                        if (pageNow != null && !pageNow.info.contains("×")) {
                            val dateText = if (pageNow.dateSeconds > 0) {
                                SimpleDateFormat(
                                    "dd/MM/yyyy HH:mm", Locale.getDefault()
                                ).format(Date(pageNow.dateSeconds * 1000))
                            } else {
                                ""
                            }
                            buildInfo(
                                pageNow.copy(
                                    info = listOf(
                                        pageNow.info,
                                        "${bitmap.width} × ${bitmap.height}"
                                    ).filter { it.isNotEmpty() }.joinToString("\n")
                                ),
                                dateText
                            )
                        }
                    } else {
                        statusText.text = getString(R.string.error_open)
                        statusText.visibility = View.VISIBLE
                    }
                }
            }
        }
    }

    // Deslizar sobre el vídeo para cambiar de página.
    private fun attachPageSwipe(view: View) {
        var downX = 0f
        var downY = 0f
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    false
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (abs(dx) > dp(70) && abs(dx) > abs(dy) * 1.5f) {
                        move(if (dx < 0) 1 else -1)
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }
    }

    // Swipe izquierda/derecha también sobre vídeo: anterior/siguiente
    // sin romper los controles (se ignora la zona inferior del
    // controlador y la cabecera superior).
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val page = currentPages().getOrNull(index)
        if (page != null && page.isVideo) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touchDownX = event.x
                    touchDownY = event.y
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.x - touchDownX
                    val dy = event.y - touchDownY
                    val height = resources.displayMetrics.heightPixels
                    val inControls = touchDownY > height - dp(140) ||
                        touchDownY < dp(90)
                    if (!inControls && abs(dx) > dp(70) &&
                        abs(dx) > abs(dy) * 1.5f
                    ) {
                        move(if (dx < 0) 1 else -1)
                        return true
                    }
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onPause() {
        super.onPause()
        videoView?.pause()
    }

    override fun onDestroy() {
        // Salir del visor cierra el servidor local de streaming.
        val stream = activeStreamUri
        if (stream != null) {
            WdfStreamServer.closeCurrent()
            pages = pages.map {
                if (it.uri == stream) it.copy(uri = null) else it
            }
            activeStreamUri = null
        }
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterFullscreen()
    }

    private fun enterFullscreen() {
        window.insetsController?.let { controller ->
            controller.hide(
                WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
            )
            controller.systemBarsBehavior =
                WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun toggleHeader() {
        headerVisible = !headerVisible
        header.visibility = if (headerVisible) View.VISIBLE else View.GONE
        footer.visibility = header.visibility
        if (!headerVisible) infoPanel.visibility = View.GONE
        if (headerVisible) enterFullscreen()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

// Imagen con zoom de dedos, arrastre y doble toque, sin librerías.
// Sin zoom, deslizar horizontal cambia de foto en el visor.
class ZoomImageView(context: Context) : ImageView(context) {

    var onTap: (() -> Unit)? = null
    var onSwipe: ((Int) -> Unit)? = null

    private val matrix = Matrix()
    private var scale = 1f
    private var minScale = 1f
    private val maxScale = 6f
    private var bitmapWidth = 0
    private var bitmapHeight = 0
    private val lastTouch = PointF()
    private var downTime = 0L
    private var downX = 0f
    private var downY = 0f
    private var lastTapTime = 0L

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val factor = detector.scaleFactor
                val newScale = min(max(scale * factor, minScale), maxScale * minScale)
                val applied = newScale / scale
                scale = newScale
                matrix.postScale(
                    applied, applied, detector.focusX, detector.focusY
                )
                clampTranslation()
                imageMatrix = matrix
                return true
            }
        }
    )

    init {
        scaleType = ScaleType.MATRIX
    }

    fun setBitmap(bitmap: Bitmap) {
        bitmapWidth = bitmap.width
        bitmapHeight = bitmap.height
        setImageBitmap(bitmap)
        post { fitToView() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (bitmapWidth > 0 && scale == minScale) fitToView()
    }

    private fun fitToView() {
        if (width == 0 || height == 0 || bitmapWidth == 0) return
        minScale = min(
            width.toFloat() / bitmapWidth,
            height.toFloat() / bitmapHeight
        )
        scale = minScale
        matrix.reset()
        matrix.postScale(scale, scale)
        matrix.postTranslate(
            (width - bitmapWidth * scale) / 2f,
            (height - bitmapHeight * scale) / 2f
        )
        imageMatrix = matrix
    }

    private fun clampTranslation() {
        val values = FloatArray(9)
        matrix.getValues(values)
        val scaledWidth = bitmapWidth * scale
        val scaledHeight = bitmapHeight * scale
        var dx = 0f
        var dy = 0f
        dx = if (scaledWidth <= width) {
            (width - scaledWidth) / 2f - values[Matrix.MTRANS_X]
        } else {
            when {
                values[Matrix.MTRANS_X] > 0 -> -values[Matrix.MTRANS_X]
                values[Matrix.MTRANS_X] < width - scaledWidth ->
                    width - scaledWidth - values[Matrix.MTRANS_X]
                else -> 0f
            }
        }
        dy = if (scaledHeight <= height) {
            (height - scaledHeight) / 2f - values[Matrix.MTRANS_Y]
        } else {
            when {
                values[Matrix.MTRANS_Y] > 0 -> -values[Matrix.MTRANS_Y]
                values[Matrix.MTRANS_Y] < height - scaledHeight ->
                    height - scaledHeight - values[Matrix.MTRANS_Y]
                else -> 0f
            }
        }
        matrix.postTranslate(dx, dy)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouch.set(event.x, event.y)
                downTime = event.eventTime
                downX = event.x
                downY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress && event.pointerCount == 1 &&
                    scale > minScale * 1.05f
                ) {
                    matrix.postTranslate(
                        event.x - lastTouch.x, event.y - lastTouch.y
                    )
                    clampTranslation()
                    imageMatrix = matrix
                    lastTouch.set(event.x, event.y)
                }
            }
            MotionEvent.ACTION_UP -> {
                val dx = event.x - downX
                val dy = event.y - downY
                val moved = max(abs(dx), abs(dy))
                // Sin zoom, deslizar horizontal pasa de foto.
                if (scale <= minScale * 1.05f && abs(dx) > width / 5f &&
                    abs(dx) > abs(dy) * 1.5f
                ) {
                    onSwipe?.invoke(if (dx < 0) 1 else -1)
                    return true
                }
                if (moved < 24 && event.eventTime - downTime < 300) {
                    if (event.eventTime - lastTapTime < 350) {
                        if (scale > minScale * 1.05f) {
                            fitToView()
                        } else {
                            val target = minScale * 2.5f
                            val applied = target / scale
                            scale = target
                            matrix.postScale(applied, applied, event.x, event.y)
                            clampTranslation()
                            imageMatrix = matrix
                        }
                        lastTapTime = 0L
                    } else {
                        lastTapTime = event.eventTime
                        onTap?.invoke()
                    }
                }
            }
        }
        return true
    }
}
