package de.spule.browser

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse
import java.io.File
import java.time.LocalDate
import java.time.LocalTime

/** Dialoge, Auswahllisten, Datei-Uploads und Berechtigungsfragen von Webseiten. */
class Prompts(private val activity: ComponentActivity) : PromptDelegate, PermissionDelegate {
    private var filePrompt: Pair<PromptDelegate.FilePrompt, GeckoResult<PromptResponse>>? = null
    private var permission: PermissionDelegate.Callback? = null

    private val pickFile = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val (prompt, result) = filePrompt ?: return@registerForActivityResult
        filePrompt = null
        val data = r.data
        val clip = data?.clipData
        val uris = if (clip != null) List(clip.itemCount) { clip.getItemAt(it).uri } else listOfNotNull(data?.data)
        if (r.resultCode != android.app.Activity.RESULT_OK || uris.isEmpty()) { result.complete(prompt.dismiss()); return@registerForActivityResult }
        Thread {
            val files = uris.mapNotNull { runCatching { copy(it) }.getOrNull() }
            activity.runOnUiThread {
                result.complete(
                    when {
                        files.isEmpty() -> prompt.dismiss()
                        prompt.type == PromptDelegate.FilePrompt.Type.MULTIPLE -> prompt.confirm(activity, files.toTypedArray())
                        else -> prompt.confirm(activity, files[0])
                    }
                )
            }
        }.start()
    }
    private val askPermission = activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it }) permission?.grant() else permission?.reject()
        permission = null
    }

    init {
        Thread { File(activity.cacheDir, "uploads").deleteRecursively() }.start()
    }

    private fun copy(uri: Uri): Uri {
        val name = activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }?.let { File(it).name } ?: "datei"
        val dir = File(activity.cacheDir, "uploads/${System.nanoTime()}").apply { mkdirs() }
        val file = File(dir, name)
        activity.contentResolver.openInputStream(uri)!!.use { i -> file.outputStream().use { i.copyTo(it) } }
        return Uri.fromFile(file)
    }

    private fun dialog(title: String?, message: String?) = MaterialAlertDialogBuilder(activity).setTitle(title?.ifBlank { null }).setMessage(message)

    override fun onAlertPrompt(session: GeckoSession, p: PromptDelegate.AlertPrompt): GeckoResult<PromptResponse> {
        val r = GeckoResult<PromptResponse>()
        dialog(p.title, p.message).setPositiveButton("OK", null).setOnDismissListener { if (!p.isComplete) r.complete(p.dismiss()) }.show()
        return r
    }

    override fun onButtonPrompt(session: GeckoSession, p: PromptDelegate.ButtonPrompt): GeckoResult<PromptResponse> {
        val r = GeckoResult<PromptResponse>()
        dialog(p.title, p.message)
            .setPositiveButton("OK") { _, _ -> r.complete(p.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE)) }
            .setNegativeButton("Abbrechen") { _, _ -> r.complete(p.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE)) }
            .setOnDismissListener { if (!p.isComplete) r.complete(p.dismiss()) }.show()
        return r
    }

    private fun field(hint: String, value: String?, password: Boolean = false) = EditText(activity).apply {
        this.hint = hint
        inputType = InputType.TYPE_CLASS_TEXT or if (password) InputType.TYPE_TEXT_VARIATION_PASSWORD else 0
        setText(value)
    }
    private fun column(vararg fields: EditText) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        val pad = (20 * resources.displayMetrics.density).toInt()
        setPadding(pad, 0, pad, 0)
        fields.forEach { addView(it) }
    }

    override fun onTextPrompt(session: GeckoSession, p: PromptDelegate.TextPrompt): GeckoResult<PromptResponse> {
        val r = GeckoResult<PromptResponse>()
        val input = field("", p.defaultValue)
        dialog(p.title, p.message).setView(column(input))
            .setPositiveButton("OK") { _, _ -> r.complete(p.confirm(input.text.toString())) }
            .setNegativeButton("Abbrechen", null)
            .setOnDismissListener { if (!p.isComplete) r.complete(p.dismiss()) }.show()
        return r
    }

    override fun onAuthPrompt(session: GeckoSession, p: PromptDelegate.AuthPrompt): GeckoResult<PromptResponse> {
        val r = GeckoResult<PromptResponse>()
        val onlyPassword = p.authOptions.flags and PromptDelegate.AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD != 0
        val user = field("Benutzername", p.authOptions.username)
        val pass = field("Passwort", p.authOptions.password, password = true)
        dialog(p.title ?: "Anmeldung", p.message).setView(if (onlyPassword) column(pass) else column(user, pass))
            .setPositiveButton("Anmelden") { _, _ ->
                r.complete(if (onlyPassword) p.confirm(pass.text.toString()) else p.confirm(user.text.toString(), pass.text.toString()))
            }
            .setNegativeButton("Abbrechen", null)
            .setOnDismissListener { if (!p.isComplete) r.complete(p.dismiss()) }.show()
        return r
    }

    override fun onChoicePrompt(session: GeckoSession, p: PromptDelegate.ChoicePrompt): GeckoResult<PromptResponse> {
        val r = GeckoResult<PromptResponse>()
        val items = p.choices.flatMap { c -> c.items?.toList() ?: listOf(c) }.filter { !it.separator && !it.disabled }
        val labels = items.map { it.label }.toTypedArray<CharSequence>()
        val d = dialog(p.title, null)
        if (p.type == PromptDelegate.ChoicePrompt.Type.MULTIPLE) {
            val on = BooleanArray(items.size) { items[it].selected }
            d.setMultiChoiceItems(labels, on) { _, i, v -> on[i] = v }
                .setPositiveButton("OK") { _, _ -> r.complete(p.confirm(items.filterIndexed { i, _ -> on[i] }.map { it.id }.toTypedArray())) }
        } else {
            d.setSingleChoiceItems(labels, items.indexOfFirst { it.selected }) { dlg, i -> r.complete(p.confirm(items[i].id)); dlg.dismiss() }
        }
        d.setNegativeButton("Abbrechen", null).setOnDismissListener { if (!p.isComplete) r.complete(p.dismiss()) }.show()
        return r
    }

    override fun onDateTimePrompt(session: GeckoSession, p: PromptDelegate.DateTimePrompt): GeckoResult<PromptResponse> {
        val r = GeckoResult<PromptResponse>()
        val dlg = when (p.type) {
            PromptDelegate.DateTimePrompt.Type.DATE -> {
                val d = runCatching { LocalDate.parse(p.defaultValue!!) }.getOrElse { LocalDate.now() }
                DatePickerDialog(activity, { _, y, m, day -> r.complete(p.confirm(LocalDate.of(y, m + 1, day).toString())) }, d.year, d.monthValue - 1, d.dayOfMonth)
            }
            PromptDelegate.DateTimePrompt.Type.TIME -> {
                val t = runCatching { LocalTime.parse(p.defaultValue!!) }.getOrElse { LocalTime.now() }
                TimePickerDialog(activity, { _, h, min -> r.complete(p.confirm("%02d:%02d".format(h, min))) }, t.hour, t.minute, true)
            }
            else -> return GeckoResult.fromValue(p.dismiss())
        }
        dlg.setOnDismissListener { if (!p.isComplete) r.complete(p.dismiss()) }
        dlg.show()
        return r
    }

    override fun onFilePrompt(session: GeckoSession, p: PromptDelegate.FilePrompt): GeckoResult<PromptResponse> {
        val r = GeckoResult<PromptResponse>()
        val types = p.mimeTypes?.filter { it.contains('/') }.orEmpty()
        val intent = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType(types.singleOrNull() ?: "*/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.type == PromptDelegate.FilePrompt.Type.MULTIPLE)
        if (types.size > 1) intent.putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
        filePrompt?.let { (old, res) -> res.complete(old.dismiss()) }
        filePrompt = p to r
        pickFile.launch(Intent.createChooser(intent, "Datei wählen"))
        return r
    }

    override fun onBeforeUnloadPrompt(session: GeckoSession, p: PromptDelegate.BeforeUnloadPrompt): GeckoResult<PromptResponse> {
        val r = GeckoResult<PromptResponse>()
        dialog("Seite verlassen?", "Deine Eingaben gehen dabei möglicherweise verloren.")
            .setPositiveButton("Verlassen") { _, _ -> r.complete(p.confirm(AllowOrDeny.ALLOW)) }
            .setNegativeButton("Bleiben") { _, _ -> r.complete(p.confirm(AllowOrDeny.DENY)) }
            .setOnDismissListener { if (!p.isComplete) r.complete(p.dismiss()) }.show()
        return r
    }

    override fun onPopupPrompt(session: GeckoSession, p: PromptDelegate.PopupPrompt): GeckoResult<PromptResponse> =
        GeckoResult.fromValue(p.confirm(AllowOrDeny.DENY))

    // ---- Berechtigungen ----
    override fun onAndroidPermissionsRequest(session: GeckoSession, permissions: Array<out String>?, callback: PermissionDelegate.Callback) {
        if (permissions.isNullOrEmpty()) { callback.grant(); return }
        permission?.reject()
        permission = callback
        askPermission.launch(permissions.map { it }.toTypedArray())
    }

    override fun onContentPermissionRequest(session: GeckoSession, perm: ContentPermission): GeckoResult<Int> = when (perm.permission) {
        PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE, PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS ->
            GeckoResult.fromValue(ContentPermission.VALUE_ALLOW)
        PermissionDelegate.PERMISSION_GEOLOCATION, PermissionDelegate.PERMISSION_STORAGE_ACCESS -> {
            val r = GeckoResult<Int>()
            var answer = ContentPermission.VALUE_DENY
            val site = Uri.parse(perm.uri).host ?: perm.uri
            val what = if (perm.permission == PermissionDelegate.PERMISSION_GEOLOCATION) "deinen Standort verwenden" else "Cookies eines eingebetteten Anbieters verwenden"
            dialog(null, "Darf $site $what?")
                .setPositiveButton("Erlauben") { _, _ -> answer = ContentPermission.VALUE_ALLOW }
                .setNegativeButton("Ablehnen", null)
                .setOnDismissListener { r.complete(answer) }.show()
            r
        }
        else -> GeckoResult.fromValue(ContentPermission.VALUE_DENY)
    }
}
