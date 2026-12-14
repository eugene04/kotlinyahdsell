package com.gari.yahdsell2.data

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

/** Recognises what is in a photo on the phone itself (Google ML Kit, free and offline). */
@Singleton
class VisualSearch @Inject constructor(@ApplicationContext private val context: Context) {
    suspend fun labels(uri: Uri): List<String> {
        val image = InputImage.fromFilePath(context, uri)
        val labeler = ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS)
        return try {
            labeler.process(image).await()
                .filter { it.confidence >= 0.55f }
                .sortedByDescending { it.confidence }
                .map { it.text }
        } finally {
            labeler.close()
        }
    }
}
