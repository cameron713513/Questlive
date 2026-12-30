package com.example.questmultistream

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.pedro.library.rtmp.RtmpDisplay
import com.pedro.common.ConnectChecker
// "object" is a Kotlin keyword, so this package segment needs backticks.
import com.pedro.encoder.input.gl.render.filters.`object`.TextObjectFilterRender
import com.pedro.encoder.utils.gl.TranslateTo

/**
 * Three independent capture+encode+publish pipelines (one per destination),
 * each backed by its own RtmpDisplay instance and its own MediaProjection
 * grant. Running three screen encodes at once is heavy on a mobile chipset
 * -- expect extra heat/battery drain with "Go Live: All 3". If you only need
 * two platforms, or want to go easier on the headset, start them
 * individually instead.
 *
 * If Android Studio can't resolve RtmpDisplay, ConnectCheckerRtmp,
 * TextObjectFilterRender or TranslateTo: this project pins RootEncoder
 * 2.4.4 in app/build.gradle. The library's internal package names and
 * filter API have moved around across versions -- delete the offending
 * import, type the bare class name in code, and use Alt+Enter ->
 * "Import class" to let the IDE find wherever the version Gradle
 * actually resolved put it. The filter classes in particular live under
 * RootEncoder's "Real-time filters" wiki page if you need to adjust
 * setText/setPosition calls for whatever version you end up on.
 */
class MainActivity : AppCompatActivity() {

    private data class Destination(
        val key: String,
        val serverField: EditText,
        val keyField: EditText,
        val goLiveButton: Button,
        val statusText: TextView
    )

    private val activeStreams = mutableMapOf<String, RtmpDisplay>()
    private val activeTextFilters = mutableMapOf<String, TextObjectFilterRender>()
    private lateinit var destinations: Map<String, Destination>
    private lateinit var projectionManager: MediaProjectionManager
    private lateinit var internalAudioCheckbox: CheckBox
    private lateinit var overlayTextField: EditText

    // Tracks what the *next* screen-capture consent dialog result is for.
    private var pendingKey: String? = null
    private var pendingUrl: String? = null
    private val goLiveAllQueue = ArrayDeque<Pair<String, String>>()

    private val captureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val key = pendingKey
        val url = pendingUrl
        pendingKey = null
        pendingUrl = null

        if (key != null && url != null && result.resultCode == Activity.RESULT_OK && result.data != null) {
            startDestination(key, url, result.resultCode, result.data!!)
        } else if (key != null) {
            setStatus(key, "Permission denied")
        }

