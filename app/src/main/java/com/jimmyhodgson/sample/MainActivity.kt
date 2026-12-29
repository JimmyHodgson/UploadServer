package com.jimmyhodgson.sample

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView
import com.jimmyhodgson.uploadserver.UploadServer
import java.io.IOException
import java.security.GeneralSecurityException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

private const val LOCAL_NETWORK_PERMISSION =
    "android.permission.ACCESS_LOCAL_NETWORK"
private const val PERMISSION_API = 37
private const val TEXT_SIZE_SP = 24f

private val server = UploadServer()

class MainActivity : Activity() {
    private val scope = MainScope()
    private lateinit var status: TextView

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
    }

    override fun onStart() {
        super.onStart()
        scope.launch { status.text = startServer() }
    }

    override fun onStop() {
        scope.launch { server.stop() }
        super.onStop()
    }

    private suspend fun startServer(): String =
        try {
            val session = server.start()
            getString(
                R.string.server_ready,
                session.url,
                session.certificateFingerprint
            )
        } catch (e: IOException) {
            getString(R.string.server_failed, e.message)
        } catch (e: GeneralSecurityException) {
            getString(R.string.server_failed, e.message)
        }
}

