package com.mynote.app.data.export

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import com.mynote.app.util.FileNameSanitizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** 导出文件命名、SAF 保存、FileProvider 分享与缓存清理。 */
class ImageExportManager(private val context: Context) {

    private val exportsDir: File
        get() = File(context.cacheDir, "exports")

    /** 去掉文件名非法字符并截断；空标题回退「笔记」。清洗规则与 txt 导出共用 `FileNameSanitizer`，仅上限不同。 */
    fun sanitizeName(title: String): String =
        FileNameSanitizer.sanitize(title, fallback = "笔记", maxLength = BASE_NAME_MAX_LENGTH)

    /** 文件名基名：`标题-yyyyMMdd`。 */
    fun baseName(title: String, timestamp: Long = System.currentTimeMillis()): String =
        "${sanitizeName(title)}-${dateStamp(timestamp)}"

    /** 批量导出的基名：两位序号 + 标题 + 日期，序号保证同名笔记/同名标题不覆盖。 */
    fun batchBaseName(order: Int, title: String, timestamp: Long = System.currentTimeMillis()): String =
        "${order.toString().padStart(2, '0')}-${baseName(title, timestamp)}"

    /** 单页 `base.png`；多页 `base-1.png`、`base-2.png`… */
    fun pageFileName(base: String, index: Int, total: Int): String =
        if (total <= 1) "$base.png" else "$base-${index + 1}.png"

    /**
     * 准备本次导出的独立缓存会话目录并返回它。
     *
     * 每次导出用独立子目录，不在开始时清空旧会话：分享 URI 交给目标应用后是异步读取的，
     * 立刻删除/覆盖旧文件会让目标读到缺失或半截 PNG。只清理超过
     * [EXPORT_CACHE_TTL_MS] 的过期条目（兼容旧版直接放在 exports 根目录的文件）。
     */
    fun prepareCache(): File {
        exportsDir.mkdirs()
        cleanupExpired(System.currentTimeMillis())
        val session = File(exportsDir, "export-${System.currentTimeMillis()}-${UUID.randomUUID()}")
        session.mkdirs()
        return session
    }

    /** 缓存会话目录中的一页文件路径。 */
    fun cacheFile(sessionDir: File, base: String, index: Int, total: Int): File =
        File(sessionDir, pageFileName(base, index, total))

    /** 把一页写入缓存文件（调用方随后回收位图以控制峰值内存）。 */
    fun writePageFile(file: File, page: RenderedPage) {
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { out -> compressPng(page, out) }
    }

    /** 缓存文件的 FileProvider 分享 Uri。 */
    fun cachePageUri(file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    /** 把缓存中的一页复制到 SAF 文档（另存为，单页）。 */
    suspend fun copyPageToUri(uri: Uri, source: File): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    source.inputStream().use { it.copyTo(out) }
                } ?: error("无法写入所选位置")
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /**
     * OpenDocumentTree 返回的是目录树 Uri（…/tree/<treeId>），而 createDocument 需要
     * 父文档 Uri（…/tree/<treeId>/document/<docId>）；直接传 treeUri 会被 getDocumentId
     * 判为 Invalid URI。这里换算成树根对应的文档 Uri。
     */
    internal fun treeParentDocumentUri(treeUri: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri)
        )

    /** 把缓存中的多页复制到 SAF 目录，返回写入张数。 */
    suspend fun copyCacheToTree(treeUri: Uri, pages: List<File>): Result<Int> =
        withContext(Dispatchers.IO) {
            val parentDocumentUri = treeParentDocumentUri(treeUri)
            copyFiles(pages) { name ->
                DocumentsContract.createDocument(
                    context.contentResolver,
                    parentDocumentUri,
                    "image/png",
                    name
                )
            }
        }

    /**
     * 逐页复制；[createDocument] 负责创建目标 Uri（生产用 DocumentsContract，测试可注入）。
     * 中途失败时错误信息带上已写入张数。
     */
    internal fun copyFiles(
        files: List<File>,
        createDocument: (displayName: String) -> Uri?
    ): Result<Int> {
        if (files.isEmpty()) return Result.failure(IllegalArgumentException("没有可写入的页面"))
        var done = 0
        try {
            files.forEach { file ->
                val docUri = createDocument(file.name) ?: error("无法创建文件：${file.name}")
                context.contentResolver.openOutputStream(docUri)?.use { out ->
                    file.inputStream().use { it.copyTo(out) }
                } ?: error("无法写入文件：${file.name}")
                done++
            }
            return Result.success(done)
        } catch (e: Exception) {
            return Result.failure(IllegalStateException("已保存 $done 张，写入中断：${e.message}", e))
        }
    }

    /** 单页 ACTION_SEND；多页 ACTION_SEND_MULTIPLE。ClipData 逐项携带全部 Uri，保证授权覆盖多图。 */
    fun buildShareIntent(uris: List<Uri>): Intent {
        check(uris.isNotEmpty()) { "没有可分享的图片" }
        val clip = ClipData(
            ClipDescription("图片", arrayOf("image/png")),
            ClipData.Item(uris.first())
        )
        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        return if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uris.first())
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/png"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    private fun cleanupExpired(now: Long) {
        val cutoff = now - EXPORT_CACHE_TTL_MS
        exportsDir.listFiles()?.forEach { entry ->
            if (entry.lastModified() < cutoff) {
                entry.deleteRecursively()
            }
        }
    }

    private fun compressPng(page: RenderedPage, out: OutputStream) {
        check(page.bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "PNG 编码失败" }
    }

    /** 文件名用公历/西文数字，避免非公历 Locale 产生 2569 之类的年份。 */
    private fun dateStamp(timestamp: Long): String =
        SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(timestamp))

    companion object {
        /** 分享缓存保留时长：超过后在下一次导出开始时清理，避免打断仍在读取的目标应用。 */
        internal const val EXPORT_CACHE_TTL_MS = 24L * 60 * 60 * 1000

        /** 图片导出基名上限（基名后还要拼 `-yyyyMMdd` 与分页序号，故比 txt 导出的 80 短）。 */
        private const val BASE_NAME_MAX_LENGTH = 40
    }
}
