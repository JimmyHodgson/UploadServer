package com.jimmyhodgson.sample

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView
import com.jimmyhodgson.uploadserver.UploadConfig
import com.jimmyhodgson.uploadserver.UploadEvent
import com.jimmyhodgson.uploadserver.UploadServer
import kotlinx.coroutines.Job
import java.io.IOException
import java.security.GeneralSecurityException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import java.io.File

private const val LOCAL_NETWORK_PERMISSION =
    "android.permission.ACCESS_LOCAL_NETWORK"
private const val PERMISSION_API = 37
private const val TEXT_SIZE_SP = 24f

private var sharedServer: UploadServer? = null

class MainActivity : Activity() {
    private val scope = MainScope()
    private val server by lazy {
        sharedServer ?: UploadServer(
            UploadConfig(File(applicationContext.filesDir, "uploads"))
        ).also { sharedServer = it }
    }
    private lateinit var status: TextView
    private lateinit var eventJob: Job
    private var sessionText = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply {
            textSize = TEXT_SIZE_SP
            gravity = Gravity.CENTER
        }
        setContentView(status)
        if (Build.VERSION.SDK_INT >= PERMISSION_API) {
            requestPermissions(arrayOf(LOCAL_NETWORK_PERMISSION), 0)
        }
        eventJob = scope.launch {
            server.events.collect {
                status.text = getString(
                    R.string.status_with_event,
                    sessionText,
                    describe(it)
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        scope.launch {
            sessionText = startServer()
            status.text = sessionText
        }
    }

    override fun onStop() {
        scope.launch { server.stop() }
        super.onStop()
    }

    override fun onDestroy() {
        eventJob.cancel()
        super.onDestroy()
    }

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
    }

    private suspend fun startServer(): String =
        try {
            val session = server.start()
            getString(
                R.string.server_ready,
                session.url,
                session.pin,
                session.certificateFingerprint
            )
        } catch (e: IOException) {
            getString(R.string.server_failed, e.message)
        } catch (e: GeneralSecurityException) {
            getString(R.string.server_failed, e.message)
        }
}


