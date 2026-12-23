package com.gapp.proxy.core.xray

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class GeoAssetManager(
    private val context: Context,
    private val httpClient: OkHttpClient,
) {
    val geoDir: File = File(context.filesDir, "geo")

    suspend fun ensureBundledAssetsCopied(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            ensureGeoDir()
            ASSET_NAMES.forEach { name -> copyAssetIfMissing(name) }
        }
    }

    suspend fun updateGeoFiles(geoipUrl: String, geositeUrl: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                ensureGeoDir()
                val targets = listOf(GEOIP_NAME to geoipUrl, GEOSITE_NAME to geositeUrl)
                val staged = ArrayList<Pair<File, File>>(targets.size)
                try {
                    targets.forEach { (name, url) ->
                        val temp = File(geoDir, "$name.download")
                        if (temp.exists()) temp.delete()
                        downloadToTemp(name, url, temp)
                        staged += temp to File(geoDir, name)
                    }
                    staged.forEach { (temp, target) -> moveAtomically(temp, target) }
                } catch (t: Throwable) {
                    staged.forEach { (temp, _) -> temp.delete() }
                    targets.forEach { (name, _) -> File(geoDir, "$name.download").delete() }
                    throw t
                }
            }
        }

    fun lastModifiedEpochMs(): Long = ASSET_NAMES
        .map { File(geoDir, it) }
        .filter { it.isFile }
        .maxOfOrNull { it.lastModified() }
        ?: 0L

    private fun ensureGeoDir() {
        if (!geoDir.isDirectory && !geoDir.mkdirs() && !geoDir.isDirectory) {
            throw IOException("Unable to create geo asset directory: ${geoDir.absolutePath}")
        }
    }

    private fun copyAssetIfMissing(name: String) {
        val target = File(geoDir, name)
        if (target.isFile && target.length() >= MIN_GEO_ASSET_BYTES) return
        val temp = File(geoDir, "$name.tmp")
        if (temp.exists()) temp.delete()
        try {
            context.assets.open("geo/$name").use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            }
            if (temp.length() <= 0L) throw IOException("Bundled geo asset is empty: geo/$name")
            moveAtomically(temp, target)
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
    }

    private fun downloadToTemp(name: String, url: String, temp: File) {
        if (url.isBlank()) throw IOException("Empty download URL for $name")
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Failed to download $name: HTTP ${response.code}")
            }
            val body = response.body ?: throw IOException("Empty response body for $name")
            temp.outputStream().use { output ->
                body.byteStream().use { input -> input.copyTo(output) }
            }
        }
        if (temp.length() <= 0L) throw IOException("Downloaded geo asset is empty: $name")
    }

    private fun moveAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    companion object {
        private const val GEOIP_NAME = "geoip.dat"
        private const val GEOSITE_NAME = "geosite.dat"
        private const val MIN_GEO_ASSET_BYTES = 1_024L
        private const val USER_AGENT = "Gapp/1.0 (Xray-core)"
        private val ASSET_NAMES = listOf(GEOIP_NAME, GEOSITE_NAME)
    }
}
