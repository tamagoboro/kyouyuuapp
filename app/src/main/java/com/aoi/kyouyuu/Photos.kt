package com.aoi.kyouyuu

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File

object Photos {
    private const val MAX_SIDE = 1280

    /** カメラで撮った写真の保存先 */
    fun cameraUri(c: Context): Uri {
        val dir = File(c.cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "shot.jpg")
        if (f.exists()) f.delete()
        return FileProvider.getUriForFile(c, c.packageName + ".files", f)
    }

    /** 送れる大きさ（長い辺1280px・JPEG）に縮めて base64 にする。軽くするため */
    fun encode(c: Context, uri: Uri): String? {
        val cr = c.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // inJustDecodeBounds のときは decodeStream が必ず null を返すので、戻り値では判定しない
        val stream = cr.openInputStream(uri) ?: return null
        stream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null

        val rotation = try {
            cr.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        } catch (e: Exception) { 0f }

        val scale = MAX_SIDE.toFloat() / maxOf(bmp.width, bmp.height)
        if (rotation != 0f || scale < 1f) {
            val m = Matrix()
            if (scale < 1f) m.postScale(scale, scale)
            if (rotation != 0f) m.postRotate(rotation)
            val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (out != bmp) bmp.recycle()
            bmp = out
        }
        val bos = ByteArrayOutputStream()
        var q = 72
        bmp.compress(Bitmap.CompressFormat.JPEG, q, bos)
        while (bos.size() > 600_000 && q > 40) {
            bos.reset(); q -= 12
            bmp.compress(Bitmap.CompressFormat.JPEG, q, bos)
        }
        bmp.recycle()
        return Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
    }
}