        // If this was part of "Go Live: All 3", move on to the next one.
        if (goLiveAllQueue.isNotEmpty()) {
            val (nextKey, nextUrl) = goLiveAllQueue.removeFirst()
            requestCapture(nextKey, nextUrl)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Without this grant the audio encoder cannot start.
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 1)
        }

        projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        destinations = mapOf(
            "twitch" to Destination(
                "twitch",
                findViewById(R.id.edtTwitchServer),
                findViewById(R.id.edtTwitchKey),
                findViewById(R.id.btnTwitch),
                findViewById(R.id.txtTwitchStatus)
            ),
            "youtube" to Destination(
                "youtube",
                findViewById(R.id.edtYoutubeServer),
                findViewById(R.id.edtYoutubeKey),
                findViewById(R.id.btnYoutube),
                findViewById(R.id.txtYoutubeStatus)
            ),
            "tiktok" to Destination(
                "tiktok",
                findViewById(R.id.edtTiktokServer),
                findViewById(R.id.edtTiktokKey),
                findViewById(R.id.btnTiktok),
                findViewById(R.id.txtTiktokStatus)
            )
        )

        destinations.values.forEach { dest ->
            dest.goLiveButton.setOnClickListener { toggleDestination(dest.key) }
        }

        findViewById<Button>(R.id.btnGoLiveAll).setOnClickListener { goLiveAll() }
        findViewById<Button>(R.id.btnStopAll).setOnClickListener { stopAll() }

        internalAudioCheckbox = findViewById(R.id.chkInternalAudio)
        overlayTextField = findViewById(R.id.edtOverlayText)

        // Lets you edit the caption while already live, no restart needed.
        overlayTextField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val text = s?.toString().orEmpty()
                activeTextFilters.values.forEach { it.setText(text, 32f, Color.WHITE) }
            }
        })
    }

    private fun toggleDestination(key: String) {
        if (activeStreams.containsKey(key)) {
            stopDestination(key)
        } else {
            val dest = destinations.getValue(key)
            val url = buildUrl(dest)
            if (url == null) {
                Toast.makeText(this, "Enter a server URL and stream key for $key first", Toast.LENGTH_SHORT).show()
                return
            }
            requestCapture(key, url)
        }
    }

    private fun goLiveAll() {
        goLiveAllQueue.clear()
        val toStart = destinations.values
            .filter { !activeStreams.containsKey(it.key) }
            .mapNotNull { dest -> buildUrl(dest)?.let { dest.key to it } }

        if (toStart.isEmpty()) {
            Toast.makeText(this, "Fill in server + key for at least one platform", Toast.LENGTH_SHORT).show()
            return
        }

        goLiveAllQueue.addAll(toStart.drop(1))
        requestCapture(toStart.first().first, toStart.first().second)
    }

    private fun stopAll() {
        activeStreams.keys.toList().forEach { stopDestination(it) }
    }

    private fun buildUrl(dest: Destination): String? {
        val server = dest.serverField.text.toString().trim().trimEnd('/')
        val key = dest.keyField.text.toString().trim()
        if (server.isEmpty() || key.isEmpty()) return null
        return "$server/$key"
    }

    private fun requestCapture(key: String, url: String) {
        pendingKey = key
        pendingUrl = url
        ContextCompat.startForegroundService(this, Intent(this, StreamForegroundService::class.java))
        setStatus(key, "Requesting screen capture permission...")
        captureLauncher.launch(projectionManager.createScreenCaptureIntent())
    }

    private fun startDestination(key: String, url: String, resultCode: Int, data: Intent) {
        val checker = object : ConnectChecker {
            override fun onConnectionStarted(url: String) {}
            override fun onConnectionSuccess() = setStatus(key, "LIVE")
            override fun onConnectionFailed(reason: String) {
                setStatus(key, "Failed: $reason")
                runOnUiThread { stopDestination(key); setStatus(key, "Failed: $reason") }
            }
            override fun onNewBitrate(bitrate: Long) { /* no-op */ }
            override fun onDisconnect() = setStatus(key, "Disconnected")
            override fun onAuthError() = setStatus(key, "Auth error -- check stream key")
            override fun onAuthSuccess() { /* no-op */ }
        }

        val rtmpDisplay = RtmpDisplay(applicationContext, true, checker)
        rtmpDisplay.setIntentResult(resultCode, data)

        // prepareInternalAudio() captures other apps'/games' audio via the
        // same MediaProjection grant instead of the microphone. Some devices
        // report success but still produce silence for internal audio --
        // if that happens, it's a known RootEncoder/OEM quirk, not something
        // wrong with your stream key; try the mic option as a fallback.
        val audioPrepared = if (internalAudioCheckbox.isChecked) {
            rtmpDisplay.prepareInternalAudio()
        } else {
            rtmpDisplay.prepareAudio()
        }

        if (rtmpDisplay.prepareVideo() && audioPrepared) {
            val overlay = overlayTextField.text.toString()
            if (overlay.isNotBlank()) {
                val filter = TextObjectFilterRender()
                rtmpDisplay.glInterface.setFilter(filter)
                filter.setText(overlay, 32f, Color.WHITE)
                filter.setPosition(TranslateTo.BOTTOM)
                activeTextFilters[key] = filter
            }
            rtmpDisplay.startStream(url)
            activeStreams[key] = rtmpDisplay
            setStatus(key, "Connecting...")
        } else {
            setStatus(key, "Could not start encoder")
        }
    }

    private fun stopDestination(key: String) {
        activeStreams.remove(key)?.let { stream ->
            if (stream.isStreaming) stream.stopStream()
        }
        activeTextFilters.remove(key)
        setStatus(key, "Offline")
        if (activeStreams.isEmpty()) {
            stopService(Intent(this, StreamForegroundService::class.java))
        }
    }

    private fun setStatus(key: String, text: String) {
        runOnUiThread { destinations[key]?.statusText?.text = text }
    }

    override fun onDestroy() {
        activeStreams.keys.toList().forEach { stopDestination(it) }
        super.onDestroy()
    }
}
