package com.hopa.app.overlay

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.hopa.capabilities.accessibility.overlay.MicrophonePort

/**
 * HOPA's microphone port: when permission is already held it answers at once;
 * otherwise a transparent activity runs Android's permission dialog and sends
 * the answer back to the overlay card.
 */
class HopaMicrophonePort(
    private val context: Context,
) : MicrophonePort {
    override fun requestMicrophone(onResult: (Boolean) -> Unit) {
        if (
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            onResult(true)
            return
        }
        MicrophonePermissionActivity.pending = onResult
        val intent = Intent(context, MicrophonePermissionActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        val started = runCatching { context.startActivity(intent) }.isSuccess
        if (!started) {
            MicrophonePermissionActivity.pending = null
            onResult(false)
        }
    }
}
