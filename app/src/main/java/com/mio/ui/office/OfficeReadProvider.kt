package com.mio.ui.office

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.mio.data.workspace.OfficeFileTypes
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** 只向本进程内的 Office 子窗口开放当前文档，不扩大系统文件分享范围。 */
class OfficeReadProvider : ContentProvider() {
    companion object {
        private val files = ConcurrentHashMap<Uri, File>()

        internal fun register(packageName: String, file: File): Uri {
            val target = file.canonicalFile
            require(target.isFile && target.canRead())
            val uri = Uri.Builder().scheme("content").authority("$packageName.office-preview")
                .appendPath(UUID.randomUUID().toString()).appendPath(target.name).build()
            files[uri] = target
            return uri
        }

        internal fun release(uri: Uri) { files.remove(uri) }
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = files[uri]?.let { OfficeFileTypes.mimeTypeOf(it.name) }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = files[uri] ?: throw FileNotFoundException()
        if (mode != "r" || file.canonicalFile != file) throw FileNotFoundException()
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor? {
        val file = files[uri] ?: return null
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns).apply {
            addRow(columns.map {
                when (it) {
                    OpenableColumns.DISPLAY_NAME -> file.name
                    OpenableColumns.SIZE -> file.length()
                    else -> null
                }
            })
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
}
