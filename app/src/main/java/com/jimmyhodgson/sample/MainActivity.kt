package com.jimmyhodgson.sample

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.jimmyhodgson.uploadserver.UploadConfig
import com.jimmyhodgson.uploadserver.UploadEvent
import com.jimmyhodgson.uploadserver.UploadServer
import com.jimmyhodgson.uploadserver.qr.createQrCode
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/** Permission needed to accept local connections. */
private const val LOCAL_NETWORK_PERMISSION =
    "android.permission.ACCESS_LOCAL_NETWORK"

/** First Android version that has the permission. */
private const val PERMISSION_API = 37

/** Size of the status text. */
private const val TEXT_SIZE_SP = 24f

/** One server per process, so a new activity cannot clash with an old. */
private var sharedServer: UploadServer? = null

/** Fingerprint bytes shown on each line. */
private const val PAIRS_PER_LINE = 16

/** The QR code is this fraction of the screen height. */
private const val QR_HEIGHT_DIVISOR = 2

/** Separates the bytes of a fingerprint. */
private const val SEPARATOR = ":"

/**
 * Sample screen that receives uploads while it is visible and shows where to
 * send them.
 */
class MainActivity : Activity() {
    /** Runs work on the main thread. */
    private val scope = MainScope()

    /** The shared upload server. */
    private val server by lazy {
        sharedServer ?: UploadServer(
            UploadConfig(File(applicationContext.filesDir, "uploads"))
        ).also { sharedServer = it }
    }

    /** Shows the session and the last event. */
    private lateinit var status: TextView

    /** Collects upload events. */
    private lateinit var eventJob: Job

    /** How to reach the server. */
    private var sessionText = ""

    /** QR code of the server's URL. */
    private lateinit var qrCode: ImageView

    /** Builds the screen, asks for permission and listens for events. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply {
            textSize = TEXT_SIZE_SP
            gravity = Gravity.CENTER
        }
        qrCode = ImageView(this).apply { visibility = View.GONE }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(qrCode)
            addView(status)
        }
        setContentView(layout)
        if (Build.VERSION.SDK_INT >= PERMISSION_API) {
            requestPermissions(arrayOf(LOCAL_NETWORK_PERMISSION), 0)
        }
        eventJob = scope.launch {
            server.events.collect {
                status.text = if (it == UploadEvent.IdleStopped) {
                    qrCode.visibility = View.GONE
                    describe(it)
                } else {
                    getString(
                        R.string.status_with_event,
                        sessionText,
                        describe(it)
                    )
                }
            }
        }
    }

    /** Starts the server. */
    override fun onStart() {
        super.onStart()
        scope.launch {
            sessionText = startServer()
            status.text = sessionText
        }
    }

    /** Stops the server. */
    override fun onStop() {
        scope.launch { server.stop() }
        super.onStop()
    }

    /** Stops listening for events. */
    override fun onDestroy() {
        eventJob.cancel()
        super.onDestroy()
    }

    /**
     * @param event something that happened to an upload
     * @return the text to show for it
     */
    private fun describe(event: UploadEvent): String = when (event) {
        is UploadEvent.Progress -> getString(
            R.string.upload_progress,
            event.fileName,
            100 * event.receivedBytes / event.totalBytes
        )

        is UploadEvent.Completed ->
            getString(R.string.upload_done, event.file.name)

        is UploadEvent.Failed ->
            getString(R.string.upload_failed, event.fileName, event.reason)

        UploadEvent.IdleStopped -> getString(R.string.server_stopped)
    }

    /**
     * Starts the server.
     *
     * @return the text to show, either how to connect or why it failed
     */
    private suspend fun startServer(): String = try {
        val session = server.start()
        val screenHeight = resources.displayMetrics.heightPixels
        val qrSize = screenHeight / QR_HEIGHT_DIVISOR
        val qrBitmap = createQrCode(session.pairingUrl, qrSize)
        val fingerprint = wrapFingerprint(session.certificateFingerprint)
        qrCode.setImageBitmap(qrBitmap)
        qrCode.visibility = View.VISIBLE
        getString(
            R.string.server_ready,
            session.url,
            session.pin,
            fingerprint
        )
    } catch (e: IOException) {
        getString(R.string.server_failed, e.message)
    } catch (e: GeneralSecurityException) {
        getString(R.string.server_failed, e.message)
    }
}

/** Breaks a fingerprint into lines that fit the screen. */
private fun wrapFingerprint(fingerprint: String): String = fingerprint
    .split(SEPARATOR)
    .chunked(PAIRS_PER_LINE)
    .joinToString("\n") { it.joinToString(SEPARATOR) }
