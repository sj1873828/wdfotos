package com.wdfotos.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Outline
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

// Swipe para borrar como en pho: una a una, de más antiguas a más
// nuevas; izquierda marca para borrar, derecha guarda. Durante la
// revisión no se borra nada: al final, resumen y confirmación.
class SwipeActivity : Activity() {

    companion object {
        var localItems: List<MediaItem> = emptyList()
        var cloudEntries: List<TelegramEntry> = emptyList()
        var webdavEntries: List<WebDavEntry> = emptyList()
        var webdavStorage: CloudStorage? = null
        var titleText: String = ""
        const val EXTRA_CLOUD = "cloud"
        const val EXTRA_WEBDAV = "webdav"
    }

    private var cloud = false
    private var webdav = false
    private var index = 0
    private val decisions = ArrayList<Boolean>()
    private lateinit var cardHost: FrameLayout
    private lateinit var progressText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var chipsText: TextView
    private lateinit var undoButton: ImageView
    private var finished = false

    private val total: Int
        get() = when {
            webdav -> webdavEntries.size
            cloud -> cloudEntries.size
            else -> localItems.size
        }
    private val marked: Int get() = decisions.count { it }
    private val kept: Int get() = decisions.count { !it }
    private val markedSize: Long
        get() = decisions.indices.filter { decisions[it] }.sumOf { sizeAt(it) }

