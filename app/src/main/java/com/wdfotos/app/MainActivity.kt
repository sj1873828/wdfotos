package com.wdfotos.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private var allItems: List<MediaItem> = emptyList()
    private var filter = 0
    private lateinit var grid: GridView
    private lateinit var status: TextView
    private lateinit var adapter: GalleryAdapter
    private val filterButtons = ArrayList<Button>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(16, 20, 24))
        }

        val title = TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 24f
            setTextColor(Color.WHITE)
            setPadding(dp(16), dp(14), dp(16), 0)
        }
        root.addView(title)

        val version = TextView(this).apply {
            text = getString(R.string.version_label)
            textSize = 13f
            setTextColor(Color.rgb(176, 190, 197))
            setPadding(dp(16), dp(2), dp(16), dp(8))
        }
        root.addView(version)

        val filters = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), 0, dp(12), dp(4))
        }
        val labels = listOf(
            getString(R.string.filter_all),
            getString(R.string.filter_photos),
            getString(R.string.filter_videos)
        )
        labels.forEachIndexed { index, label ->
            val button = Button(this).apply {
                text = label
                isAllCaps = false
                setOnClickListener {
                    filter = index
                    refreshFilterButtons()
                    applyFilter()
                }
            }
            filterButtons.add(button)
            filters.addView(
                button,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
        }
        root.addView(filters)

        status = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.rgb(176, 190, 197))
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        root.addView(status)

        adapter = GalleryAdapter()
        grid = GridView(this).apply {
            numColumns = 3
            horizontalSpacing = dp(2)
            verticalSpacing = dp(2)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            setPadding(dp(2), 0, dp(2), dp(2))
            this.adapter = this@MainActivity.adapter
            setOnItemClickListener { _, _, position, _ ->
                val item = this@MainActivity.adapter.itemAt(position)
                val intent = Intent(this@MainActivity, ViewerActivity::class.java).apply {
                    putExtra(ViewerActivity.EXTRA_URI, item.uri.toString())
                    putExtra(ViewerActivity.EXTRA_NAME, item.name)
                    putExtra(ViewerActivity.EXTRA_VIDEO, item.isVideo)
                    putExtra(ViewerActivity.EXTRA_SIZE, item.sizeBytes)
                    putExtra(ViewerActivity.EXTRA_DATE, item.dateAdded)
                    putExtra(ViewerActivity.EXTRA_MIME, item.mimeType)
                }
                startActivity(intent)
            }
        }
        root.addView(
            grid,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )

        setContentView(root)
        refreshFilterButtons()

        if (hasPermission()) {
            loadGallery()
        } else {
            status.text = getString(R.string.permission_needed)
            requestPermissions(requiredPermissions(), 1)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (hasPermission()) {
            loadGallery()
        } else {
            status.text = getString(R.string.permission_needed)
        }
    }

    private fun requiredPermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= 33) {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    private fun hasPermission(): Boolean {
        return requiredPermissions().any {
            checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun loadGallery() {
        status.text = getString(R.string.loading)
        Executors.newSingleThreadExecutor().execute {
            val items = try {
                MediaRepository.load(this)
            } catch (e: Exception) {
                emptyList()
            }
            runOnUiThread {
                allItems = items
                applyFilter()
            }
        }
    }

    private fun applyFilter() {
        val visible = when (filter) {
            1 -> allItems.filter { !it.isVideo }
            2 -> allItems.filter { it.isVideo }
            else -> allItems
        }
        adapter.setItems(visible)
        status.text = if (visible.isEmpty()) {
            getString(R.string.empty)
        } else {
            getString(R.string.count_items, visible.size)
        }
    }

    private fun refreshFilterButtons() {
        filterButtons.forEachIndexed { index, button ->
            button.setTextColor(
                if (index == filter) Color.rgb(79, 195, 247) else Color.WHITE
            )
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private inner class GalleryAdapter : BaseAdapter() {
        private var items: List<MediaItem> = emptyList()

        fun setItems(newItems: List<MediaItem>) {
            items = newItems
            notifyDataSetChanged()
        }

        fun itemAt(position: Int): MediaItem = items[position]

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): MediaItem = items[position]
        override fun getItemId(position: Int): Long = items[position].id

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val cell: FrameLayout
            val image: ImageView
            val badge: TextView
            if (convertView is FrameLayout) {
                cell = convertView
                image = cell.getChildAt(0) as ImageView
                badge = cell.getChildAt(1) as TextView
            } else {
                image = SquareImageView(this@MainActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(Color.rgb(38, 50, 56))
                }
                badge = TextView(this@MainActivity).apply {
                    textSize = 12f
                    setTextColor(Color.WHITE)
                    setBackgroundColor(Color.argb(140, 0, 0, 0))
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                }
                cell = FrameLayout(this@MainActivity).apply {
                    addView(
                        image,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                    addView(
                        badge,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            Gravity.BOTTOM or Gravity.END
                        )
                    )
                }
            }
            val item = items[position]
            image.tag = item.id
            image.setImageBitmap(null)
            badge.text = if (item.isVideo) {
                val duration = formatDuration(item.durationMs)
                if (duration.isEmpty()) "▶" else "▶ $duration"
            } else {
                ""
            }
            badge.visibility = if (item.isVideo) View.VISIBLE else View.GONE
            Thumbnails.load(this@MainActivity, item) { bitmap ->
                if (image.tag == item.id && bitmap != null) {
                    image.setImageBitmap(bitmap)
                }
            }
            return cell
        }
    }

    private class SquareImageView(context: android.content.Context) : ImageView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            setMeasuredDimension(width, width)
        }
    }
}
