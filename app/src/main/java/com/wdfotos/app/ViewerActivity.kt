package com.wdfotos.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.PointF
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

// Visor a pantalla completa: imagen con zoom de dedos y arrastre,
// vídeo reproduciendo a pantalla completa. Tocar muestra u oculta la
// cabecera con la flecha ← (sin texto), el nombre y la nube.
class ViewerActivity : Activity() {

    companion object {
        const val EXTRA_URI = "uri"
        const val EXTRA_NAME = "name"
        const val EXTRA_VIDEO = "video"
        const val EXTRA_SIZE = "size"
        const val EXTRA_DATE = "date"
        const val EXTRA_MIME = "mime"
        const val EXTRA_CLOUD = "cloud"
    }

    private lateinit var header: LinearLayout
    private var headerVisible = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val uri = Uri.parse(intent.getStringExtra(EXTRA_URI) ?: "")
        val name = intent.getStringExtra(EXTRA_NAME) ?: ""
        val isVideo = intent.getBooleanExtra(EXTRA_VIDEO, false)
        val size = intent.getLongExtra(EXTRA_SIZE, 0L)
        val date = intent.getLongExtra(EXTRA_DATE, 0L)
        val mime = intent.getStringExtra(EXTRA_MIME)
            ?: if (isVideo) "video/*" else "image/*"
        val cloud = intent.getStringExtra(EXTRA_CLOUD) ?: ""

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        if (isVideo) {
            val video = VideoView(this).apply {
                setVideoURI(uri)
                val controller = MediaController(this@ViewerActivity)
                controller.setAnchorView(this)
                setMediaController(controller)
                setOnPreparedListener { player ->
                    player.isLooping = false
                    start()
                }
                setOnErrorListener { _, _, _ ->
                    Toast.makeText(
                        this@ViewerActivity, R.string.error_open, Toast.LENGTH_SHORT
                    ).show()
                    true
                }
                setOnClickListener { toggleHeader() }
            }
            root.addView(video, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            ))
        } else {
            val image = ZoomImageView(this).apply {
                contentDescription = name
                onTap = { toggleHeader() }
            }
            root.addView(image, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
            val maxSide = maxOf(
                resources.displayMetrics.widthPixels,
                resources.displayMetrics.heightPixels
            ) * 2
            Executors.newSingleThreadExecutor().execute {
                val bitmap = try {
                    Thumbnails.decodeSampled(this, uri, maxSide)
                } catch (e: Exception) {
                    null
                }
                runOnUiThread {
                    if (bitmap != null) {
                        image.setBitmap(bitmap)
                    } else {
                        Toast.makeText(
                            this, R.string.error_open, Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }

        header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.argb(160, 0, 0, 0))
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        // Solo la flecha ←, sin texto, como en pho.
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
        val info = TextView(this).apply {
            val dateText = if (date > 0) {
                SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
                    .format(Date(date * 1000))
            } else {
                ""
            }
            text = listOf(name, cloud, dateText, formatSize(size))
                .filter { it.isNotEmpty() }
                .joinToString("\n")
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(dp(8), 0, dp(8), 0)
        }
        header.addView(
            info,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        val share = Button(this).apply {
            text = getString(R.string.share)
            isAllCaps = false
            setOnClickListener {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(send, getString(R.string.share)))
            }
        }
        header.addView(share)
        root.addView(header, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP
        ))

        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
            )
            header.setPadding(dp(8), dp(6) + bars.top, dp(8), dp(6))
            insets
        }
        setContentView(root)
        root.requestApplyInsets()
        enterFullscreen()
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
        if (headerVisible) enterFullscreen()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

// Imagen con zoom de dedos, arrastre y doble toque, sin librerías.
class ZoomImageView(context: Context) : ImageView(context) {

    var onTap: (() -> Unit)? = null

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
                if (!scaleDetector.isInProgress && event.pointerCount == 1) {
                    matrix.postTranslate(
                        event.x - lastTouch.x, event.y - lastTouch.y
                    )
                    clampTranslation()
                    imageMatrix = matrix
                    lastTouch.set(event.x, event.y)
                }
            }
            MotionEvent.ACTION_UP -> {
                val moved = max(
                    kotlin.math.abs(event.x - downX),
                    kotlin.math.abs(event.y - downY)
                )
                if (moved < 24 && event.eventTime - downTime < 300) {
                    if (event.eventTime - lastTapTime < 350) {
                        // Doble toque: alterna entre ajuste y zoom x2,5.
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
