package dev.sevin.ctrl.download

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import dev.sevin.ctrl.models.CatalogModel
import dev.sevin.ctrl.models.Sha256Check
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class ModelDownloadState(
    val ok: Boolean,
    val message: String,
    val bytes: Long = 0,
    val total: Long = 0,
    val path: String = "",
)

class ModelDownloader(private val context: Context) {
    private val prefs = context.getSharedPreferences("ctrl_model_downloads", Context.MODE_PRIVATE)

    fun modelDir(): File = File(context.getExternalFilesDir(null) ?: context.filesDir, "models").apply { mkdirs() }

    fun installedFile(model: CatalogModel): File = File(modelDir(), model.filename)

    fun isInstalled(model: CatalogModel): Boolean {
        val file = installedFile(model)
        return file.isFile && file.length() > 0
    }

    fun download(model: CatalogModel, onProgress: (ModelDownloadState) -> Unit): ModelDownloadState {
        val dest = installedFile(model)
        val expected = resolveSha256(model)
        if (expected.isBlank()) {
            return ModelDownloadState(false, "sha256 unavailable for ${model.filename}")
        }
        if (dest.isFile && Sha256Check.matches(dest, expected)) {
            return ModelDownloadState(true, "already installed", dest.length(), dest.length(), dest.absolutePath)
        }
        val tmp = File(modelDir(), model.filename + ".part")
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val id = existingOrEnqueue(manager, model, tmp)
            ?: return ModelDownloadState(false, "download failed")
        prefs.edit().putLong(model.id, id).apply()
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < 60 * 60 * 1000L) {
            manager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
                if (!cursor.moveToFirst()) {
                    prefs.edit().remove(model.id).apply()
                    return ModelDownloadState(false, "download disappeared")
                }
                val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val soFar = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        prefs.edit().remove(model.id).apply()
                        if (!Sha256Check.matches(tmp, expected)) {
                            tmp.delete()
                            return ModelDownloadState(false, "sha256 mismatch", soFar, total)
                        }
                        if (dest.exists()) dest.delete()
                        if (!tmp.renameTo(dest)) {
                            tmp.copyTo(dest, overwrite = true)
                            tmp.delete()
                        }
                        val done = ModelDownloadState(true, "installed ${model.filename}", dest.length(), dest.length(), dest.absolutePath)
                        onProgress(done)
                        return done
                    }
                    DownloadManager.STATUS_FAILED -> {
                        prefs.edit().remove(model.id).apply()
                        val reason = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                        val hint = if (model.gated) " Hugging Face may require accepting the model license." else ""
                        return ModelDownloadState(false, "download failed: reason $reason.$hint", soFar, total)
                    }
                    DownloadManager.STATUS_PAUSED -> {
                        onProgress(ModelDownloadState(true, "paused, waiting to resume", soFar, total))
                    }
                    else -> {
                        val pct = if (total > 0) ((soFar * 100) / total).toInt() else 0
                        onProgress(ModelDownloadState(true, "downloading $pct%", soFar, total))
                    }
                }
            }
            Thread.sleep(500)
        }
        return ModelDownloadState(false, "download timed out")
    }

    fun resolveSha256(model: CatalogModel): String {
        val fromApi = try {
            val url = URL("https://huggingface.co/api/models/${model.repo}/tree/main")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 20000
            }
            conn.inputStream.bufferedReader().use { reader ->
                val arr = JSONArray(reader.readText())
                var found = ""
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    if (obj.optString("path") == model.filename) {
                        found = obj.optJSONObject("lfs")?.optString("oid").orEmpty()
                        break
                    }
                }
                found
            }
        } catch (_: Exception) {
            ""
        }
        return fromApi.ifBlank { model.sha256 }
    }

    private fun existingOrEnqueue(manager: DownloadManager, model: CatalogModel, tmp: File): Long? {
        val saved = prefs.getLong(model.id, -1L)
        if (saved >= 0) {
            manager.query(DownloadManager.Query().setFilterById(saved))?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    if (status == DownloadManager.STATUS_PENDING ||
                        status == DownloadManager.STATUS_RUNNING ||
                        status == DownloadManager.STATUS_PAUSED ||
                        status == DownloadManager.STATUS_SUCCESSFUL
                    ) {
                        return saved
                    }
                }
            }
            manager.remove(saved)
            prefs.edit().remove(model.id).apply()
        }
        if (tmp.exists()) tmp.delete()
        val request = DownloadManager.Request(Uri.parse(model.resolveUrl))
            .setTitle(model.title)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(context, null, "models/${model.filename}.part")
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(true)
        return try {
            manager.enqueue(request)
        } catch (_: Exception) {
            null
        }
    }
}
