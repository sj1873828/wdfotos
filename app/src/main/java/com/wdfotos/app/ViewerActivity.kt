package com.wdfotos.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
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

class ViewerActivity : Activity() {

    companion object {
        const val EXTRA_URI = "uri"
        const val EXTRA_NAME = "name"
        const val EXTRA_VIDEO = "video"
        const val EXTRA_SIZE = "size"
        const val EXTRA_DATE = "date"
        const val EXTRA_MIME = "mime"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val uri = Uri.parse(intent.getStringExtra(EXTRA_URI) ?: "")
        val name = intent.getStringExtra(EXTRA_NAME) ?: ""
        val isVideo = intent.getBooleanExtra(EXTRA_VIDEO, false)
        val size = intent.getLongExtra(EXTRA_SIZE, 0L)
        val date = intent.getLongExtra(EXTRA_DATE, 0L)
        val mime = intent.getStringExtra(EXTRA_MIME) ?: if (isVideo) "video/*" else "image/*"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val back = Button(this).apply {
            text = "‹ ${getString(R.string.back)}"
            isAllCaps = false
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
            text = listOf(name, dateText, formatSize(size))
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
        root.addView(header)

        if (isVideo) {
            val video = VideoView(this).apply {
                setVideoURI(uri)
                val controller = MediaController(this@ViewerActivity)
                controller.setAnchorView(this)
                setMediaController(controller)
                setOnPreparedListener { it.start() }
                setOnErrorListener { _, _, _ ->
                    Toast.makeText(
                        this@ViewerActivity,
                        R.string.error_open,
                        Toast.LENGTH_SHORT
                    ).show()
                    true
                }
            }
            root.addView(
                video,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
                )
            )
        } else {
            val image = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = name
            }
            root.addView(
                image,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
                )
            )
            val maxSide = maxOf(
                resources.displayMetrics.widthPixels,
                resources.displayMetrics.heightPixels
            )
            Executors.newSingleThreadExecutor().execute {
                val bitmap = try {
                    Thumbnails.decodeSampled(this, uri, maxSide)
                } catch (e: Exception) {
                    null
                }
                runOnUiThread {
                    if (bitmap != null) {
                        image.setImageBitmap(bitmap)
                    } else {
                        Toast.makeText(this, R.string.error_open, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        setContentView(root)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
