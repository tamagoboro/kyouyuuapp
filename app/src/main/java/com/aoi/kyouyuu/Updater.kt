package com.aoi.kyouyuu

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File

data class UpdateInfo(val build: Int, val url: String)

/** GitHubのReleases「latest」に新しい版があるか調べて、アプリの中でダウンロード・インストールする */
object Updater {
    private const val API = "https://api.github.com/repos/tamagoboro/kyouyuuapp/releases/tags/latest"
    private const val CHECK_EVERY_MS = 3 * 60 * 60 * 1000L

    private val _available = MutableStateFlow<UpdateInfo?>(null)
    val available: StateFlow<UpdateInfo?> = _available
    private val _progress = MutableStateFlow<Int?>(null) // ダウンロード中の％
    val progress: StateFlow<Int?> = _progress

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("update", Context.MODE_PRIVATE)

    /** 結果の文（設定画面用） */
    suspend fun check(c: Context, force: Boolean = false): String = withContext(Dispatchers.IO) {
        val s = sp(c)
        if (!force && System.currentTimeMillis() - s.getLong("checked", 0L) < CHECK_EVERY_MS) {
            return@withContext s.getString("last_msg", "") ?: ""
        }
        val msg = try {
            val req = Request.Builder().url(API).header("Accept", "application/vnd.github+json").build()
            Api.http.newCall(req).execute().use { r ->
                when {
                    r.code == 404 -> "更新を確認できません（GitHubのリポジトリが非公開のため）"
                    !r.isSuccessful -> "更新を確認できませんでした（HTTP ${r.code}）"
                    else -> {
                        val o = JSONObject(r.body?.string() ?: "{}")
                        val build = Regex("ビルド #(\\d+)").find(o.optString("body"))?.groupValues?.get(1)?.toIntOrNull() ?: 0
                        val assets = o.optJSONArray("assets")
                        var url: String? = null
                        if (assets != null) for (i in 0 until assets.length()) {
                            val a = assets.getJSONObject(i)
                            if (a.optString("name").endsWith(".apk")) url = a.optString("browser_download_url")
                        }
                        if (build > BuildConfig.VERSION_CODE && url != null) {
                            _available.value = UpdateInfo(build, url)
                            "新しい版（ビルド #$build）があります"
                        } else {
                            _available.value = null
                            "最新の版です（ビルド #${BuildConfig.VERSION_CODE}）"
                        }
                    }
                }
            }
        } catch (e: Exception) {
            "更新を確認できませんでした（通信エラー）"
        }
        s.edit().putLong("checked", System.currentTimeMillis()).putString("last_msg", msg).apply()
        msg
    }

    fun canInstall(c: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || c.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(c: Context) {
        val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { c.startActivity(i) } catch (e: Exception) { }
    }

    /** ダウンロードしてインストール画面を出す。失敗したらエラー文 */
    suspend fun downloadAndInstall(c: Context, info: UpdateInfo): String? = withContext(Dispatchers.IO) {
        val dir = File(c.cacheDir, "apk").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val f = File(dir, "kyouyuuapp-${info.build}.apk")
        try {
            _progress.value = 0
            val req = Request.Builder().url(info.url).build()
            Api.http.newBuilder().readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).build()
                .newCall(req).execute().use { r ->
                    if (!r.isSuccessful) return@withContext "ダウンロードできませんでした（HTTP ${r.code}）"
                    val body = r.body ?: return@withContext "ダウンロードできませんでした"
                    val total = body.contentLength()
                    body.byteStream().use { input ->
                        f.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                if (total > 0) _progress.value = (done * 100 / total).toInt()
                            }
                        }
                    }
                }
        } catch (e: Exception) {
            return@withContext "ダウンロードできませんでした（通信エラー）"
        } finally {
            _progress.value = null
        }
        val uri = FileProvider.getUriForFile(c, c.packageName + ".files", f)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        withContext(Dispatchers.Main) {
            try { c.startActivity(i); null } catch (e: Exception) { "インストール画面を開けませんでした" }
        }
    }
}
