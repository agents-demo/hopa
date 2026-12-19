package com.hopa.capabilities.accessibility.overlay

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.hopa.capabilities.R

/**
 * A single-shot speech recognizer for the floating panel's mic button.
 *
 * The recognizer is created and started on the main thread (a [SpeechRecognizer]
 * must live on the looper that receives its callbacks), and every result or
 * error ends the session and releases it. Nothing here throws at the caller: a
 * recognizer that refuses to be created turns into [DID_NOT_CATCH] rather than
 * a crash into the window.
 */
class SpeechInput(context: Context) : VoiceInput {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    private var recognizer: SpeechRecognizer? = null
    private var onText: ((String) -> Unit)? = null
    private var onError: ((String) -> Unit)? = null
    private var started = false
    /** Which recognizer the live session uses; a language miss retries once. */
    private var activeOnDevice = false
    private var retriedPlain = false

    /** The recognizer language for the live session; the retry inherits it. */
    private var language = "en-US"

    /**
     * Whether the on-device recognizer is both present and creatable on this
     * platform (API 31+, where createOnDeviceSpeechRecognizer exists).
     */
    private fun onDeviceAvailable(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext) }.getOrDefault(false)

    /** Whether any recognizer is present: on-device if available, else the default one. */
    override fun available(): Boolean =
        onDeviceAvailable() || runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)

    /** Whether the app currently holds the microphone permission. */
    override fun permissionGranted(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Begin listening. Returns false when [canUse] is false or a session is
     * already running; otherwise the recognizer is created and started on the
     * main thread and true is returned. On the first non-empty result [onText]
     * is called; on an error or an empty result [onError] is called with
     * [DID_NOT_CATCH]. [language] is the recognition language tag (e.g.
     * "zh-CN"), not the raw system locale.
     */
    override fun start(language: String, onText: (String) -> Unit, onError: (String) -> Unit): Boolean {
        if (!canUse(available(), permissionGranted()) || started) {
            return false
        }
        started = true
        retriedPlain = false
        this.language = language
        this.onText = onText
        this.onError = onError
        main.post { startOnMain() }
        return true
    }

    /** Stop listening and release the recognizer; safe before [start] or twice. */
    override fun stop() {
        started = false
        onText = null
        onError = null
        main.post { teardown() }
    }

    private fun startOnMain() {
        if (!started) {
            return
        }
        beginListening(useOnDevice(onDeviceAvailable(), Build.VERSION.SDK_INT))
    }

    private fun beginListening(useOnDevice: Boolean) {
        if (!started) {
            return
        }
        activeOnDevice = useOnDevice
        val created = runCatching {
            val recognizer =
                if (useOnDevice) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(appContext)
                }
            recognizer.setRecognitionListener(listener)
            recognizer
        }.getOrNull()
        if (created == null) {
            fail(micError())
            return
        }
        recognizer = created
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            // The plain recognizer may need the provider's language packs; only
            // the on-device session is asked to stay offline.
            if (useOnDevice) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        val startedListening = runCatching { created.startListening(intent) }
        android.util.Log.i("HopaSpeech", "start onDevice=$useOnDevice ok=${startedListening.isSuccess}")
        if (startedListening.isFailure) {
            android.util.Log.w("HopaSpeech", "start refused", startedListening.exceptionOrNull())
            teardown()
            fail(micError())
        }
    }

    private val listener = object : RecognitionListener {
        override fun onResults(results: Bundle?) {
            val first = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
            teardown()
            if (first.isNullOrBlank()) {
                fail(micError())
            } else {
                val callback = onText
                clearCallbacks()
                callback?.invoke(first)
            }
        }

        override fun onError(error: Int) {
            android.util.Log.i("HopaSpeech", "error=$error")
            // The on-device recognizer has no model for this phone's language
            // (Hebrew on this build). Retry once through the default
            // recognizer, which can use the provider's language packs.
            if (shouldRetryPlain(error, activeOnDevice, retriedPlain)) {
                retriedPlain = true
                destroyRecognizer()
                beginListening(false)
                return
            }
            teardown()
            fail(micError())
        }

        override fun onReadyForSpeech(params: Bundle?) = Unit

        override fun onBeginningOfSpeech() = Unit

        override fun onRmsChanged(rmsdB: Float) = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = Unit

        override fun onPartialResults(partialResults: Bundle?) = Unit

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun destroyRecognizer() {
        recognizer?.let { runCatching { it.destroy() } }
        recognizer = null
    }

    private fun teardown() {
        started = false
        destroyRecognizer()
    }

    private fun fail(message: String) {
        started = false
        val callback = onError
        clearCallbacks()
        callback?.invoke(message)
    }

    private fun clearCallbacks() {
        onText = null
        onError = null
    }

    private fun micError(): String = appContext.getString(R.string.overlay_mic_error)

    companion object {
        /** The single decision: a mic needs both a recognizer and permission. */
        fun canUse(recognizerAvailable: Boolean, permissionGranted: Boolean): Boolean =
            recognizerAvailable && permissionGranted

        /** The panel's rule, expressed in the same two inputs. */
        fun micEnabled(recognizerAvailable: Boolean, permissionGranted: Boolean): Boolean =
            canUse(recognizerAvailable, permissionGranted)

        /**
         * Pick the on-device recognizer only when it is actually available and
         * the platform can create it (API 31+); otherwise use the plain one.
         */
        fun useOnDevice(onDeviceAvailable: Boolean, sdkInt: Int): Boolean =
            onDeviceAvailable && sdkInt >= Build.VERSION_CODES.S

        /**
         * An on-device recognizer that lacks the phone's language (12 = not
         * supported, 13 = unavailable) earns exactly one retry through the
         * default recognizer; any other error stays as "I didn't catch that."
         */
        fun shouldRetryPlain(
            error: Int,
            activeOnDevice: Boolean,
            alreadyRetried: Boolean,
        ): Boolean = activeOnDevice && !alreadyRetried &&
            (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
    }
}
