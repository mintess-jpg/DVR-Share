package com.mintess.dvr

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private val ui = Handler(Looper.getMainLooper())
    private var addrIndex = 0
    private var qrKey = ""

    @Volatile
    private var scanning = false

    private lateinit var tvDot: TextView
    private lateinit var tvState: TextView
    private lateinit var tvUrl: TextView
    private lateinit var tvUrlHint: TextView
    private lateinit var rowQr: View
    private lateinit var ivQr: ImageView
    private lateinit var tvPinLabel: TextView
    private lateinit var tvPin: TextView
    private lateinit var tvClients: TextView
    private lateinit var btnNewPin: MaterialButton
    private lateinit var btnToggle: MaterialButton
    private lateinit var tvVideoCount: TextView
    private lateinit var tvSources: TextView
    private lateinit var btnRescan: MaterialButton
    private lateinit var btnFolders: MaterialButton
    private lateinit var btnBrowse: MaterialButton
    private lateinit var swPin: MaterialSwitch
    private lateinit var swAutoStart: MaterialSwitch
    private lateinit var swBoot: MaterialSwitch
    private lateinit var swInternal: MaterialSwitch
    private lateinit var tvPort: TextView
    private lateinit var btnPort: MaterialButton

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            ui.postDelayed(this, 1500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        bindViews()
        setupListeners()
        requestStorageIfNeeded()
        if (savedInstanceState == null && prefs.autoStart && !ServerService.isRunning()) {
            ServerService.start(this)
        }
        rescanAsync()
    }

    override fun onResume() {
        super.onResume()
        ui.post(ticker)
    }

    override fun onPause() {
        ui.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        rescanAsync()
    }

    // ------------------------------------------------------------------ setup

    private fun bindViews() {
        tvDot = findViewById(R.id.tvDot)
        tvState = findViewById(R.id.tvState)
        tvUrl = findViewById(R.id.tvUrl)
        tvUrlHint = findViewById(R.id.tvUrlHint)
        rowQr = findViewById(R.id.rowQr)
        ivQr = findViewById(R.id.ivQr)
        tvPinLabel = findViewById(R.id.tvPinLabel)
        tvPin = findViewById(R.id.tvPin)
        tvClients = findViewById(R.id.tvClients)
        btnNewPin = findViewById(R.id.btnNewPin)
        btnToggle = findViewById(R.id.btnToggle)
        tvVideoCount = findViewById(R.id.tvVideoCount)
        tvSources = findViewById(R.id.tvSources)
        btnRescan = findViewById(R.id.btnRescan)
        btnFolders = findViewById(R.id.btnFolders)
        btnBrowse = findViewById(R.id.btnBrowse)
        swPin = findViewById(R.id.swPin)
        swAutoStart = findViewById(R.id.swAutoStart)
        swBoot = findViewById(R.id.swBoot)
        swInternal = findViewById(R.id.swInternal)
        tvPort = findViewById(R.id.tvPort)
        btnPort = findViewById(R.id.btnPort)
    }

    private fun setupListeners() {
        btnToggle.setOnClickListener {
            if (ServerService.isRunning()) ServerService.stop(this) else ServerService.start(this)
            ui.postDelayed({ refresh() }, 700)
        }
        tvUrl.setOnClickListener {
            addrIndex++
            qrKey = ""
            refresh()
        }
        btnNewPin.setOnClickListener {
            prefs.regeneratePin()
            qrKey = ""
            refresh()
        }
        btnRescan.setOnClickListener { rescanAsync() }
        btnFolders.setOnClickListener { showFoldersDialog() }
        btnBrowse.setOnClickListener { startActivity(Intent(this, VideosActivity::class.java)) }
        btnPort.setOnClickListener { showPortDialog() }

        swPin.isChecked = prefs.pinRequired
        swPin.setOnCheckedChangeListener { _, checked ->
            prefs.pinRequired = checked
            qrKey = ""
            refresh()
        }
        swAutoStart.isChecked = prefs.autoStart
        swAutoStart.setOnCheckedChangeListener { _, checked -> prefs.autoStart = checked }
        swBoot.isChecked = prefs.startOnBoot
        swBoot.setOnCheckedChangeListener { _, checked -> prefs.startOnBoot = checked }
        swInternal.isChecked = prefs.includeInternal
        swInternal.setOnCheckedChangeListener { _, checked ->
            prefs.includeInternal = checked
            rescanAsync()
        }
    }

    private fun hasStoragePermission(): Boolean =
        Build.VERSION.SDK_INT < 23 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestStorageIfNeeded() {
        if (!hasStoragePermission()) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 100
            )
        }
    }

    // ---------------------------------------------------------------- refresh

    private fun refresh() {
        val running = ServerService.isRunning()
        val error = ServerService.lastError

        tvState.text = when {
            running -> getString(R.string.state_on)
            error != null -> getString(R.string.state_error, error)
            else -> getString(R.string.state_off)
        }
        tvDot.setTextColor(
            ContextCompat.getColor(
                this,
                when {
                    running -> R.color.ok
                    error != null -> R.color.err
                    else -> R.color.off
                }
            )
        )
        btnToggle.setText(if (running) R.string.btn_stop else R.string.btn_start)

        val port = if (running) ServerService.activePort else prefs.port
        val addrs = Net.addresses()
        if (addrs.isEmpty()) {
            tvUrl.text = getString(R.string.no_network)
            tvUrlHint.visibility = View.GONE
            rowQr.visibility = View.GONE
        } else {
            if (addrIndex >= addrs.size) addrIndex = 0
            val a = addrs[addrIndex]
            val base = "http://" + a.ip + ":" + port
            tvUrl.text = base
            tvUrlHint.visibility = View.VISIBLE
            tvUrlHint.text = Net.label(a.iface) +
                (if (addrs.size > 1) "  ·  " + getString(R.string.tap_switch, addrs.size) else "")

            rowQr.visibility = View.VISIBLE
            val link = if (prefs.pinRequired) "$base/?k=" + prefs.pin else "$base/"
            if (running && link != qrKey) {
                qrKey = link
                try {
                    ivQr.setImageBitmap(Qr.create(link, 400))
                } catch (_: Exception) {
                }
            }
            ivQr.visibility = if (running) View.VISIBLE else View.INVISIBLE
        }

        val pinOn = prefs.pinRequired
        tvPin.text = if (pinOn) prefs.pin else "—"
        tvPinLabel.visibility = if (pinOn) View.VISIBLE else View.GONE
        tvPin.visibility = if (pinOn) View.VISIBLE else View.GONE
        btnNewPin.visibility = if (pinOn) View.VISIBLE else View.GONE

        val clients = ServerService.server?.clientCount() ?: 0
        tvClients.text = resources.getQuantityString(R.plurals.clients, clients, clients)
        tvPort.text = getString(R.string.port_label, prefs.port)
    }

    private fun updateStorage() {
        val items = VideoRepo.items
        tvVideoCount.text = if (items.isEmpty()) {
            if (hasStoragePermission()) getString(R.string.no_videos) else getString(R.string.perm_needed)
        } else {
            val base = getString(R.string.videos_summary, items.size, Fmt.size(VideoRepo.totalBytes))
            val free = VideoRepo.freeBytes
            if (free > 0L) base + " · " + getString(R.string.free_space, Fmt.size(free)) else base
        }
        val src = VideoRepo.sources
        tvSources.text = if (src.isEmpty()) getString(R.string.no_sources) else src.joinToString("\n")
    }

    private fun rescanAsync() {
        if (scanning) return
        scanning = true
        tvVideoCount.text = getString(R.string.scanning)
        val appContext = applicationContext
        Thread {
            try {
                VideoRepo.rescan(appContext)
            } catch (_: Throwable) {
            }
            scanning = false
            ui.post {
                if (!isFinishing && !isDestroyed) updateStorage()
            }
        }.start()
    }

    // ---------------------------------------------------------------- dialogs

    private fun promptText(
        titleRes: Int,
        message: String?,
        initial: String,
        multiline: Boolean,
        numeric: Boolean,
        onOk: (String) -> Unit
    ) {
        val input = EditText(this)
        input.setText(initial)
        if (numeric) {
            input.inputType = InputType.TYPE_CLASS_NUMBER
        } else if (multiline) {
            input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            input.minLines = 3
        }
        val box = FrameLayout(this)
        val pad = (20 * resources.displayMetrics.density).toInt()
        box.setPadding(pad, pad / 2, pad, 0)
        box.addView(input)
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(titleRes)
            .setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ -> onOk(input.text.toString()) }
            .setNegativeButton(android.R.string.cancel, null)
        if (message != null) builder.setMessage(message)
        builder.show()
    }

    private fun showFoldersDialog() {
        promptText(
            R.string.folders_title,
            getString(R.string.folders_message),
            prefs.customFolders.joinToString("\n"),
            multiline = true,
            numeric = false
        ) { value ->
            prefs.customFolders = value.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            rescanAsync()
        }
    }

    private fun showPortDialog() {
        promptText(
            R.string.port_title,
            null,
            prefs.port.toString(),
            multiline = false,
            numeric = true
        ) { value ->
            val p = value.trim().toIntOrNull()
            if (p == null || p < 1024 || p > 65535) {
                Toast.makeText(this, R.string.invalid_port, Toast.LENGTH_LONG).show()
            } else {
                prefs.port = p
                qrKey = ""
                if (ServerService.isRunning()) {
                    ServerService.restart(this)
                }
                refresh()
            }
        }
    }
}
