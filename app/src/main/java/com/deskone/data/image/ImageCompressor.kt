package com.deskone.data.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class CompressedImage(
    val mediaType: String,
    val base64: String,
    val width: Int,
    val height: Int,
    val byteCount: Int,
    val name: String? = null,
)

object ImageSizing {
    /** 等比缩放后的像素尺寸；长边不超过 maxEdge，小图不放大。 */
    fun fit(width: Int, height: Int, maxEdge: Int): Pair<Int, Int> {
        require(width > 0 && height > 0 && maxEdge > 0)
        val longest = max(width, height)
        if (longest <= maxEdge) return width to height
        val ratio = maxEdge.toDouble() / longest
        return max(1, (width * ratio).roundToInt()) to max(1, (height * ratio).roundToInt())
    }

    /** 指定长边上限时采样倍率取 2 的幂，避免先把超大原图解成全尺寸 Bitmap。 */
    fun sampleSize(width: Int, height: Int, maxEdge: Int): Int {
        var sample = 1
        val longest = max(width, height)
        while (longest / (sample * 2) >= maxEdge) sample *= 2
        return sample
    }
}

/** 相册/剪贴板/拖入图片统一处理：校正 EXIF、长边 2048、JPEG 压到字节上限内。 */
class ImageCompressor(
    private val maxEdge: Int = 2048,
    private val maxBytes: Long = 5L * 1024 * 1024,
) {
    fun compress(opener: () -> InputStream?, name: String? = null): CompressedImage {
        val bytes = opener()?.use { it.readBytes() } ?: error("无法读取图片")
        require(bytes.isNotEmpty()) { "图片为空" }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "不是可解码的图片" }
        val sample = ImageSizing.sampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: error("图片解码失败")
        val oriented = orient(decoded, ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))
        var candidate = oriented
        val firstSize = ImageSizing.fit(candidate.width, candidate.height, maxEdge)
        if (firstSize.first != candidate.width || firstSize.second != candidate.height) {
            candidate = Bitmap.createScaledBitmap(candidate, firstSize.first, firstSize.second, true)
        }
        var quality = 88
        var output: ByteArray
        while (true) {
            // JPEG 没有透明通道；用白底压平，避免透明 PNG 变成黑底。
            val flat = Bitmap.createBitmap(candidate.width, candidate.height, Bitmap.Config.ARGB_8888)
            Canvas(flat).apply { drawColor(Color.WHITE); drawBitmap(candidate, 0f, 0f, null) }
            val buffer = ByteArrayOutputStream()
            flat.compress(Bitmap.CompressFormat.JPEG, quality, buffer)
            output = buffer.toByteArray()
            flat.recycle()
            if (output.size <= maxBytes) break
            if (quality > 42) quality = max(42, quality - 8)
            else {
                val next = ImageSizing.fit(candidate.width, candidate.height, max(256, max(candidate.width, candidate.height) * 3 / 4))
                if (next == candidate.width to candidate.height) {
                    if (quality <= 18) error("图片压缩后仍超过 ${maxBytes / 1024 / 1024} MB")
                    quality = max(18, quality - 6)
                } else {
                    val smaller = Bitmap.createScaledBitmap(candidate, next.first, next.second, true)
                    if (candidate !== smaller) candidate.recycle()
                    candidate = smaller
                    quality = min(quality + 4, 52)
                }
            }
        }
        val encoded = Base64.encodeToString(output, Base64.NO_WRAP)
        return CompressedImage("image/jpeg", encoded, candidate.width, candidate.height, output.size, name)
    }

    private fun orient(source: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(270f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
            else -> return source
        }
        val result = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        if (result !== source) source.recycle()
        return result
    }
}