    private fun sizeAt(i: Int): Long = when {
        webdav -> webdavEntries[i].size
        cloud -> cloudEntries[i].size
        else -> localItems[i].sizeBytes
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        C.load(this)
        cloud = intent.getBooleanExtra(EXTRA_CLOUD, false)
        webdav = intent.getBooleanExtra(EXTRA_WEBDAV, false)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C.surface)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(8), dp(4))
        }
        header.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(C.onSurface)
            contentDescription = getString(R.string.back)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            isClickable = true
            setOnClickListener { tryExit() }
        })
        header.addView(TextView(this).apply {
            text = titleText.ifEmpty { getString(R.string.swipe_delete) }
            textSize = 20f
            setTextColor(C.onSurface)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        undoButton = ImageView(this).apply {
            setImageResource(R.drawable.ic_undo)
            setColorFilter(C.onSurface)
            contentDescription = getString(R.string.undo)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            isClickable = true
            setOnClickListener {
                if (decisions.isNotEmpty() && !finished) {
                    decisions.removeAt(decisions.size - 1)
                    index--
                    render()
                }
            }
        }
        header.addView(undoButton)
        root.addView(header)

        progressText = TextView(this).apply {
            textSize = 15f
            setTextColor(C.onVariant)
            gravity = Gravity.CENTER
        }
        root.addView(progressText)
        progressBar = ProgressBar(
            this, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 1000
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6)
            ).apply { setMargins(dp(20), dp(8), dp(20), dp(8)) }
        }
        root.addView(progressBar)
        chipsText = TextView(this).apply {
            textSize = 14f
            setTextColor(C.onVariant)
            gravity = Gravity.CENTER
            setPadding(dp(16), 0, dp(16), dp(8))
        }
        root.addView(chipsText)

        cardHost = FrameLayout(this)
        root.addView(cardHost, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply { setMargins(dp(16), dp(4), dp(16), dp(8)) })

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(2))
        }
        buttons.addView(circleButton("✕", Color.rgb(255, 90, 90),
            getString(R.string.delete)) { decide(delete = true) })
        buttons.addView(View(this), LinearLayout.LayoutParams(dp(64), 1))
        buttons.addView(circleButton("✓", Color.rgb(90, 220, 140),
            getString(R.string.keep)) { decide(delete = false) })
        root.addView(buttons)
        root.addView(TextView(this).apply {
            text = getString(R.string.swipe_hint)
            textSize = 13f
            setTextColor(C.onVariant)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(4), dp(16), dp(14))
        })

        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
            )
            root.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
        setContentView(root)
        root.requestApplyInsets()
        render()
    }

    private fun circleButton(
        symbol: String, color: Int, label: String, onClick: () -> Unit
    ): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        box.addView(TextView(this).apply {
            text = symbol
            textSize = 30f
            setTextColor(color)
            gravity = Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(dp(2), color)
            }
            layoutParams = LinearLayout.LayoutParams(dp(72), dp(72))
            isClickable = true
            setOnClickListener { onClick() }
        })
        box.addView(TextView(this).apply {
            text = label
            textSize = 13f
            setTextColor(color)
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        })
        return box
    }

    private fun render() {
        undoButton.alpha = if (decisions.isEmpty() || finished) 0.3f else 1f
        if (total == 0) {
            progressText.text = getString(R.string.swipe_progress, 0, 0)
            chipsText.text = ""
            cardHost.removeAllViews()
            cardHost.addView(centerText(getString(R.string.no_local_photos)))
            return
        }
        if (index >= total) {
            finished = true
            progressText.text = getString(R.string.swipe_progress, total, total)
            progressBar.progress = 1000
            chipsText.text = chips()
            cardHost.removeAllViews()
            cardHost.addView(summaryView())
            return
        }
        finished = false
        progressText.text = getString(R.string.swipe_progress, index + 1, total)
        progressBar.progress = (index * 1000) / total
        chipsText.text = chips()
        cardHost.removeAllViews()
        cardHost.addView(card(index))
    }

    private fun chips(): String =
        getString(R.string.swipe_marked, marked) + "   ·   " +
            getString(R.string.swipe_kept, kept) + "   ·   " +
            getString(R.string.swipe_free, formatSize(markedSize))

    private fun centerText(s: String): View = TextView(this).apply {
        text = s
        textSize = 16f
        setTextColor(C.onVariant)
        gravity = Gravity.CENTER
    }

    private fun card(i: Int): View {
        val frame = FrameLayout(this).apply {
            background = rounded(C.containerHighest, 24)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height,
                        dp(24).toFloat())
                }
            }
        }
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        frame.addView(image, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        val name: String
        val meta: String
        val isVideo: Boolean
        if (webdav) {
            val entry = webdavEntries[i]
            val storage = webdavStorage
            name = entry.name
            meta = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
                .format(Date(entry.dateMillis)) + " · " + formatSize(entry.size) +
                if (storage != null) " · " + storage.name else ""
            isVideo = entry.isVideo
            val preview = storage?.let {
                WebDavService.previewFile(this, it, entry.path)
            }
            if (preview != null) {
                Executors.newSingleThreadExecutor().execute {
                    val bitmap = try {
                        android.graphics.BitmapFactory.decodeFile(preview.absolutePath)
                    } catch (e: Exception) { null }
                    runOnUiThread { if (bitmap != null) image.setImageBitmap(bitmap) }
                }
            } else {
                frame.addView(ImageView(this).apply {
                    setImageResource(
                        if (entry.encrypted) R.drawable.ic_lock else R.drawable.ic_cloud
                    )
                    setColorFilter(C.onVariant)
                }, FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER))
                if (storage != null) {
                    Executors.newSingleThreadExecutor().execute {
                        val generated =
                            WebDavService.ensurePreview(this, storage, entry)
                        if (generated != null) {
                            val bitmap = try {
                                android.graphics.BitmapFactory.decodeFile(
                                    generated.absolutePath
                                )
                            } catch (e: Exception) { null }
                            runOnUiThread {
                                if (bitmap != null) image.setImageBitmap(bitmap)
                            }
                        }
                    }
                }
            }
        } else if (cloud) {
            val entry = cloudEntries[i]
            name = entry.name
            meta = entry.date.take(10) + " · " + formatSize(entry.size)
            isVideo = entry.isVideo
            val preview = TelegramIndex.previewFile(this, entry)
            if (preview != null) {
                Executors.newSingleThreadExecutor().execute {
                    val bitmap = try {
                        android.graphics.BitmapFactory.decodeFile(preview.absolutePath)
                    } catch (e: Exception) { null }
                    runOnUiThread { if (bitmap != null) image.setImageBitmap(bitmap) }
                }
            } else {
                frame.addView(ImageView(this).apply {
                    setImageResource(
                        if (entry.encrypted) R.drawable.ic_lock else R.drawable.ic_cloud
                    )
                    setColorFilter(C.onVariant)
                }, FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER))
            }
        } else {
            val item = localItems[i]
            name = item.name
            meta = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
                .format(Date(item.dateAdded * 1000)) + " · " + formatSize(item.sizeBytes)
            isVideo = item.isVideo
            Thumbnails.load(this, item) { bitmap ->
                if (bitmap != null) image.setImageBitmap(bitmap)
            }
        }
        if (isVideo) {
            frame.addView(TextView(this).apply {
                text = "▶"
                textSize = 34f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            ))
        }
        val deleteBadge = badge(getString(R.string.swipe_badge_delete),
            Color.rgb(255, 90, 90), Gravity.TOP or Gravity.END)
        val keepBadge = badge(getString(R.string.swipe_badge_keep),
            Color.rgb(90, 220, 140), Gravity.TOP or Gravity.START)
        frame.addView(deleteBadge)
        frame.addView(keepBadge)
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(140, 0, 0, 0))
            setPadding(dp(16), dp(10), dp(16), dp(12))
        }
        info.addView(TextView(this).apply {
            text = name
            textSize = 16f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            maxLines = 1
        })
        info.addView(TextView(this).apply {
            text = meta
            textSize = 13f
            setTextColor(Color.rgb(220, 220, 220))
        })
        frame.addView(info, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ))
        attachSwipe(frame, deleteBadge, keepBadge)
        return frame
    }

    private fun badge(label: String, color: Int, gravity: Int): TextView =
        TextView(this).apply {
            text = label
            textSize = 18f
            setTextColor(color)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            alpha = 0f
            setPadding(dp(14), dp(8), dp(14), dp(8))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, gravity
            ).apply { setMargins(dp(14), dp(14), dp(14), 0) }
        }

    private fun attachSwipe(frame: View, deleteBadge: View, keepBadge: View) {
        var downX = 0f
        var downTime = 0L
        frame.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downTime = event.eventTime
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    view.translationX = dx
                    view.rotation = dx / 1400f * 57.3f / 10f
                    deleteBadge.alpha = if (dx < 0) (abs(dx) / 110f).coerceAtMost(1f) else 0f
                    keepBadge.alpha = if (dx > 0) (dx / 110f).coerceAtMost(1f) else 0f
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dx = event.rawX - downX
                    val dt = (event.eventTime - downTime).coerceAtLeast(1)
                    val velocity = abs(dx) * 1000f / dt
                    view.translationX = 0f
                    view.rotation = 0f
                    deleteBadge.alpha = 0f
                    keepBadge.alpha = 0f
                    if (abs(dx) > dp(90) || (velocity > 650f && abs(dx) > dp(24))) {
                        decide(delete = dx < 0)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun decide(delete: Boolean) {
        if (finished || index >= total) return
        decisions.add(delete)
        index++
        render()
    }

    private fun summaryView(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(32), dp(24), dp(24))
        }
        box.addView(TextView(this).apply {
            text = getString(R.string.swipe_done)
            textSize = 24f
            setTextColor(C.onSurface)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        })
        box.addView(TextView(this).apply {
            text = getString(
                R.string.swipe_summary, kept, marked, formatSize(markedSize)
            )
            textSize = 16f
            setTextColor(C.onVariant)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(24))
        })
        if (marked > 0) {
            box.addView(Button(this).apply {
                text = getString(R.string.swipe_delete_n, marked)
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = rounded(Color.rgb(200, 60, 60), 20)
                setPadding(dp(24), dp(12), dp(24), dp(12))
                setOnClickListener { confirmDelete(exiting = false) }
            })
        }
        box.addView(Button(this).apply {
            text = getString(
                if (marked > 0) R.string.swipe_exit_no_delete else R.string.close
            )
            isAllCaps = false
            setOnClickListener { finish() }
        })
        return box
    }

    private fun tryExit() {
        if (marked > 0 && !finished) confirmDelete(exiting = true) else finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        tryExit()
    }

    private fun confirmDelete(exiting: Boolean) {
        val builder = AlertDialog.Builder(this)
            .setTitle(getString(R.string.swipe_confirm_title, marked))
            .setMessage(
                getString(R.string.swipe_confirm_body, formatSize(markedSize)) +
                    when {
                        webdav -> "\n" + getString(R.string.delete_webdav_body)
                        cloud -> "\n" + getString(R.string.delete_telegram_body)
                        else -> ""
                    }
            )
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ -> deleteMarked() }
        if (exiting) {
            builder.setNeutralButton(R.string.swipe_exit_no_delete) { _, _ ->
                finish()
            }
        }
        builder.show()
    }

    private fun deleteMarked() {
        val markedIndexes = decisions.indices.filter { decisions[it] }
        if (markedIndexes.isEmpty()) {
            finish()
            return
        }
        if (cloud || webdav) {
            val progress = AlertDialog.Builder(this)
                .setMessage(R.string.swipe_deleting)
                .setCancelable(false)
                .create()
            progress.show()
            Executors.newSingleThreadExecutor().execute {
                var failed = 0
                for (i in markedIndexes) {
                    val ok = try {
                        if (webdav) {
                            val storage = webdavStorage
                            storage != null && WebDavService.deleteEntry(
                                this, storage, webdavEntries[i]
                            )
                        } else {
                            TelegramService.deleteEntry(this, cloudEntries[i])
                        }
                    } catch (e: Exception) {
                        false
                    }
                    if (!ok) failed++
                }
                runOnUiThread {
                    progress.dismiss()
                    showDeletedSummary(markedIndexes.size - failed, failed)
                }
            }
        } else {
            val uris = markedIndexes.map { localItems[it].uri }
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    val pending = MediaStore.createDeleteRequest(contentResolver, uris)
                    startIntentSenderForResult(
                        pending.intentSender, 77, null, 0, 0, 0
                    )
                } catch (e: Exception) {
                    showDeletedSummary(0, markedIndexes.size)
                }
            } else {
                var deleted = 0
                for (uri in uris) {
                    try {
                        deleted += contentResolver.delete(uri, null, null)
                    } catch (e: Exception) { }
                }
                showDeletedSummary(deleted, markedIndexes.size - deleted)
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 77) {
            if (resultCode == RESULT_OK) {
                showDeletedSummary(marked, 0)
            } else {
                Toast.makeText(
                    this, R.string.swipe_delete_cancelled, Toast.LENGTH_LONG
                ).show()
                render()
            }
        }
    }

    private fun showDeletedSummary(deleted: Int, failed: Int) {
        finished = true
        cardHost.removeAllViews()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(32), dp(24), dp(24))
        }
        box.addView(TextView(this).apply {
            text = getString(R.string.swipe_done)
            textSize = 24f
            setTextColor(C.onSurface)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        })
        box.addView(TextView(this).apply {
            text = getString(
                R.string.swipe_deleted_summary, kept, deleted,
                formatSize(markedSize)
            )
            textSize = 16f
            setTextColor(C.onVariant)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(8))
        })
        if (failed > 0) {
            box.addView(TextView(this).apply {
                text = getString(R.string.swipe_failed, failed)
                textSize = 15f
                setTextColor(Color.rgb(255, 90, 90))
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(16))
            })
        }
        box.addView(Button(this).apply {
            text = getString(R.string.close)
            isAllCaps = false
            setOnClickListener { finish() }
        })
        cardHost.addView(box)
        undoButton.alpha = 0.3f
    }

    private fun rounded(color: Int, radiusDp: Int) =
        android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
        }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
