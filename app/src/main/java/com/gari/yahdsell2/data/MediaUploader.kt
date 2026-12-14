package com.gari.yahdsell2.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import com.gari.yahdsell2.shared.api.ApiException
import com.gari.yahdsell2.shared.api.YahdApi
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/** Shrinks photos before upload (saves data and free storage space) and uploads photos and videos. */
@Singleton
class MediaUploader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: YahdApi
) {
    /** [kind] is "image", "avatar" or "chat". Returns the photo's web address. */
    suspend fun uploadImage(uri: Uri, kind: String = "image"): String {
        // Profile pictures are only ever shown small, so they get a smaller size limit.
        val maxSide = if (kind == "avatar") MAX_AVATAR_SIDE else MAX_SIDE
        val bytes = withContext(Dispatchers.IO) { compress(uri, maxSide) }
        return api.upload(bytes, "photo.jpg", "image/jpeg", kind)
    }

    suspend fun uploadVideo(uri: Uri, kind: String = "video"): String {
        val (bytes, type) = withContext(Dispatchers.IO) {
            val size = fileSize(uri)
            if (size != null && size > MAX_VIDEO) throw ApiException(413, "Videos can be up to 25 MB. Try a shorter clip.")
            val data = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw ApiException(0, "That video couldn't be opened.")
            if (data.size > MAX_VIDEO) throw ApiException(413, "Videos can be up to 25 MB. Try a shorter clip.")
            data to (context.contentResolver.getType(uri) ?: "video/mp4")
        }
        val ext = when (type) { "video/3gpp" -> "3gp"; "video/webm" -> "webm"; else -> "mp4" }
        return api.upload(bytes, "video.$ext", type, kind)
    }

    private fun fileSize(uri: Uri): Long? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }

    private fun compress(uri: Uri, maxSide: Int): ByteArray {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw ApiException(0, "That photo couldn't be opened.")

        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: throw ApiException(0, "That photo couldn't be opened.")

        val rotation = resolver.openInputStream(uri)?.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f

        val scale = minOf(1f, maxSide.toFloat() / maxOf(decoded.width, decoded.height))
        val matrix = Matrix().apply {
            if (scale < 1f) postScale(scale, scale)
            if (rotation != 0f) postRotate(rotation)
        }
        val finalBitmap = if (matrix.isIdentity) decoded
        else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)

        val out = ByteArrayOutputStream()
        finalBitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
        if (finalBitmap !== decoded) finalBitmap.recycle()
        decoded.recycle()
        return out.toByteArray()
    }

    companion object {
        private const val MAX_SIDE = 1600
        private const val MAX_AVATAR_SIDE = 512
        private const val MAX_VIDEO = 25L * 1024 * 1024
    }
}
