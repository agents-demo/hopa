package com.hopa.embed

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.hopa.data.store.DataStoreSettingsRepository
import com.hopa.data.store.KeystoreSecretStore
import com.hopa.inference.local.ImportFailure
import com.hopa.inference.local.ImportOutcome
import com.hopa.inference.local.InstalledModel
import com.hopa.inference.local.LocalModelCatalogue
import com.hopa.inference.local.LocalModelQuota
import com.hopa.inference.local.LocalModelRecommendation
import com.hopa.inference.local.ModelRuntime
import com.hopa.inference.local.ModelSpec
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Native model settings screen for the embedded engine (FR-005).
 *
 * Server provider, endpoint, model and API key are plain Android views; the
 * stored key is never displayed, and only a non-blank key replaces it. The same
 * screen manages on-device model files so embedded DigitalMate can run the same
 * GGUF and LiteRT-LM models as the HOPA app.
 */
class ModelSettingsActivity : Activity() {
    private lateinit var providerField: EditText
    private lateinit var endpointField: EditText
    private lateinit var modelField: EditText
    private lateinit var keyField: EditText
    private lateinit var statusView: TextView
    private lateinit var saveButton: Button
    private lateinit var localStatusView: TextView
    private lateinit var localContainer: LinearLayout
    private lateinit var editor: ModelSettingsEditor
    private lateinit var localModels: EmbeddedLocalModels
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var snapshot: ModelSettingsEditor.Snapshot? = null
    private var installedSnapshot: List<InstalledModel> = emptyList()
    private var busy = false
    private var pendingImportSpec: ModelSpec? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        localModels = EmbeddedLocalModels(applicationContext)
        editor = ModelSettingsEditor(
            DataStoreSettingsRepository(applicationContext, KeystoreSecretStore(applicationContext)),
        )
        providerField = field(
            "Provider (openai, lan, on-device or stub)",
            InputType.TYPE_CLASS_TEXT,
        )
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
        localStatusView = TextView(this)
        localContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val padding = (20 * resources.displayMetrics.density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
            addView(TextView(this@ModelSettingsActivity).apply {
                text = "Model settings"
                textSize = 20f
            })
            addView(TextView(this@ModelSettingsActivity).apply {
                text = "Use a server, the demo model, or a model file on this phone."
                textSize = 13f
                setPadding(0, 0, 0, padding / 2)
            })
            addView(providerField)
            addView(endpointField)
            addView(modelField)
            addView(keyField)
            addView(saveButton)
            addView(statusView)
            addView(sectionTitle("On this phone"))
            addView(TextView(this@ModelSettingsActivity).apply {
                text = "Answers stay on the device. Nothing is sent to a server."
                textSize = 13f
                setPadding(0, 0, 0, padding / 2)
            })
            addView(localStatusView)
            addView(localContainer)
        }
        setContentView(
            ScrollView(this).apply {
                addView(content)
            },
        )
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

    private suspend fun readSnapshot(): ModelSettingsEditor.Snapshot? =
        runCatching { withContext(Dispatchers.IO) { editor.snapshot() } }.getOrNull()

    private suspend fun readInstalled(): List<InstalledModel> =
        runCatching { localModels.store.installed() }.getOrDefault(emptyList())

    private fun load() {
        scope.launch {
            val snap = readSnapshot() ?: return@launch
            val installed = readInstalled()
            if (isFinishing || isDestroyed) return@launch
            snapshot = snap
            show(snap)
            statusView.text = if (snap.keySaved) {
                "A key is saved on this phone"
            } else {
                "No key saved yet"
            }
            renderLocal(snap, installed, null, false)
        }
    }

    private suspend fun refreshLocalState(
        message: String?,
        isError: Boolean = false,
        updateFields: Boolean = false,
    ) {
        val snap = readSnapshot() ?: return
        val installed = readInstalled()
        if (isFinishing || isDestroyed) return
        snapshot = snap
        if (updateFields) show(snap)
        renderLocal(snap, installed, message, isError)
    }

    private fun show(snapshot: ModelSettingsEditor.Snapshot) {
        providerField.setText(snapshot.provider)
        endpointField.setText(snapshot.endpoint)
        modelField.setText(snapshot.model)
        keyField.setText("")
        keyField.hint = if (snapshot.keySaved) "Leave blank to keep the saved key" else "API key"
    }

