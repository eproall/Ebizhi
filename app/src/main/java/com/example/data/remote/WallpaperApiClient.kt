package com.example.data.remote

import android.graphics.BitmapFactory
import android.net.Uri
import com.example.data.model.PAGE_SIZE
import com.example.data.model.PageFetchResult
import com.example.data.model.WallpaperItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.ceil

class WallpaperApiClient(
    private val cacheDir: File
) {
    private val cacheLock = Any()

    private val httpCacheDir: File
        get() = File(cacheDir, "http_image_cache").apply {
            if (!exists()) mkdirs()
        }

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .cache(Cache(httpCacheDir, 80L * 1024L * 1024L))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val imageCacheFolder: File
        get() = File(cacheDir, "wallpaper_stream_cache").apply {
            if (!exists()) mkdirs()
        }

    suspend fun fetchPage(apiUrl: String, page: Int): PageFetchResult = withContext(Dispatchers.IO) {
        val normalizedUrl = apiUrl.trim()
        val parsedHttpUrl = normalizedUrl.toHttpUrlOrNull()
        require(parsedHttpUrl != null && (parsedHttpUrl.scheme == "http" || parsedHttpUrl.scheme == "https")) {
            "请输入有效的 http:// 或 https:// 图片 API 地址"
        }

        val effectiveUrl = applyPagePlaceholder(normalizedUrl, page)
        val probeOutcome = fetchSingleProbe(effectiveUrl, normalizedUrl)

        when (probeOutcome) {
            is ProbeOutcome.Batch -> {
                val items = probeOutcome.items
                val hasPageParam = normalizedUrl.contains("{page}") ||
                    Regex("([?&])page=\\d*", RegexOption.IGNORE_CASE).containsMatchIn(normalizedUrl)
                val pageSlice = if (hasPageParam || items.size <= PAGE_SIZE) {
                    items.take(PAGE_SIZE)
                } else {
                    val fromIndex = ((page - 1) * PAGE_SIZE).coerceAtMost(items.size)
                    val toIndex = (fromIndex + PAGE_SIZE).coerceAtMost(items.size)
                    if (fromIndex < toIndex) items.subList(fromIndex, toIndex) else items.take(PAGE_SIZE)
                }

                val knownTotal = probeOutcome.knownTotalPages ?: if (!hasPageParam && items.size > PAGE_SIZE) {
                    ceil(items.size.toDouble() / PAGE_SIZE).toInt()
                } else {
                    null
                }

                val enriched = enrichMissingDimensions(ensureUniqueIds(pageSlice))
                PageFetchResult(items = enriched, knownTotalPages = knownTotal)
            }

            is ProbeOutcome.Single -> {
                val collected = mutableListOf<WallpaperItem>()
                val seenUrls = mutableSetOf<String>()

                probeOutcome.item?.let { first ->
                    collected.add(first)
                    if (!first.imageUrl.startsWith("file://")) {
                        seenUrls.add(first.imageUrl)
                    }
                }

                val semaphore = Semaphore(4)
                var attemptsRemaining = 14

                while (collected.size < PAGE_SIZE && attemptsRemaining > 0) {
                    coroutineContext.ensureActive()
                    val needed = (PAGE_SIZE - collected.size).coerceAtMost(attemptsRemaining)
                    attemptsRemaining -= needed

                    val batch = coroutineScope {
                        (0 until needed).map {
                            async {
                                semaphore.withPermit {
                                    try {
                                        when (val next = fetchSingleProbe(effectiveUrl, normalizedUrl)) {
                                            is ProbeOutcome.Single -> next.item
                                            is ProbeOutcome.Batch -> next.items.firstOrNull()
                                        }
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (_: Exception) {
                                        null
                                    }
                                }
                            }
                        }.awaitAll()
                    }

                    for (candidate in batch) {
                        if (candidate == null) continue
                        val isLocalFile = candidate.imageUrl.startsWith("file://")
                        if (isLocalFile || seenUrls.add(candidate.imageUrl)) {
                            collected.add(candidate)
                            if (collected.size >= PAGE_SIZE) break
                        }
                    }
                }

                if (collected.isEmpty()) {
                    throw IOException("未能从该 API 解析出有效的图片")
                }

                val enriched = enrichMissingDimensions(ensureUniqueIds(collected.take(PAGE_SIZE)))
                PageFetchResult(items = enriched, knownTotalPages = null)
            }
        }
    }

    private fun applyPagePlaceholder(url: String, page: Int): String {
        if (url.contains("{page}")) {
            return url.replace("{page}", page.toString())
        }
        val pageRegex = Regex("([?&])page=\\d*", RegexOption.IGNORE_CASE)
        if (pageRegex.containsMatchIn(url)) {
            return pageRegex.replace(url) { matchResult ->
                "${matchResult.groupValues[1]}page=$page"
            }
        }
        return url
    }

    private suspend fun fetchSingleProbe(requestUrl: String, sourceApi: String): ProbeOutcome {
        val request = Request.Builder()
            .url(requestUrl)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "image/*,application/json,text/plain,*/*")
            .build()

        httpClient.newCall(request).awaitResponse().use { response ->
            coroutineContext.ensureActive()
            if (!response.isSuccessful) {
                throw IOException("API 请求失败 (HTTP ${response.code})")
            }

            val body = response.body ?: throw IOException("API 返回空响应")
            val contentType = response.header("Content-Type").orEmpty().lowercase()
            val finalUrl = response.request.url.toString()
            val contentLength = body.contentLength().coerceAtLeast(0L)

            if (contentType.startsWith("image/")) {
                val format = mimeToFormat(contentType)
                    ?: contentType.substringAfter("image/").substringBefore(";").uppercase()
                return if (finalUrl != requestUrl && (finalUrl.startsWith("http://") || finalUrl.startsWith("https://"))) {
                    // Read only a small header prefix instead of downloading the full multi-MB image body.
                    val headerBytes = readUpToBytes(body.byteStream(), HEADER_PROBE_BYTES)
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    if (headerBytes.isNotEmpty()) {
                        runCatching {
                            BitmapFactory.decodeByteArray(headerBytes, 0, headerBytes.size, options)
                        }
                    }
                    val item = WallpaperItem(
                        id = UUID.randomUUID().toString(),
                        imageUrl = finalUrl,
                        width = options.outWidth.coerceAtLeast(0),
                        height = options.outHeight.coerceAtLeast(0),
                        format = mimeToFormat(options.outMimeType) ?: format,
                        fileSizeBytes = contentLength,
                        sourceApi = sourceApi
                    )
                    ProbeOutcome.Single(item)
                } else {
                    // Direct raw image bytes returned without redirect: cache locally so grid & detail match.
                    val bytes = body.bytes()
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    val resolvedFormat = mimeToFormat(options.outMimeType) ?: format.ifBlank { "JPG" }
                    val ext = formatToExtension(resolvedFormat)
                    val file = synchronized(cacheLock) {
                        trimStreamCacheIfNeededLocked()
                        val target = File(imageCacheFolder, "wp_${UUID.randomUUID()}.$ext")
                        target.writeBytes(bytes)
                        target
                    }
                    val item = WallpaperItem(
                        id = UUID.randomUUID().toString(),
                        imageUrl = Uri.fromFile(file).toString(),
                        width = options.outWidth.coerceAtLeast(0),
                        height = options.outHeight.coerceAtLeast(0),
                        format = resolvedFormat,
                        fileSizeBytes = bytes.size.toLong(),
                        sourceApi = sourceApi
                    )
                    ProbeOutcome.Single(item)
                }
            }

            val text = body.string().trim()
            if (text.isEmpty()) {
                throw IOException("API 返回内容为空")
            }

            if (text.startsWith("{") || text.startsWith("[")) {
                val parsed = try {
                    parseJsonPayload(text, sourceApi)
                } catch (e: JSONException) {
                    throw IOException("API 返回的 JSON 格式无法解析", e)
                }
                if (parsed.items.isEmpty()) {
                    throw IOException("JSON 中未找到图片链接")
                }
                return if (parsed.items.size == 1 && parsed.knownTotalPages == null) {
                    ProbeOutcome.Single(parsed.items.first())
                } else {
                    ProbeOutcome.Batch(parsed.items, parsed.knownTotalPages)
                }
            }

            val firstLine = text.lineSequence().firstOrNull()?.trim().orEmpty()
            if (isLikelyImageUrl(firstLine)) {
                val item = WallpaperItem(
                    id = UUID.randomUUID().toString(),
                    imageUrl = firstLine,
                    sourceApi = sourceApi
                )
                return ProbeOutcome.Single(item)
            }

            throw IOException("无法识别的 API 返回格式")
        }
    }

    private suspend fun enrichMissingDimensions(items: List<WallpaperItem>): List<WallpaperItem> =
        coroutineScope {
            val semaphore = Semaphore(4)
            items.map { item ->
                async {
                    if (item.width > 0 && item.height > 0 && item.fileSizeBytes > 0L) {
                        item
                    } else {
                        semaphore.withPermit {
                            resolveImageMeta(item)
                        }
                    }
                }
            }.awaitAll()
        }

    suspend fun resolveImageMeta(item: WallpaperItem): WallpaperItem {
        val targetUrl = item.displayUrl
        if (targetUrl.startsWith("file://")) {
            val path = Uri.parse(targetUrl).path ?: return item
            val file = File(path)
            if (!file.exists()) return item
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, options)
            return item.copy(
                width = if (options.outWidth > 0) options.outWidth else item.width,
                height = if (options.outHeight > 0) options.outHeight else item.height,
                format = mimeToFormat(options.outMimeType) ?: item.format,
                fileSizeBytes = file.length()
            )
        }

        return try {
            val request = Request.Builder()
                .url(targetUrl)
                .header("User-Agent", USER_AGENT)
                .header("Range", "bytes=0-${HEADER_PROBE_BYTES - 1}")
                .build()
            httpClient.newCall(request).awaitResponse().use { response ->
                coroutineContext.ensureActive()
                if (!response.isSuccessful) return@use item
                val body = response.body ?: return@use item
                val totalLength = parseTotalSizeFromContentRange(response.header("Content-Range"))
                    ?: if (response.code == 200) body.contentLength().coerceAtLeast(0L) else 0L
                val resolvedSize = if (totalLength > 0L) totalLength else item.fileSizeBytes
                val headerFormat = mimeToFormat(response.header("Content-Type")) ?: item.format
                val headerBytes = readUpToBytes(body.byteStream(), HEADER_PROBE_BYTES)
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                if (headerBytes.isNotEmpty()) {
                    runCatching {
                        BitmapFactory.decodeByteArray(headerBytes, 0, headerBytes.size, options)
                    }
                }
                item.copy(
                    width = if (options.outWidth > 0) options.outWidth else item.width,
                    height = if (options.outHeight > 0) options.outHeight else item.height,
                    format = mimeToFormat(options.outMimeType) ?: headerFormat,
                    fileSizeBytes = resolvedSize
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            item
        }
    }

    suspend fun downloadBytes(imageUrl: String): ByteArray = withContext(Dispatchers.IO) {
        if (imageUrl.startsWith("file://")) {
            val path = Uri.parse(imageUrl).path ?: throw IOException("无效的本地缓存路径")
            return@withContext File(path).readBytes()
        }
        val request = Request.Builder()
            .url(imageUrl)
            .header("User-Agent", USER_AGENT)
            .build()
        httpClient.newCall(request).awaitResponse().use { response ->
            coroutineContext.ensureActive()
            if (!response.isSuccessful) {
                throw IOException("图片下载失败 (HTTP ${response.code})")
            }
            response.body?.bytes() ?: throw IOException("图片内容为空")
        }
    }

    private fun parseJsonPayload(jsonText: String, sourceApi: String): JsonParseResult {
        val items = mutableListOf<WallpaperItem>()
        var totalPages: Int? = null

        if (jsonText.startsWith("[")) {
            val array = JSONArray(jsonText)
            extractFromArray(array, sourceApi, items)
        } else {
            val obj = JSONObject(jsonText)
            totalPages = extractIntOpt(obj, listOf("totalPages", "total_pages", "pages", "pageCount", "last_page"))
            extractFromObject(obj, sourceApi, items)
        }

        val distinct = ensureUniqueIds(items.distinctBy { it.imageUrl })
        return JsonParseResult(distinct, totalPages)
    }

    private fun ensureUniqueIds(items: List<WallpaperItem>): List<WallpaperItem> {
        val usedIds = mutableSetOf<String>()
        return items.map { item ->
            val candidate = item.id.ifBlank { UUID.randomUUID().toString() }
            if (usedIds.add(candidate)) {
                if (candidate == item.id) item else item.copy(id = candidate)
            } else {
                val uniqueId = "${candidate}_${item.imageUrl.hashCode().toUInt().toString(16)}"
                val finalId = if (usedIds.add(uniqueId)) uniqueId else UUID.randomUUID().toString()
                usedIds.add(finalId)
                item.copy(id = finalId)
            }
        }
    }

    private fun extractFromArray(array: JSONArray, sourceApi: String, out: MutableList<WallpaperItem>) {
        for (i in 0 until array.length()) {
            val element = array.opt(i) ?: continue
            when (element) {
                is String -> {
                    val trimmed = element.trim()
                    if (isLikelyImageUrl(trimmed)) {
                        out.add(WallpaperItem(id = UUID.randomUUID().toString(), imageUrl = trimmed, sourceApi = sourceApi))
                    }
                }
                is JSONObject -> extractFromObject(element, sourceApi, out)
                is JSONArray -> extractFromArray(element, sourceApi, out)
            }
        }
    }

    private fun extractFromObject(obj: JSONObject, sourceApi: String, out: MutableList<WallpaperItem>) {
        val startCount = out.size
        val arrayKeys = listOf("data", "list", "items", "results", "images", "wallpapers", "photos", "hits", "records")
        for (key in arrayKeys) {
            val arr = obj.optJSONArray(key)
            if (arr != null) {
                extractFromArray(arr, sourceApi, out)
            }
        }
        // If this object is a wrapper containing a list of items, avoid misinterpreting a wrapper "url" field as an image.
        if (out.size > startCount) {
            return
        }

        val directUrl = extractDirectImageUrl(obj)
        if (directUrl != null) {
            val w = extractIntOpt(obj, listOf("width", "w", "img_width", "imageWidth")) ?: 0
            val h = extractIntOpt(obj, listOf("height", "h", "img_height", "imageHeight")) ?: 0
            val size = obj.optLong("size", obj.optLong("fileSize", 0L)).coerceAtLeast(0L)
            val title = obj.optString("title").ifBlank { obj.optString("name") }
            out.add(
                WallpaperItem(
                    id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                    imageUrl = directUrl,
                    width = w,
                    height = h,
                    fileSizeBytes = size,
                    sourceApi = sourceApi,
                    title = title
                )
            )
            return
        }

        val nestedKeys = listOf("data", "urls", "src", "image", "result")
        for (key in nestedKeys) {
            val nestedObj = obj.optJSONObject(key)
            if (nestedObj != null) {
                extractFromObject(nestedObj, sourceApi, out)
            }
        }
    }

    private fun extractDirectImageUrl(obj: JSONObject): String? {
        val urlKeys = listOf(
            "imgurl", "imgUrl", "img", "url", "pic", "picurl", "picUrl",
            "image", "imageUrl", "image_url", "original", "raw", "full",
            "download_url", "src", "regular", "largeImageURL", "hdurl"
        )
        for (key in urlKeys) {
            val value = obj.opt(key)
            if (value is String) {
                val trimmed = value.trim()
                if (isLikelyImageUrl(trimmed)) return trimmed
            }
        }
        return null
    }

    private fun extractIntOpt(obj: JSONObject, keys: List<String>): Int? {
        for (key in keys) {
            if (obj.has(key)) {
                val value = obj.optInt(key, -1)
                if (value > 0) return value
            }
        }
        return null
    }

    private fun isLikelyImageUrl(value: String): Boolean {
        val parsed = value.toHttpUrlOrNull() ?: return false
        if (parsed.scheme != "http" && parsed.scheme != "https") return false
        val pathLower = parsed.encodedPath.lowercase()
        val blockedSuffixes = listOf(".html", ".htm", ".json", ".xml", ".js", ".css", ".txt")
        if (blockedSuffixes.any { pathLower.endsWith(it) }) return false
        return true
    }

    private fun parseTotalSizeFromContentRange(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val totalPart = header.substringAfter("/", missingDelimiterValue = "").trim()
        return totalPart.toLongOrNull()?.takeIf { it > 0L }
    }

    private fun readUpToBytes(input: InputStream, maxBytes: Int): ByteArray {
        val buffer = ByteArray(8192)
        val output = ByteArrayOutputStream()
        var total = 0
        while (total < maxBytes) {
            val remaining = maxBytes - total
            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
            if (read <= 0) break
            output.write(buffer, 0, read)
            total += read
        }
        return output.toByteArray()
    }

    private fun mimeToFormat(mime: String?): String? {
        val lower = mime?.lowercase()?.substringBefore(";")?.trim() ?: return null
        return when {
            lower.contains("jpeg") || lower.contains("jpg") -> "JPG"
            lower.contains("png") -> "PNG"
            lower.contains("webp") -> "WEBP"
            lower.contains("gif") -> "GIF"
            lower.contains("bmp") -> "BMP"
            lower.contains("heic") || lower.contains("heif") -> "HEIF"
            else -> null
        }
    }

    private fun formatToExtension(format: String): String {
        return when (format.uppercase()) {
            "PNG" -> "png"
            "WEBP" -> "webp"
            "GIF" -> "gif"
            "BMP" -> "bmp"
            "HEIF", "HEIC" -> "heif"
            else -> "jpg"
        }
    }

    fun inferFormatAndExtension(bytes: ByteArray, fallbackFormat: String): Pair<String, String> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeStream(ByteArrayInputStream(bytes), null, options)
        val format = mimeToFormat(options.outMimeType) ?: fallbackFormat.ifBlank { "JPG" }
        val mime = when (format.uppercase()) {
            "PNG" -> "image/png"
            "WEBP" -> "image/webp"
            "GIF" -> "image/gif"
            "BMP" -> "image/bmp"
            "HEIF", "HEIC" -> "image/heif"
            else -> "image/jpeg"
        }
        return mime to formatToExtension(format)
    }

    private fun trimStreamCacheIfNeededLocked() {
        val files = imageCacheFolder.listFiles() ?: return
        if (files.size > 120) {
            files.sortedBy { it.lastModified() }
                .take(files.size - 80)
                .forEach { file -> runCatching { file.delete() } }
        }
    }

    fun shutdown() {
        runCatching {
            httpClient.dispatcher.cancelAll()
            httpClient.connectionPool.evictAll()
        }
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation {
            runCatching { cancel() }
        }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isCancelled) return
                cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isCancelled) {
                    response.close()
                    return
                }
                cont.resume(response)
            }
        })
    }

    private sealed interface ProbeOutcome {
        data class Single(val item: WallpaperItem?) : ProbeOutcome
        data class Batch(val items: List<WallpaperItem>, val knownTotalPages: Int?) : ProbeOutcome
    }

    private data class JsonParseResult(
        val items: List<WallpaperItem>,
        val knownTotalPages: Int?
    )

    companion object {
        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) ShiguangWallpaper/1.1"
        private const val HEADER_PROBE_BYTES = 128 * 1024
    }
}
