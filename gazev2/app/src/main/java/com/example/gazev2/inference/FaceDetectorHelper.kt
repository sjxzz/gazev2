package com.example.gazev2.inference

import android.graphics.Bitmap
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.tasks.await

/**
 * ML Kit 人脸检测 — suspend 异步封装 (borrow_map B3)
 * 双级回退: fast → accurate，不阻塞主线程
 */
object FaceDetectorHelper {
    private val optsFast = FaceDetectorOptions.Builder()
        .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
        .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
        .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
        .enableTracking()
        .setMinFaceSize(0.03f)
        .build()

    private val optsAccurate = FaceDetectorOptions.Builder()
        .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
        .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
        .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
        .setMinFaceSize(0.01f)
        .build()

    private val fastDetector by lazy { FaceDetection.getClient(optsFast) }
    private val accurateDetector by lazy { FaceDetection.getClient(optsAccurate) }

    /** 异步检测：先 fast，miss 则 accurate。返回面积最大的脸或 null */
    suspend fun detect(bitmap: Bitmap): Face? {
        val input = InputImage.fromBitmap(bitmap, 0)
        val fastFaces = fastDetector.process(input).await()
        if (fastFaces.isNotEmpty()) {
            return fastFaces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
        }
        val accFaces = accurateDetector.process(input).await()
        return accFaces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
    }

    @OptIn(ExperimentalGetImage::class)
    suspend fun detect(imageProxy: ImageProxy): Face? {
        val image = imageProxy.image ?: return null
        val input = InputImage.fromMediaImage(image, imageProxy.imageInfo.rotationDegrees)
        val fastFaces = fastDetector.process(input).await()
        if (fastFaces.isNotEmpty()) {
            return fastFaces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
        }
        val accFaces = accurateDetector.process(input).await()
        return accFaces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
    }
}
