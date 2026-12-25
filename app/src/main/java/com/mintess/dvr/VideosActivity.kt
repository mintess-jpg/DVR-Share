package com.mintess.dvr

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import java.text.DateFormat
import java.util.Date

/** Lightweight in-app video browser centered inside car safe-zone margins. */
class VideosActivity : AppCompatActivity() {

    private lateinit var tvEmpty: TextView
    private lateinit var listView: ListView
    private lateinit var tvSubtitle: TextView
    private var videos: List<VideoItem> = emptyList()
    private val adapter = VideoAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_videos)

        tvEmpty = findViewById(R.id.tvEmptyVideos)
        tvSubtitle = findViewById(R.id.tvVideosSubtitle)
        listView = findViewById(R.id.listVideos)
        listView.adapter = adapter
        listView.setOnItemClickListener { _, _, position, _ ->
            val item = videos.getOrNull(position) ?: return@setOnItemClickListener
            startActivity(
                Intent(this, PlayerActivity::class.java)
                    .putExtra(PlayerActivity.EXTRA_PATH, item.file.absolutePath)
                    .putExtra(PlayerActivity.EXTRA_NAME, item.name)
            )
        }

        findViewById<MaterialButton>(R.id.btnBackVideos).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btnRefreshVideos).setOnClickListener {
            tvSubtitle.text = getString(R.string.scanning)
            VideoRepo.rescanAsync(this) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) bindItems()
                }
            }
        }

        bindItems()
        if (videos.isEmpty()) {
            VideoRepo.rescanAsync(this) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) bindItems()
                }
            }
        }
    }

    private fun bindItems() {
        videos = VideoRepo.items
        tvSubtitle.text = if (videos.isEmpty()) {
            getString(R.string.no_videos)
        } else {
            getString(R.string.videos_summary, videos.size, Fmt.size(VideoRepo.totalBytes))
        }
        tvEmpty.visibility = if (videos.isEmpty()) View.VISIBLE else View.GONE
        listView.visibility = if (videos.isEmpty()) View.GONE else View.VISIBLE
        adapter.notifyDataSetChanged()
    }

    private inner class VideoAdapter : BaseAdapter() {
        private val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)

        override fun getCount(): Int = videos.size
        override fun getItem(position: Int): VideoItem = videos[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(parent.context)
                .inflate(R.layout.item_video, parent, false)
            val item = videos[position]
            view.findViewById<TextView>(R.id.tvVideoName).text = item.name
            val meta = item.folder + " · " + fmt.format(Date(item.mtime)) + " · " + Fmt.size(item.size)
            view.findViewById<TextView>(R.id.tvVideoMeta).text = meta
            return view
        }
    }
}
