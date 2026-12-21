package com.hopa.embed

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.hopa.data.store.DataStoreSettingsRepository
import com.hopa.data.store.KeystoreSecretStore
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Native model settings screen for the embedded engine (FR-005).
 *
 * Provider, endpoint, model and API key are plain Android views; the stored key
 * is never displayed, and only a non-blank key replaces it. Saving runs off the
 * main thread and verifies the key readback through :data's Keystore store.
 */
class ModelSettingsActivity : Activity() {
    private lateinit var providerField: EditText
    private lateinit var endpointField: EditText
    private lateinit var modelField: EditText
    private lateinit var keyField: EditText
    private lateinit var statusView: TextView
    private lateinit var saveButton: Button
    private lateinit var editor: ModelSettingsEditor
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        editor = ModelSettingsEditor(
            DataStoreSettingsRepository(applicationContext, KeystoreSecretStore(applicationContext)),
        )
        providerField = field("Provider (openai, lan or stub)", InputType.TYPE_CLASS_TEXT)
        endpointField = field("Endpoint", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        modelField = field("Model", InputType.TYPE_CLASS_TEXT)
        keyField = field(
            "API key",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        statusView = TextView(this)
        saveButton = Button(this).apply {
            text = "Save"
            setOnClickListener { save() }
        }
        val padding = (20 * resources.displayMetrics.density).toInt()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
            addView(TextView(this@ModelSettingsActivity).apply { text = "Model settings" })
            addView(providerField)
            addView(endpointField)
            addView(modelField)
            addView(keyField)
            addView(saveButton)
            addView(statusView)
        }
        setContentView(layout)
        load()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun field(hintText: String, inputTypeValue: Int): EditText = EditText(this).apply {
        setHint(hintText)
        setInputType(inputTypeValue)
        isSingleLine = true
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
    }

    private fun load() {
        scope.launch {
            val snapshot = runCatching {
                withContext(Dispatchers.IO) { editor.snapshot() }
            }.getOrNull() ?: return@launch
            if (isFinishing || isDestroyed) return@launch
            show(snapshot)
            statusView.text = if (snapshot.keySaved) {
                "A key is saved on this phone"
            } else {
                "No key saved yet"
            }
        }
    }

    private fun show(snapshot: ModelSettingsEditor.Snapshot) {
        providerField.setText(snapshot.provider)
        endpointField.setText(snapshot.endpoint)
        modelField.setText(snapshot.model)
        keyField.setText("")
        keyField.hint = if (snapshot.keySaved) "Leave blank to keep the saved key" else "API key"
    }

    private fun save() {
        val provider = providerField.text.toString()
        val endpoint = endpointField.text.toString()
        val model = modelField.text.toString()
        val key = keyField.text.toString()
        saveButton.isEnabled = false
        statusView.text = "Saving…"
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { editor.save(provider, endpoint, model, key) }
            }
            if (isFinishing || isDestroyed) return@launch
            saveButton.isEnabled = true
            result.onSuccess { notice ->
                val snapshot = runCatching {
                    withContext(Dispatchers.IO) { editor.snapshot() }
                }.getOrNull()
                if (snapshot != null) show(snapshot)
                statusView.text = notice ?: if (snapshot?.keySaved == true) {
                    "Saved. A key is saved on this phone."
                } else {
                    "Saved. No key saved yet."
                }
            }.onFailure { error ->
                statusView.text = safeMessage(error)
            }
        }
    }

    private fun safeMessage(error: Throwable): String =
        if (error is IOException && !error.message.isNullOrBlank()) {
            error.message!!
        } else {
            "Could not save"
        }
}
