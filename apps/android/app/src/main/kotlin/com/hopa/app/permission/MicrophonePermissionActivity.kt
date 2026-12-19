package com.hopa.app.permission

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle

/** Transparent one-shot permission dialog for the floating card's mic request. */
class MicrophonePermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            finishWith(true)
            return
        }
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_CODE)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE) {
            finishWith(
                grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED,
            )
        }
    }

    override fun onDestroy() {
        if (!isFinishing) {
            pending = null
        }
        super.onDestroy()
    }

    private fun finishWith(granted: Boolean) {
        val callback = pending
        pending = null
        finish()
        callback?.invoke(granted)
    }

    companion object {
        @Volatile
        var pending: ((Boolean) -> Unit)? = null

        private const val REQUEST_CODE = 4605
    }
}
