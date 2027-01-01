package com.gardenapp.feature.seeds

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Scale
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import javax.inject.Inject

class SeedPhotoReader @Inject constructor(@ApplicationContext private val context: Context) {

    /**
     * The photo as a JPEG small enough to send quickly, or null if it can't be read. Goes
     * through Coil because it turns photos the right way up and reads every format the
     * phone's camera makes, which the server doesn't.
     */
    suspend fun read(uri: Uri): ByteArray? {
        val request = ImageRequest.Builder(context)
            .data(uri)
            .size(1600)
            .scale(Scale.FIT)
            .allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .build()
        val bitmap = context.imageLoader.execute(request).drawable?.toBitmap() ?: return null
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }
}
