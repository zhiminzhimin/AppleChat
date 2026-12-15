package com.example.applechat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * 媒体支持：上传（multipart）、图片加载缓存、语音播放。
 * 均走 trustAll 自签 HTTPS，与 ImClient 同源。
 */
object MediaHelper {
    private val gson = Gson()
    private val main = Handler(Looper.getMainLooper())

    /** 应用级 Context（AuthActivity 启动时注入），用于媒体磁盘缓存 */
    @Volatile private var appCtx: Context? = null
    fun initCtx(c: Context) { if (appCtx == null) appCtx = c.applicationContext }

    private val trustAll: SSLContext = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        }), SecureRandom())
    }

    private fun connect(url: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        if (conn is HttpsURLConnection) {
            conn.sslSocketFactory = trustAll.socketFactory
            conn.hostnameVerifier = HostnameVerifier { _, _ -> true }
        }
        conn.connectTimeout = 20000
        conn.readTimeout = 600000
        return conn
    }

    /** 大文件流式上传（最高 500MB，两端都不占内存），返回 Pair(相对路径, 文件名) 的 flow */
    suspend fun uploadLarge(ctx: Context, uri: Uri): kotlinx.coroutines.flow.Flow<Result<Pair<String, String>>> =
        kotlinx.coroutines.flow.flow {
            emit(withContext(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    // 文件名 / 大小
                    var display = ""
                    var size = -1L
                    try {
                        ctx.contentResolver.query(uri, arrayOf(
                            android.provider.OpenableColumns.DISPLAY_NAME,
                            android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                            if (c.moveToFirst()) {
                                display = c.getString(0) ?: ""
                                size = if (c.isNull(1)) -1L else c.getLong(1)
                            }
                        }
                    } catch (_: Exception) {}

                    val input0 = ctx.contentResolver.openInputStream(uri)
                        ?: return@withContext Result.failure(Exception("读取文件失败"))
                    var input: java.io.InputStream
                    var tmp: File? = null
                    // 关键：部分来源（微信/云盘）返回的 SIZE 不准甚至为 0，
                    // 照着它声明 Content-Length 会让服务端只截取一半 → 视频损坏打不开。
                    // 因此统一先落盘拿真实长度，再流式上传。
                    tmp = File(ctx.cacheDir, "upload_tmp_" + System.currentTimeMillis())
                    tmp.outputStream().use { input0.copyTo(it) }
                    var realSize = tmp.length()
                    input = tmp.inputStream()
                    if (display.isBlank()) display = "upload" + extOfMime(ctx, uri)
                    if (realSize > 500L * 1024 * 1024) {
                        input.close(); tmp.delete()
                        return@withContext Result.failure(Exception("文件超过 500MB 上限"))
                    }
                    if (realSize <= 0L) {
                        input.close(); tmp.delete()
                        return@withContext Result.failure(Exception("文件内容为空"))
                    }
                    // 视频先在本地压缩（服务器带宽只有 ~0.5Mbps，压缩后上传量可降到 1/5~1/10）
                    var uploadFile = tmp
                    val isVideo = extOfName(ctx, uri, display).let { it == ".mp4" || it == ".mov" || it == ".3gp" || it == ".m4v" || it == ".mkv" }
                    if (isVideo && realSize > 3L * 1024 * 1024) {
                        val cFile = File(ctx.cacheDir, "upload_cmp_" + System.currentTimeMillis() + ".mp4")
                        val ok = VideoCompressor.compress(tmp, cFile)
                        if (ok != null && ok.length() in 1024..(realSize)) {
                            uploadFile = ok
                            realSize = ok.length()
                        } else {
                            try { cFile.delete() } catch (e: Exception) {}
                        }
                    }
                    size = realSize
                    input = uploadFile.inputStream()

                    var ext = extOfName(ctx, uri, display)
                    if (uploadFile !== tmp) ext = ".mp4"   // 压缩产物统一是 mp4
                    val fname = (display.ifBlank { "file$ext" }).take(80)

                    val conn = connect(ImClient.BASE + "/api/upload_raw?ext=" +
                        java.net.URLEncoder.encode(ext, "UTF-8"))
                    conn.requestMethod = "POST"
                    conn.doOutput = true
                    conn.setFixedLengthStreamingMode(size)
                    if (ImClient.getToken().isNotEmpty()) conn.setRequestProperty("Authorization", "Bearer ${ImClient.getToken()}")
                    conn.setRequestProperty("Content-Type", "application/octet-stream")

                    var sent = 0L
                    conn.outputStream.use { os ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r < 0) break
                            os.write(buf, 0, r); sent += r
                        }
                        input.close()
                        os.flush()
                    }
                    // 写入字节数必须与声明一致，否则服务端存的是残缺文件
                    if (sent != size) {
                        tmp?.delete()
                        return@withContext Result.failure(Exception("上传中断（$sent/$size 字节），请重试"))
                    }

                    val http = conn.responseCode
                    val stream = if (http in 200..299) conn.inputStream else conn.errorStream
                    val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
                    conn.disconnect()
                    tmp?.delete()
                    if (uploadFile !== tmp) { try { uploadFile.delete() } catch (e: Exception) {} }
                    val root = try { gson.fromJson(text, JsonObject::class.java) } catch (e: Exception) { null }
                    when {
                        root == null -> Result.failure(Exception("上传失败 (HTTP $http)"))
                        !root.has("ok") || !root.get("ok").asBoolean ->
                            Result.failure(Exception(root.get("error")?.asString ?: "上传失败 (HTTP $http)"))
                        else -> {
                            val path = root.getAsJsonObject("data")?.get("url")?.asString ?: ""
                            Result.success(Pair(path, fname))
                        }
                    }
                } catch (e: Exception) {
                    Result.failure(e)
                }
            })
        }

    /** 上传文件，成功返回相对路径（/f/xxx） */
    suspend fun upload(ctx: Context, uri: Uri, mimeHint: String): Result<String> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return@withContext Result.failure(Exception("读取文件失败"))
                if (bytes.isEmpty()) return@withContext Result.failure(Exception("空文件"))
                if (bytes.size > 48 * 1024 * 1024) return@withContext Result.failure(Exception("文件超过 48MB 上限"))
                val mime = ctx.contentResolver.getType(uri) ?: mimeHint
                // mime 缺失或过于宽泛时按文件头嗅探（HEIC/相册图/GIF 常拿不到准确 mime）
                val sniff = sniffType(bytes)
                val ext = when {
                    sniff.isNotBlank() -> sniff
                    mime.contains("jpeg") || mime.contains("jpg") -> ".jpg"
                    mime.contains("png") -> ".png"
                    mime.contains("gif") -> ".gif"
                    mime.contains("webp") -> ".webp"
                    mime.contains("heic") || mime.contains("heif") -> ".heic"
                    mime.contains("mp4") || mime.contains("video") -> ".mp4"
                    mime.contains("aac") || mime.contains("audio") -> ".m4a"
                    else -> ".bin"
                }
                val realMime = when (ext) {
                    ".jpg" -> "image/jpeg"; ".png" -> "image/png"; ".gif" -> "image/gif"
                    ".webp" -> "image/webp"; ".heic" -> "image/heic"
                    ".mp4" -> "video/mp4"; ".m4a" -> "audio/mp4"
                    else -> if (mime.isBlank() || mime == "*/*") "application/octet-stream" else mime
                }
                val boundary = "AppleChat" + System.currentTimeMillis()
                val url = ImClient.BASE + "/api/upload"
                val conn = connect(url)
                conn.requestMethod = "POST"
                conn.doOutput = true
                if (ImClient.getToken().isNotEmpty()) conn.setRequestProperty("Authorization", "Bearer ${ImClient.getToken()}")
                conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                val os: OutputStream = conn.outputStream
                os.write(("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"media$ext\"\r\n" +
                    "Content-Type: $realMime\r\n\r\n").toByteArray(Charsets.UTF_8))
                os.write(bytes)
                os.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
                os.flush(); os.close()
                val http = conn.responseCode
                val stream = if (http in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
                conn.disconnect()
                val root = try { gson.fromJson(text, JsonObject::class.java) } catch (e: Exception) { null }
                when {
                    root == null -> Result.failure(Exception("上传失败 (HTTP $http)"))
                    !root.has("ok") || !root.get("ok").asBoolean ->
                        Result.failure(Exception(root.get("error")?.asString ?: "上传失败 (HTTP $http)"))
                    else -> Result.success(root.getAsJsonObject("data")?.get("url")?.asString ?: "")
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    // ---------- 图片加载（内存缓存 + 异步下载缩放） ----------

    /** 由 MIME 推断扩展名（文件名不可用时的兜底） */
    private fun extOfMime(ctx: Context, uri: Uri): String {
        val mime = try { ctx.contentResolver.getType(uri) } catch (e: Exception) { null } ?: ""
        return when {
            mime.contains("mp4") -> ".mp4"; mime.contains("quicktime") -> ".mov"
            mime.contains("3gp") -> ".3gp"; mime.contains("webm") -> ".webm"
            mime.contains("mkv") -> ".mkv"; mime.contains("avi") -> ".avi"
            mime.contains("mpeg") -> ".mpeg"; mime.contains("audio") -> ".m4a"
            mime.contains("png") -> ".png"; mime.contains("jpeg") || mime.contains("jpg") -> ".jpg"
            mime.contains("gif") -> ".gif"; mime.contains("webp") -> ".webp"
            mime.contains("heic") -> ".heic"; else -> ""
        }
    }

    /** 优先用真实文件名扩展名，其次按 MIME 推断，最后兜底 .bin */
    private fun extOfName(ctx: Context, uri: Uri, display: String): String {
        val fromName = display.substringAfterLast('.', "").let {
            if (it.length in 1..10 && it.all { ch -> ch.isLetterOrDigit() }) ".$it" else ""
        }
        if (fromName.isNotBlank()) return fromName
        val fromMime = extOfMime(ctx, uri)
        return if (fromMime.isNotBlank()) fromMime else ".bin"
    }

    /** 图片上传优化：长边超过 1920 自动压缩为 JPEG（省流量、加快上传、降低失败率） */
    suspend fun uploadImageAuto(ctx: Context, uri: Uri): Result<String> {
        val maxSide = 1920
        return try {
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return Result.failure(Exception("读取图片失败"))
            if (bytes.isEmpty()) return Result.failure(Exception("空文件"))
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            val w = opts.outWidth; val h = opts.outHeight
            val needCompress = (w > maxSide || h > maxSide) && bytes.size > 600 * 1024
            if (!needCompress) {
                // 已经够小：原样上传（避免二次画质损失）
                upload(ctx, uri, "image/*")
            } else {
                var sample = 1
                while (w / sample > maxSide * 2 || h / sample > maxSide * 2) sample *= 2
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = sample })
                    ?: return upload(ctx, uri, "image/*")
                val scale = minOf(maxSide.toFloat() / bmp.width, maxSide.toFloat() / bmp.height, 1f)
                val tw = (bmp.width * scale).toInt().coerceAtLeast(1)
                val th = (bmp.height * scale).toInt().coerceAtLeast(1)
                val out = Bitmap.createScaledBitmap(bmp, tw, th, true)
                val bos = java.io.ByteArrayOutputStream()
                out.compress(Bitmap.CompressFormat.JPEG, 88, bos)
                val small = bos.toByteArray()
                uploadBytes(ctx, small, ".jpg", "image/jpeg")
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** 上传裁剪后的头像 Bitmap（PNG，保留透明区域）。用于头像裁剪后上传。 */
    suspend fun uploadBitmap(ctx: Context, bmp: Bitmap): Result<String> {
        val bos = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
        return uploadBytes(ctx, bos.toByteArray(), ".png", "image/png")
    }

    /** 编辑后的图片按 JPEG 上传（质量 92，体积更小） */
    suspend fun uploadJpegBitmap(ctx: Context, bmp: Bitmap, quality: Int = 92): Result<String> {
        val bos = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, bos)
        return uploadBytes(ctx, bos.toByteArray(), ".jpg", "image/jpeg")
    }

    /** 直接以字节上传（multipart），用于压缩后的图片 */
    private suspend fun uploadBytes(ctx: Context, bytes: ByteArray, ext: String, mime: String): Result<String> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                if (bytes.isEmpty()) return@withContext Result.failure(Exception("空文件"))
                val boundary = "AppleChat" + System.currentTimeMillis()
                val conn = connect(ImClient.BASE + "/api/upload")
                conn.requestMethod = "POST"
                conn.doOutput = true
                if (ImClient.getToken().isNotEmpty()) conn.setRequestProperty("Authorization", "Bearer ${ImClient.getToken()}")
                conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                val os: OutputStream = conn.outputStream
                os.write(("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"image$ext\"\r\n" +
                    "Content-Type: $mime\r\n\r\n").toByteArray(Charsets.UTF_8))
                os.write(bytes)
                os.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
                os.flush(); os.close()
                val http = conn.responseCode
                val stream = if (http in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
                conn.disconnect()
                val root = try { gson.fromJson(text, JsonObject::class.java) } catch (e: Exception) { null }
                when {
                    root == null -> Result.failure(Exception("上传失败 (HTTP $http)"))
                    !root.has("ok") || !root.get("ok").asBoolean ->
                        Result.failure(Exception(root.get("error")?.asString ?: "上传失败 (HTTP $http)"))
                    else -> Result.success(root.getAsJsonObject("data")?.get("url")?.asString ?: "")
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /** E2EE：从 Uri 读取明文字节并加密上传（JPEG 图片/视频/文件通用）。 */
    suspend fun e2eUploadUri(ctx: Context, uri: Uri): Result<Pair<String, String>> {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: return Result.failure(Exception("读取文件失败"))
        if (bytes.isEmpty()) return Result.failure(Exception("空文件"))
        return uploadEncryptedBytes(ctx, bytes)
    }

    /** E2EE：把 Bitmap 编码为 JPEG 后加密上传。 */
    suspend fun e2eUploadBitmap(ctx: Context, bmp: Bitmap, quality: Int = 92): Result<Pair<String, String>> {
        val bos = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, bos)
        return uploadEncryptedBytes(ctx, bos.toByteArray())
    }

    /**
     * E2EE 加密上传：用一次性 AES-GCM 密钥加密字节后以 .bin 上传（服务端不生成明文缩略图）。
     * 返回 Pair(密文path, 一次性密钥Base64)。密钥由调用方放进 E2EE 载荷。
     */
    suspend fun uploadEncryptedBytes(ctx: Context, plain: ByteArray): Result<Pair<String, String>> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                if (plain.isEmpty()) return@withContext Result.failure(Exception("空文件"))
                val key = E2eeMedia.newKey()
                val cipher = E2eeMedia.encrypt(key, plain)
                    ?: return@withContext Result.failure(Exception("媒体加密失败"))
                val boundary = "AppleChat" + System.currentTimeMillis()
                val conn = connect(ImClient.BASE + "/api/upload")
                conn.requestMethod = "POST"
                conn.doOutput = true
                if (ImClient.getToken().isNotEmpty()) conn.setRequestProperty("Authorization", "Bearer ${ImClient.getToken()}")
                conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                val os: OutputStream = conn.outputStream
                os.write(("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"m.bin\"\r\n" +
                    "Content-Type: application/octet-stream\r\n\r\n").toByteArray(Charsets.UTF_8))
                os.write(cipher)
                os.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
                os.flush(); os.close()
                val http = conn.responseCode
                val stream = if (http in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
                conn.disconnect()
                val root = try { gson.fromJson(text, JsonObject::class.java) } catch (e: Exception) { null }
                when {
                    root == null -> Result.failure(Exception("上传失败 (HTTP $http)"))
                    !root.has("ok") || !root.get("ok").asBoolean ->
                        Result.failure(Exception(root.get("error")?.asString ?: "上传失败 (HTTP $http)"))
                    else -> Result.success(Pair(root.getAsJsonObject("data")?.get("url")?.asString ?: "", key))
                }
            } catch (e: Exception) { Result.failure(e) }
        }

    /** 保存图片到手机相册 */
    fun saveImageToGallery(ctx: Context, path: String, onDone: (Boolean, String?) -> Unit) {
        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                // 优先保存原图；取不到就保存已缓存的缩略图
                val src = try {
                    val conn = connect(ImClient.BASE + path)
                    val code = conn.responseCode
                    if (code in 200..299) {
                        var b = conn.inputStream.use { it.readBytes() }
                        conn.disconnect()
                        b = E2eeMedia.maybeDecrypt(path, b)
                        val f = File(cacheFile(ctx, path).absolutePath + ".save")
                        f.writeBytes(b); f
                    } else { conn.disconnect(); null }
                } catch (e: Exception) { null }
                val file = src ?: cacheFile(ctx, path).takeIf { it.exists() && it.length() > 0 }
                if (file == null) {
                    main.post { onDone(false, "图片还没缓存好，请稍后再试") }
                    return@launch
                }
                val name = "IMG_${System.currentTimeMillis()}.jpg"
                val ok = if (android.os.Build.VERSION.SDK_INT >= 29) {
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                        put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AppleChat")
                        put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val resolver = ctx.contentResolver
                    val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    if (uri == null) false else {
                        resolver.openOutputStream(uri)?.use { out ->
                            file.inputStream().use { it.copyTo(out) }
                        } ?: false
                        values.clear()
                        values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                        true
                    }
                } else {
                    @Suppress("DEPRECATION")
                    val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES)
                    val dirF = File(dir, "AppleChat")
                    dirF.mkdirs()
                    val dest = File(dirF, name)
                    file.inputStream().use { ins -> dest.outputStream().use { outs -> ins.copyTo(outs) } }
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                        put(android.provider.MediaStore.Images.Media.DATA, dest.absolutePath)
                    }
                    ctx.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    true
                }
                main.post { onDone(ok, if (ok) "已保存到相册 Pictures/AppleChat" else "保存失败，请检查存储权限") }
            } catch (e: Exception) {
                main.post { onDone(false, "保存失败：${e.message}") }
            }
        }
    }

    /** 点开看大图（全屏 + 可缩放） */
    fun showLargeImage(ctx: Context, path: String) {
        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
            val frame = android.widget.FrameLayout(ctx).apply {
                setBackgroundColor(android.graphics.Color.BLACK)
                setPadding(8, 8, 8, 8)
            }
            val iv = android.widget.ImageView(ctx).apply {
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(android.graphics.Color.BLACK)
            }
            frame.addView(iv, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
            val tip = android.widget.TextView(ctx).apply {
                text = "加载中…"
                setTextColor(-0x1)
                textSize = 13f
                setPadding(0, 24, 0, 0)
            }
            frame.addView(tip, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.WRAP_CONTENT))

            // 普通 Dialog（不用 AlertDialog 标题栏，避免全屏时标题与内容错位堆叠）
            val dlg = android.app.Dialog(ctx)
            dlg.setContentView(frame)
            dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
            dlg.setOnDismissListener { try { iv.setImageDrawable(null) } catch (e: Exception) {} }
            dlg.show()
            dlg.window?.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT)
            val save = android.widget.TextView(ctx).apply {
                text = "💾 保存到相册"
                setTextColor(-0x1)
                textSize = 15f
                gravity = android.view.Gravity.CENTER
                setPadding(0, 20, 0, 34)
                setOnClickListener {
                    saveImageToGallery(ctx, path) { ok, msg ->
                        android.widget.Toast.makeText(ctx, msg ?: (if (ok) "已保存" else "保存失败"),
                            android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
            frame.addView(save, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, android.view.Gravity.BOTTOM))
            val close = android.widget.TextView(ctx).apply {
                text = "✕ 关闭"
                setTextColor(-0x1)
                textSize = 15f
                gravity = android.view.Gravity.CENTER
                setPadding(0, 20, 0, 34)
                setOnClickListener { dlg.dismiss() }
            }
            frame.addView(close, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, android.view.Gravity.BOTTOM))
            loadBitmap(path, 1600) { bmp ->
                if (bmp != null) {
                    iv.setImageBitmap(bmp)
                    tip.text = "双指可放大"
                    // 双指缩放
                    iv.setOnTouchListener { v, ev ->
                        when (ev.actionMasked) {
                            android.view.MotionEvent.ACTION_DOWN -> {}
                            else -> {
                                val scale = 1f + (ev.pointerCount - 1) * 0.15f
                                v.scaleX = scale.coerceAtMost(4f)
                                v.scaleY = scale.coerceAtMost(4f)
                            }
                        }
                        true
                    }
                } else tip.text = "图片加载失败"
            }
        }
    }

    /** 智能上传：≤48MB 走 multipart，更大走 500MB 流式通道（不再限制图片/视频大小） */
    suspend fun uploadAuto(ctx: Context, uri: Uri, mimeHint: String): Result<String> {
        val size = try {
            ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
            } ?: -1L
        } catch (e: Exception) { -1L }
        // 12MB 以下走 multipart（小文件快）；更大的一律走流式通道，
        // 避免 readBytes 一次性把大视频读进内存导致 OOM 上传失败
        // 视频超过 3MB 也走流式通道（那里会先本地压缩，体积大减）
        val isVideo = mimeHint.startsWith("video")
        val threshold = if (isVideo) 3L * 1024 * 1024 else 12L * 1024 * 1024
        return if (size in 1..threshold) {
            upload(ctx, uri, mimeHint)
        } else {
            uploadLarge(ctx, uri).first().map { (path, _) -> path }
        }
    }
    private val imgCache = ConcurrentHashMap<String, Bitmap>()
    /** 服务端没有缩略图的视频（避免每次都去请求 404） */
    private val noThumb = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** 异步加载图片，回调在主线程。path 为 /f/xxx */
    /** 按文件头嗅探类型（GIF/JPG/PNG/WEBP/MP4），返回扩展名；未知返回空串 */
    fun sniffType(b: ByteArray): String = when {
        b.size > 6 && b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte() -> ".gif"
        b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> ".jpg"
        b.size > 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte() -> ".png"
        b.size > 12 && b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte() && b[8] == 'W'.code.toByte() -> ".webp"
        b.size > 12 && b[4] == 'f'.code.toByte() && b[5] == 't'.code.toByte() && b[6] == 'y'.code.toByte() && b[7] == 'p'.code.toByte() -> ".mp4"
        else -> ""
    }

    fun isGif(path: String) = path.substringBefore('?').lowercase().endsWith(".gif")

    /** GIF 动图加载：返回可播放的 GifDrawable（供消息气泡动图显示，带磁盘缓存） */
    fun loadGif(path: String, onDone: (android.graphics.drawable.Drawable?) -> Unit) {
        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ctx = appCtx
            val d = try {
                val bytes = if (ctx != null) {
                    val f = cacheFile(ctx, path)
                    if (f.exists() && f.length() > 0L) {
                        f.readBytes()
                    } else {
                        val conn = connect(ImClient.BASE + path)
                        var b = conn.inputStream.use { it.readBytes() }
                        conn.disconnect()
                        b = E2eeMedia.maybeDecrypt(path, b)
                        try { f.parentFile?.mkdirs(); f.writeBytes(b) } catch (_: Exception) {}
                        b
                    }
                } else {
                    val conn = connect(ImClient.BASE + path)
                    val b = conn.inputStream.use { it.readBytes() }
                    conn.disconnect()
                    E2eeMedia.maybeDecrypt(path, b)
                }
                GifDrawable(bytes)
            } catch (e: Exception) { null }
            main.post { onDone(d) }
        }
    }

    /** GIF 播放 Drawable（Movie 逐帧渲染） */
    class GifDrawable(private val bytes: ByteArray) : android.graphics.drawable.Drawable(), Runnable {
        private val movie = android.graphics.Movie.decodeByteArray(bytes, 0, bytes.size)
        private val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        private val start = android.os.SystemClock.uptimeMillis()
        override fun draw(canvas: android.graphics.Canvas) {
            val m = movie ?: return
            val dur = m.duration().coerceAtLeast(10)
            val t = ((android.os.SystemClock.uptimeMillis() - start) % dur).toInt()
            m.setTime(t)
            val scale = minOf(
                bounds.width().toFloat() / m.width().coerceAtLeast(1),
                bounds.height().toFloat() / m.height().coerceAtLeast(1)
            ).takeIf { it > 0 } ?: 1f
            canvas.save()
            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            canvas.scale(scale, scale)
            m.draw(canvas, 0f, 0f, paint)
            canvas.restore()
            invalidateSelf()
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(cf: android.graphics.ColorFilter?) { paint.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
        override fun getIntrinsicWidth(): Int = movie?.width() ?: -1
        override fun getIntrinsicHeight(): Int = movie?.height() ?: -1
        override fun run() { invalidateSelf() }
    }

    /** 是否是图片路径（用于决定是否取服务端小图） */
    private fun isImagePath(path: String): Boolean {
        val e = path.substringAfterLast('.', "").lowercase()
        return e == "jpg" || e == "jpeg" || e == "png" || e == "webp" || e == "bmp" || e == "gif" || e == "heic"
    }

    /** 缩略图缓存文件（解码后的小图，进程重启也能秒开） */
    private fun thumbFile(ctx: Context, path: String): File =
        File(cacheFile(ctx, path).absolutePath + ".thumb.jpg")

    fun loadBitmap(path: String, wantW: Int, onDone: (Bitmap?) -> Unit) {
        imgCache[path]?.let { onDone(it); return }
        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ctx = appCtx
            var bmp: Bitmap? = null
            // 1) 先用磁盘上的缩略图（宽度够大就直接用，避免解码 4K 原图）
            if (ctx != null) {
                try {
                    val tf = thumbFile(ctx, path)
                    if (tf.exists() && tf.length() > 0L) {
                        val t = BitmapFactory.decodeFile(tf.absolutePath)
                        if (t != null && t.width >= wantW) bmp = t
                    }
                } catch (_: Exception) {}
            }
            if (bmp == null && ctx != null && wantW <= 900 && isImagePath(path)) {
                // 服务端已生成小图（.thumb.jpg）：只下小图，流量省 90%
                try {
                    val tUrl = path.substringBeforeLast('.', path) + ".thumb.jpg"
                    val conn = connect(ImClient.BASE + tUrl)
                    val code = conn.responseCode
                    if (code in 200..299) {
                        val bb = conn.inputStream.use { it.readBytes() }
                        conn.disconnect()
                        val t = BitmapFactory.decodeByteArray(bb, 0, bb.size)
                        if (t != null) {
                            bmp = t
                            // 存本地缩略缓存，二次秒开
                            try {
                                val tf = thumbFile(ctx, path)
                                tf.parentFile?.mkdirs()
                                val out = java.io.ByteArrayOutputStream()
                                t.compress(Bitmap.CompressFormat.JPEG, 85, out)
                                tf.writeBytes(out.toByteArray())
                            } catch (_: Exception) {}
                        }
                    } else conn.disconnect()
                } catch (_: Exception) {}
            }
            if (bmp == null) {
                bmp = try {
                    // 磁盘缓存：原图字节落盘，重启后免下载，二次显示秒开
                    val bytes = ctx?.let { c ->
                        val f = cacheFile(c, path)
                        if (f.exists() && f.length() > 0L) {
                            f.readBytes()
                        } else {
                            val conn = connect(ImClient.BASE + path)
                            var b = conn.inputStream.use { it.readBytes() }
                            conn.disconnect()
                            b = E2eeMedia.maybeDecrypt(path, b)   // E2EE：缓存里落明文，二次秒开
                            try { f.parentFile?.mkdirs(); f.writeBytes(b) } catch (_: Exception) {}
                            b
                        }
                    } ?: run {
                        val conn = connect(ImClient.BASE + path)
                        var b = conn.inputStream.use { it.readBytes() }
                        conn.disconnect()
                        E2eeMedia.maybeDecrypt(path, b)
                    }
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    var sample = 1
                    while (opts.outWidth / sample > wantW * 2) sample *= 2
                    val bm = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = sample })
                    // 存一份缩略图，下次直接读小图（大幅提升二次进入速度）
                    if (bm != null && ctx != null) {
                        try {
                            val tf = thumbFile(ctx, path)
                            tf.parentFile?.mkdirs()
                            val out = java.io.ByteArrayOutputStream()
                            bm.compress(Bitmap.CompressFormat.JPEG, 85, out)
                            tf.writeBytes(out.toByteArray())
                        } catch (_: Exception) {}
                    }
                    bm
                } catch (e: Exception) { null }
            }
            if (bmp != null) imgCache[path] = bmp
            main.post { onDone(bmp) }
        }
    }

    /** 视频缩略图：优先用服务端生成的首帧小图（秒开、不耗流量），没有则回退本地抽帧 */
    fun loadVideoThumb(ctx: Context, path: String, onDone: (Bitmap?) -> Unit) {
        imgCache[path]?.let { onDone(it); return }
        // 服务端已抽好的首帧缩略图：xxx.mp4 -> xxx.thumb.jpg
        val thumbUrl = path.substringBeforeLast('.', path) + ".thumb.jpg"
        // 已知服务端没有缩略图的视频，直接走本地抽帧，不再反复 404
        if (noThumb.contains(path)) { loadVideoThumbLocal(ctx, path, onDone); return }
        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val cached = try {
                val conn = connect(ImClient.BASE + thumbUrl)
                val code = conn.responseCode
                if (code in 200..299) {
                    val b = conn.inputStream.use { it.readBytes() }
                    conn.disconnect()
                    BitmapFactory.decodeByteArray(b, 0, b.size)
                } else { conn.disconnect(); noThumb.add(path); null }
            } catch (e: Exception) { noThumb.add(path); null }
            if (cached != null) {
                imgCache[path] = cached
                main.post { onDone(cached) }
                return@launch
            }
            loadVideoThumbLocal(ctx, path, onDone)
        }
    }

    /** 回退方案：下载视频到缓存后本地抽帧 */
    private fun loadVideoThumbLocal(ctx: Context, path: String, onDone: (Bitmap?) -> Unit) {
        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            var bmp: Bitmap? = null
            try {
                val f = cacheFile(ctx, path)
                if (!f.exists() || f.length() == 0L) {
                    val conn = connect(ImClient.BASE + path)
                    var b = conn.inputStream.use { it.readBytes() }
                    conn.disconnect()
                    b = E2eeMedia.maybeDecrypt(path, b)
                    f.parentFile?.mkdirs()
                    f.writeBytes(b)
                }
                if (f.length() > 0L) {
                    val r = android.media.MediaMetadataRetriever()
                    r.setDataSource(f.absolutePath)
                    bmp = r.getFrameAtTime(1_000_000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    r.release()
                }
            } catch (_: Exception) {}
            if (bmp != null) imgCache[path] = bmp
            main.post { onDone(bmp) }
        }
    }

    // ---------- 媒体下载到缓存（视频 / 语音用本地文件播放） ----------
    private fun cacheFile(ctx: Context, path: String): File {
        val md5 = MessageDigest.getInstance("MD5").digest(path.toByteArray())
            .joinToString("") { "%02x".format(it) }
        val ext = path.substringAfterLast(".", ".bin")
        val dir = File(ctx.cacheDir, "media").apply { mkdirs() }
        return File(dir, "$md5$ext")
    }

    suspend fun download(ctx: Context, path: String, onProgress: ((Long, Long) -> Unit)? = null): Result<File> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val f = cacheFile(ctx, path)
                // E2EE 媒体：缓存里存的是解密后的明文，长度与远端密文不同，跳过长度校验
                val e2eeKey = E2eeMedia.keyFor(path)
                // 先取远端长度用于完整性校验（服务器中断的残留缓存文件会导致"解析安装包出现问题"）
                val probe = connect(ImClient.BASE + path)
                val expected = probe.contentLengthLong
                probe.disconnect()
                val cacheOk = f.exists() && f.length() > 0L &&
                    (e2eeKey != null || expected <= 0L || f.length() == expected)
                if (cacheOk) onProgress?.invoke(f.length(), f.length())
                if (!cacheOk) {
                    // 大文件断点续传：中断自动续传重试，最多 6 次
                    val tmp = java.io.File(f.absolutePath + ".part")
                    var total = -1L
                    var attempt = 0
                    var done = false
                    while (!done && attempt < 6) {
                        attempt++
                        val have = if (tmp.exists()) tmp.length() else 0L
                        val conn = connect(ImClient.BASE + path)
                        try {
                            if (have > 0) conn.setRequestProperty("Range", "bytes=$have-")
                            val code = conn.responseCode
                            if (code == 206) {
                                val cr = conn.getHeaderField("Content-Range")   // "bytes start-end/total"
                                total = cr?.substringAfter('/')?.toLongOrNull() ?: -1L
                            } else {
                                // 服务端不支持续传或从头开始：重置
                                if (have > 0) { tmp.delete() }
                                total = conn.contentLengthLong
                            }
                            val append = code == 206 && tmp.exists() && tmp.length() > 0
                            var got = if (append) tmp.length() else 0L
                            conn.inputStream.use { input ->
                                java.io.FileOutputStream(tmp, append).use { out ->
                                    val buf = ByteArray(256 * 1024)
                                    var lastTick = 0L
                                    while (true) {
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        out.write(buf, 0, n); got += n
                                        val now = System.currentTimeMillis()
                                        if (now - lastTick > 200) {
                                            lastTick = now
                                            onProgress?.invoke(got, if (total > 0) total else got)
                                        }
                                    }
                                    out.flush()
                                }
                            }
                            if (total > 0 && got >= total) done = true
                            else if (total <= 0 && got > 0) done = true   // 无长度信息：读完即算完成
                        } catch (e: Exception) {
                            // 中断：保留 .part 下次续传
                        } finally {
                            conn.disconnect()
                        }
                    }
                    if (!done) throw Exception("下载未完成（$attempt 次重试后仍中断），请检查网络")
                    // E2EE：下载的是密文，解密后落缓存明文文件
                    val ek = E2eeMedia.keyFor(path)
                    if (ek != null) {
                        val cipher = tmp.readBytes()
                        val plain = E2eeMedia.decrypt(ek, cipher)
                            ?: throw Exception("媒体解密失败（密钥不匹配或数据损坏）")
                        f.parentFile?.mkdirs()
                        f.writeBytes(plain)
                        tmp.delete()
                    } else {
                        onProgress?.invoke(tmp.length(), if (total > 0) total else tmp.length())
                        if (!tmp.renameTo(f)) {
                            tmp.copyTo(f, overwrite = true); tmp.delete()
                        }
                    }
                }
                Result.success(f)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /** 页内视频播放：下载后弹窗 VideoView 播放（不跳外部播放器） */
    /** 选择媒体后的预览弹窗：图片直接看大图，视频显示首帧并可播放 */
    fun showPreview(ctx: Context, path: String, isVideo: Boolean, onConfirm: (() -> Unit)? = null) {
        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
            val box = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER
                setPadding(32, 24, 32, 8)
            }
            if (isVideo) {
                val iv = android.widget.ImageView(ctx).apply {
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    setBackgroundColor(android.graphics.Color.BLACK)
                }
                box.addView(iv, android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 320)))
                val tip = android.widget.TextView(ctx).apply {
                    text = "正在生成预览…"
                    gravity = android.view.Gravity.CENTER
                    textSize = 13f
                    setPadding(0, 12, 0, 0)
                }
                box.addView(tip)
                loadVideoThumb(ctx, path) { bmp ->
                    iv.setImageBitmap(bmp)
                    tip.text = if (bmp != null) "确认无误后可点击「使用」发送" else "无法生成视频预览"
                }
                val dlg = android.app.AlertDialog.Builder(ctx)
                    .setTitle("🎬 视频预览")
                    .setView(box)
                    .setNegativeButton("取消", null)
                    .setPositiveButton("使用") { _, _ -> onConfirm?.invoke() }
                    .create()
                dlg.setOnDismissListener { }
                dlg.show()
                iv.setOnClickListener { playInPage(ctx, path) }
            } else {
                val iv = android.widget.ImageView(ctx).apply {
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                }
                box.addView(iv, android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 380)))
                val tip = android.widget.TextView(ctx).apply {
                    text = "加载中…"
                    gravity = android.view.Gravity.CENTER
                    textSize = 13f
                    setPadding(0, 12, 0, 0)
                }
                box.addView(tip)
                loadBitmap(path, 1080) { bmp ->
                    if (bmp != null) {
                        iv.setImageBitmap(bmp)
                        tip.text = "确认无误后可点击「使用」发送"
                    } else {
                        tip.text = "图片预览加载失败"
                    }
                }
                android.app.AlertDialog.Builder(ctx)
                    .setTitle("🖼️ 图片预览")
                    .setView(box)
                    .setNegativeButton("取消", null)
                    .setPositiveButton("使用") { _, _ -> onConfirm?.invoke() }
                    .show()
            }
        }
    }

    private fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    /** 视频播放：弹窗内 VideoView（固定尺寸）+ 下载进度 + prepared 后播放 */
    fun playInPage(ctx: Context, path: String) {
        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
            val box = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setBackgroundColor(android.graphics.Color.BLACK)
            }
            val vv = android.widget.VideoView(ctx)
            box.addView(vv, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 240)))
            val tip = android.widget.TextView(ctx).apply {
                text = "正在加载视频…"
                setTextColor(-0x1)
                textSize = 13f
                gravity = android.view.Gravity.CENTER
                setPadding(0, 14, 0, 14)
            }
            box.addView(tip)

            val controller = android.widget.MediaController(ctx)
            controller.setAnchorView(vv)
            vv.setMediaController(controller)

            val dlg = android.app.AlertDialog.Builder(ctx)
                .setTitle("🎬 视频播放")
                .setView(box)
                .setNegativeButton("关闭", null)
                .create()
            dlg.setOnDismissListener { try { vv.stopPlayback() } catch (e: Exception) {} }
            dlg.show()
            // 固定弹窗宽度，避免 VideoView 测量为 0 高度导致黑屏
            dlg.window?.setLayout(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                ctx.resources.displayMetrics.heightPixels * 3 / 5)

            // 先问服务端：这个视频有没有压缩版（服务器带宽只有 0.5Mbps，压缩版能快 10 倍）
            kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                var ready = false
                var compressedSize = 0L
                var totalSize = 0L
                try {
                    val conn = connect(ImClient.BASE + "/api/video_info?path=" + java.net.URLEncoder.encode(path, "UTF-8"))
                    val txt = conn.inputStream.bufferedReader().use { it.readText() }
                    conn.disconnect()
                    val root = gson.fromJson(txt, JsonObject::class.java)
                    val d = root?.getAsJsonObject("data")
                    if (d != null) {
                        ready = d.get("ready")?.asBoolean ?: false
                        compressedSize = d.get("compressed_size")?.asLong ?: 0L
                        totalSize = d.get("size")?.asLong ?: 0L
                    }
                } catch (e: Exception) {}
                // 压缩版还没好：提示并轮询等待（最多 3 分钟）
                if (!ready && totalSize > 0) {
                    kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                        tip.text = "视频正在压缩优化中…（原文件 ${totalSize / 1024 / 1024}MB，稍等片刻）"
                    }
                    var waited = 0
                    while (!ready && waited < 180) {
                        Thread.sleep(3000); waited += 3
                        try {
                            val conn = connect(ImClient.BASE + "/api/video_info?path=" + java.net.URLEncoder.encode(path, "UTF-8"))
                            val txt = conn.inputStream.bufferedReader().use { it.readText() }
                            conn.disconnect()
                            val root = gson.fromJson(txt, JsonObject::class.java)
                            val d = root?.getAsJsonObject("data")
                            if (d != null) {
                                ready = d.get("ready")?.asBoolean ?: false
                                compressedSize = d.get("compressed_size")?.asLong ?: 0L
                            }
                        } catch (e: Exception) {}
                    }
                    if (ready) {
                        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                            tip.text = "压缩版就绪（${compressedSize / 1024 / 1024}MB），开始加载…"
                        }
                    }
                }
                // 下载完成后播放
                val r = download(ctx, path) { got, total ->
                    kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                        val mb = if (total > 0) (got * 100 / total) else 0
                        val big = total > 30L * 1024 * 1024
                        tip.text = if (big) "大视频下载中… $mb%（${got / 1024 / 1024}MB / ${total / 1024 / 1024}MB），请保持网络畅通"
                                   else "正在加载视频… $mb% (${(got / 1024)}KB)"
                    }
                }
                kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    r.fold(
                        onSuccess = { f ->
                            tip.text = "加载完成，点按画面可播放"
                            vv.setOnPreparedListener { mp ->
                                mp.isLooping = false
                                vv.start()
                            }
                            vv.setOnErrorListener { _, what, extra ->
                                tip.text = "无法播放该视频（编码可能不支持：$what/$extra）"
                                true
                            }
                            vv.setVideoPath(f.absolutePath)
                            vv.requestFocus()
                        },
                        onFailure = { e ->
                            tip.text = "加载失败：${e.message}"
                            try { cacheFile(ctx, path).delete() } catch (ex: Exception) {}
                            android.widget.Toast.makeText(ctx, "视频加载失败：${e.message}", android.widget.Toast.LENGTH_LONG).show()
                        }
                    )
                }
            }
        }
    }

    // ---------- 语音播放 ----------
    private var player: MediaPlayer? = null
    private var playingPath = ""

    /** 播放 / 停止语音，onState(isPlaying, path) 回调主线程 */
    fun toggleVoice(ctx: Context, path: String, onState: (Boolean, String) -> Unit) {
        if (playingPath == path && player != null) {
            stopVoice()
            onState(false, path)
            return
        }
        stopVoice()
        playingPath = path
        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val r = download(ctx, path)
            main.post {
                if (r.isFailure) { playingPath = ""; onState(false, path); return@post }
                try {
                    val p = MediaPlayer()
                    p.setDataSource(r.getOrNull()!!.absolutePath)
                    p.setOnCompletionListener {
                        it.release(); player = null; playingPath = ""
                        onState(false, path)
                    }
                    p.prepare()
                    p.start()
                    player = p
                    onState(true, path)
                } catch (e: Exception) {
                    playingPath = ""
                    onState(false, path)
                }
            }
        }
    }

    fun stopVoice() {
        try { player?.release() } catch (_: Exception) {}
        player = null
        playingPath = ""
    }
}
