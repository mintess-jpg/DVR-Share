package com.mintess.dvr

import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.MediaController
import android.widget.TextView
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import java.io.File

/** Ultra-lightweight native player using VideoView + MediaController (zero extra libraries). */
class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PATH = "path"
        const val EXTRA_NAME = "name"
    }

    private lateinit var videoView: VideoView
    private lateinit var tvError: TextView
    private var lastPosition = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        val path = intent.getStringExtra(EXTRA_PATH)
        val name = intent.getStringExtra(EXTRA_NAME) ?: ""
        lastPosition = savedInstanceState?.getInt("pos", 0) ?: 0

        findViewById<TextView>(R.id.tvPlayerTitle).text = name
        findViewById<MaterialButton>(R.id.btnPlayerBack).setOnClickListener { finish() }

        videoView = findViewById(R.id.videoView)
        tvError = findViewById(R.id.tvPlayerError)

        val file = if (path != null) File(path) else null
        if (file == null || !file.isFile) {
            showError(getString(R.string.player_file_missing))
            return
        }

        val controller = MediaController(this)
        controller.setAnchorView(videoView)
        videoView.setMediaController(controller)
        videoView.setVideoURI(Uri.fromFile(file))

        videoView.setOnPreparedListener { mp ->
            tvError.visibility = View.GONE
            if (lastPosition > 0) {
                videoView.seekTo(lastPosition)
            }
            mp.isLooping = false
            videoView.start()
        }
        videoView.setOnErrorListener { _, _, _ ->
            showError(getString(R.string.player_unsupported))
            true
        }
    }

    private fun showError(msg: String) {
        videoView.visibility = View.GONE
        tvError.text = msg
        tvError.visibility = View.VISIBLE
    }

    override fun onPause() {
        if (videoView.isPlaying) {
            lastPosition = videoView.currentPosition
            videoView.pause()
        }
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("pos", lastPosition)
    }

    override fun onDestroy() {
        try {
            videoView.stopPlayback()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }
}
