package de.spritbuch.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object PhotoStore {
    fun name(vehicleId: String, version: Long) = SyncFiles.photoName(vehicleId, version)
    fun file(ctx: Context, vehicleId: String, version: Long) =
        File(File(ctx.filesDir, "photos"), name(vehicleId, version))

    /** Liest ein Bild ein, verkleinert es auf max. 1280 px, korrigiert die Drehung und speichert es als JPEG. */
    suspend fun import(ctx: Context, uri: Uri, vehicleId: String): Long = withContext(Dispatchers.IO) {
        val version = now()
        val resolver = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1280) sample *= 2
        val bmp = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error(str(R.string.err_image_read))
        val rotation = runCatching {
            resolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
        }.getOrDefault(0)
        val finalBmp = if (rotation != 0) {
            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
        } else bmp
        file(ctx, vehicleId, version).writeSafely { finalBmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        version
    }
}