    private fun renderLocal(
        snap: ModelSettingsEditor.Snapshot,
        installed: List<InstalledModel>,
        message: String?,
        isError: Boolean,
    ) {
        installedSnapshot = installed
        localContainer.removeAllViews()
        localStatusView.text = message ?: if (installed.isEmpty()) {
            "No model file installed yet."
        } else {
            "Choose an installed model to answer on-device turns."
        }
        localStatusView.setTextColor(if (isError) ERROR_COLOR else TEXT_COLOR)
        if (message != null) {
            localStatusView.setTypeface(null, if (isError) Typeface.BOLD else Typeface.NORMAL)
        } else {
            localStatusView.setTypeface(null, Typeface.NORMAL)
        }

        val specs = LocalModelCatalogue.models.associateBy { it.id }
        val activeId = snap.activeModelId
            .takeIf { id -> installed.any { it.id == id } }
            ?: installed.maxByOrNull { it.file.lastModified() }?.id.orEmpty()

        if (installed.isNotEmpty()) {
            val total = installed.sumOf { it.bytes }
            localContainer.addView(
                sectionTitle("Installed (${formatBytes(total)} of ${formatBytes(LocalModelQuota.MAX_BYTES)})"),
            )
            installed.forEach { model ->
                val spec = specs[model.id]
                val title = spec?.name ?: model.id
                val active = model.id == activeId
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, 8, 0, 8)
                }
                row.addView(TextView(this).apply {
                    text = title
                    textSize = 16f
                    setTypeface(null, Typeface.BOLD)
                })
                row.addView(TextView(this).apply {
                    text = buildString {
                        append(formatBytes(model.bytes))
                        if (spec != null) {
                            append(" · ")
                            append(runtimeLabel(spec))
                        }
                        if (active && snap.provider.equals("on-device", true)) {
                            append(" · In use")
                        }
                    }
                    textSize = 13f
                })
                val actions = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                actions.addView(actionButton(
                    text = if (active && snap.provider.equals("on-device", true)) "In use" else "Use",
                    enabled = !busy && !(active && snap.provider.equals("on-device", true)),
                ) { useModel(model.id) })
                actions.addView(actionButton("Remove", enabled = !busy) {
                    confirmDelete(model)
                })
                row.addView(actions)
                localContainer.addView(row)
            }
        }

        val recommended = LocalModelRecommendation().recommend(
            ramGb = localModels.ramGb,
            freeBytes = localModels.freeBytes,
        )
        if (recommended != null) {
            val installedRecommended = installed.any { it.id == recommended.id }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 12, 0, 8)
            }
            row.addView(sectionTitle("Recommended for this phone"))
            row.addView(TextView(this).apply {
                text = recommended.name
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
            })
            row.addView(TextView(this).apply {
                text = "${formatBytes(recommended.bytes)} · ${runtimeLabel(recommended)} · " +
                    recommended.license
                textSize = 13f
            })
            if (recommended.notes.isNotEmpty()) {
                row.addView(TextView(this).apply {
                    text = recommended.notes.joinToString(" ")
                    textSize = 12f
                })
            }
            if (installedRecommended) {
                row.addView(TextView(this).apply {
                    text = "Installed."
                    textSize = 13f
                })
            } else {
                val actions = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                if (recommended.downloadable) {
                    actions.addView(actionButton("Download", enabled = !busy) {
                        download(recommended)
                    })
                }
                actions.addView(actionButton("Import file", enabled = !busy) {
                    pickFile(recommended)
                })
                row.addView(actions)
            }
            localContainer.addView(row)
        }

        val downloadable = LocalModelCatalogue.models
            .filter { spec ->
                spec.downloadable &&
                    spec.id != recommended?.id &&
                    installed.none { it.id == spec.id }
            }
            .sortedBy { it.bytes }
        if (downloadable.isNotEmpty()) {
            localContainer.addView(sectionTitle("Also available"))
            downloadable.forEach { spec ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, 8, 0, 8)
                }
                row.addView(TextView(this).apply {
                    text = spec.name
                    textSize = 16f
                    setTypeface(null, Typeface.BOLD)
                })
                row.addView(TextView(this).apply {
                    text = "${formatBytes(spec.bytes)} · ${runtimeLabel(spec)} · ${spec.license}"
                    textSize = 13f
                })
                val actions = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                actions.addView(actionButton("Download", enabled = !busy) {
                    download(spec)
                })
                actions.addView(actionButton("Import", enabled = !busy) {
                    pickFile(spec)
                })
                row.addView(actions)
                localContainer.addView(row)
            }
        }
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 17f
        setTypeface(null, Typeface.BOLD)
        setPadding(0, 16, 0, 4)
    }

    private fun actionButton(
        text: String,
        enabled: Boolean,
        onClick: () -> Unit,
    ): Button = Button(this).apply {
        this.text = text
        isEnabled = enabled
        setOnClickListener { onClick() }
    }

    private fun runtimeLabel(spec: ModelSpec): String =
        if (spec.runtime == ModelRuntime.LITERT_LM) "LiteRT-LM (GPU)" else "llama.cpp"

    private fun save() {
        val provider = providerField.text.toString()
        val endpoint = endpointField.text.toString()
        val model = modelField.text.toString()
        val key = keyField.text.toString()
        if (busy) return
        busy = true
        saveButton.isEnabled = false
        statusView.text = "Saving…"
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { editor.save(provider, endpoint, model, key) }
            }
            busy = false
            if (isFinishing || isDestroyed) return@launch
            saveButton.isEnabled = true
            result.onSuccess { notice ->
                val snap = readSnapshot()
                val installed = readInstalled()
                if (snap != null) {
                    snapshot = snap
                    show(snap)
                    renderLocal(
                        snap,
                        installed,
                        notice,
                        isError = false,
                    )
                }
                statusView.text = notice ?: if (snap?.keySaved == true) {
                    "Saved. A key is saved on this phone."
                } else {
                    "Saved. No key saved yet."
                }
            }.onFailure { error ->
                statusView.text = safeMessage(error)
            }
        }
    }

    private fun useModel(id: String) {
        if (busy) return
        busy = true
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { editor.useLocalModel(id) }
            }
            busy = false
            if (isFinishing || isDestroyed) return@launch
            if (result.isSuccess) {
                refreshLocalState(
                    "On-device answers will use this model.",
                    isError = false,
                    updateFields = true,
                )
            } else {
                localStatusView.text = safeMessage(result.exceptionOrNull())
                localStatusView.setTextColor(ERROR_COLOR)
            }
        }
    }

    private fun confirmDelete(model: InstalledModel) {
        if (busy) return
        val name = LocalModelCatalogue.models.firstOrNull { it.id == model.id }?.name ?: model.id
        AlertDialog.Builder(this)
            .setTitle("Remove $name?")
            .setMessage("Frees ${formatBytes(model.bytes)}. You can download it again.")
            .setPositiveButton("Remove") { _, _ -> deleteModel(model.id) }
            .setNegativeButton("Keep", null)
            .show()
    }

    private fun deleteModel(id: String) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching { localModels.store.delete(id) }
            busy = false
            if (isFinishing || isDestroyed) return@launch
            refreshLocalState("Model removed.", isError = false, updateFields = false)
        }
    }

    private fun download(spec: ModelSpec) {
        if (busy) return
        checkFits(spec)?.let { reason ->
            localStatusView.text = reason
            localStatusView.setTextColor(ERROR_COLOR)
            return
        }
        val key = licenceKey(spec)
        val current = snapshot
        if (current == null || key !in current.acceptedLicences) {
            AlertDialog.Builder(this)
                .setTitle("Download ${spec.name}?")
                .setMessage(
                    buildString {
                        append("Licence: ${spec.license}\n")
                        if (spec.licenseUrl.isNotBlank()) append("${spec.licenseUrl}\n")
                        append("Accepting is stored for this exact file. A new version asks again.")
                    },
                )
                .setPositiveButton("Accept and download") { _, _ -> acceptAndDownload(spec, key) }
                .setNegativeButton("Not now", null)
                .show()
            return
        }
        startDownload(spec)
    }

    private fun acceptAndDownload(spec: ModelSpec, key: String) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { editor.acceptLicence(key) }
            }
            busy = false
            if (isFinishing || isDestroyed) return@launch
            startDownload(spec)
        }
    }

    private fun startDownload(spec: ModelSpec) {
        if (busy) return
        busy = true
        localStatusView.setTextColor(TEXT_COLOR)
        localStatusView.text = "Downloading ${spec.name}…"
        scope.launch {
            val outcome = try {
                localModels.store.download(spec) { read, total ->
                    val percent = if (total > 0) {
                        ((read * 100) / total).toInt().coerceIn(0, 100)
                    } else {
                        null
                    }
                    val label = if (percent != null) {
                        "Downloading ${spec.name}: $percent%"
                    } else {
                        "Downloading ${spec.name}…"
                    }
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) localStatusView.text = label
                    }
                }
            } catch (_: Throwable) {
                ImportOutcome.Failed(ImportFailure.NETWORK)
            }
            busy = false
            if (isFinishing || isDestroyed) return@launch
            val error = errorFor(outcome, downloading = true)
            refreshLocalState(
                error ?: noticeFor(outcome),
                isError = error != null,
                updateFields = false,
            )
        }
    }

    private fun pickFile(spec: ModelSpec) {
        if (busy) return
        pendingImportSpec = spec
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        runCatching { startActivityForResult(intent, REQUEST_IMPORT) }.onFailure {
            pendingImportSpec = null
            localStatusView.text = "No file picker is available on this phone."
            localStatusView.setTextColor(ERROR_COLOR)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_IMPORT) return
        val spec = pendingImportSpec
        pendingImportSpec = null
        val uri = data?.data
        if (resultCode == RESULT_OK && spec != null && uri != null) {
            startImport(uri, spec)
        }
    }

    private fun startImport(uri: Uri, spec: ModelSpec) {
        if (busy) return
        checkFits(spec)?.let { reason ->
            localStatusView.text = reason
            localStatusView.setTextColor(ERROR_COLOR)
            return
        }
        busy = true
        localStatusView.setTextColor(TEXT_COLOR)
        localStatusView.text = "Importing ${spec.name}…"
        scope.launch {
            val outcome = try {
                localModels.store.import(uri, spec)
            } catch (_: Throwable) {
                ImportOutcome.Failed(ImportFailure.CORRUPT)
            }
            busy = false
            if (isFinishing || isDestroyed) return@launch
            val error = errorFor(outcome, downloading = false)
            refreshLocalState(
                error ?: noticeFor(outcome),
                isError = error != null,
                updateFields = false,
            )
        }
    }

    private fun licenceKey(spec: ModelSpec): String = "${spec.id}:${spec.sha256}"

    /** Space and quota in one place, so every path says the same thing. */
    private fun checkFits(spec: ModelSpec): String? {
        if (spec.bytes > localModels.freeBytes) {
            return "Not enough free space for ${spec.name}."
        }
        val total = installedSnapshot.sumOf { it.bytes }
        if (LocalModelQuota.exceeded(total, spec.bytes, LocalModelQuota.MAX_BYTES)) {
            return "Models already use ${formatBytes(total)} of " +
                "${formatBytes(LocalModelQuota.MAX_BYTES)}. Remove one before adding ${spec.name}."
        }
        return null
    }

    private fun noticeFor(outcome: ImportOutcome): String? = when (outcome) {
        is ImportOutcome.Imported -> "Model ready."
        else -> null
    }

    private fun errorFor(outcome: ImportOutcome, downloading: Boolean): String? = when (outcome) {
        is ImportOutcome.Imported -> null
        is ImportOutcome.HashMismatch -> "The file does not match this model; nothing was installed."
        ImportOutcome.TooLarge -> "The file is larger than this model should be."
        ImportOutcome.Empty -> "The file is empty."
        is ImportOutcome.Failed -> when (outcome.reason) {
            ImportFailure.NETWORK -> if (downloading) {
                "The download stopped. Tap Download again and it continues where it left off."
            } else {
                "The file could not be read. Try again."
            }
            ImportFailure.STORAGE -> "Not enough space to finish this model. Remove a model first."
            ImportFailure.UNSUPPORTED_FILE ->
                "This file is not a supported model. Choose a .gguf, .litertlm or .task file."
            ImportFailure.CORRUPT -> "The file is damaged or incomplete. Download it again."
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1L shl 30 ->
            String.format(Locale.US, "%.1f GB", bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 ->
            String.format(Locale.US, "%.0f MB", bytes / (1L shl 20).toDouble())
        else -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    }

    private fun safeMessage(error: Throwable?): String =
        if (error is IOException && !error.message.isNullOrBlank()) {
            error.message!!
        } else {
            "Could not save"
        }

    private companion object {
        const val REQUEST_IMPORT = 42
        val TEXT_COLOR = 0xFF1B1B1F.toInt()
        val ERROR_COLOR = 0xFFB3261E.toInt()
    }
}
