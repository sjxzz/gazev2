package com.example.gazev2.inference

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.example.gazev2.InferenceResult
import com.example.gazev2.ParseResult
import com.example.gazev2.common.AssetUtils
import org.pytorch.IValue
import org.pytorch.Module
import org.pytorch.Tensor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * InferenceEngine: 模型加载、推理、mean image 预处理
 */
class InferenceEngine(private val logError: (String, Throwable) -> Unit) {
    
    companion object {
        private const val TAG = "InferenceEngine"
        private const val MEAN_IMAGE_SIZE = 224 * 224 * 3
        private const val MEAN_IMAGE_BYTES = MEAN_IMAGE_SIZE * 4  // 4 bytes per float
    }
    
    var module: Module? = null
    private var faceMeanImage: FloatArray? = null
    private var leftMeanImage: FloatArray? = null
    private var rightMeanImage: FloatArray? = null
    
    // 后备均值（per-channel）
    private val fallbackFaceMean = floatArrayOf(0.395958f, 0.440505f, 0.581828f)
    private val fallbackLeftMean = floatArrayOf(0.382414f, 0.414959f, 0.555489f)
    private val fallbackRightMean = floatArrayOf(0.365722f, 0.400326f, 0.529590f)
    
    /**
     * 加载 model.pt 到内存
     */
    fun loadModel(context: Context): Boolean {
        return try {
            val modelPath = AssetUtils.assetFilePath(context, "model.pt")
            module = Module.load(modelPath)
            Log.d(TAG, "模型加载成功: $modelPath")
            true
        } catch (e: Exception) {
            Log.e(TAG, "模型加载失败", e)
            logError("模型加载失败", e)
            false
        }
    }
    
    /**
     * 从 assets 加载 3 个 mean image .bin 文件到内存
     */
    fun initMeanImagesFromAssets(context: Context) {
        faceMeanImage = loadMeanImageOrNull(context, "mean_face_224.bin")
        leftMeanImage = loadMeanImageOrNull(context, "mean_left_224.bin")
        rightMeanImage = loadMeanImageOrNull(context, "mean_right_224.bin")
        Log.d(TAG, "initMeanImagesFromAssets: face=${faceMeanImage != null} left=${leftMeanImage != null} right=${rightMeanImage != null}")
    }
    
    /**
     * 读 .bin 文件，little-endian float32，shape 224×224×3
     */
    private fun loadMeanImageOrNull(context: Context, assetName: String): FloatArray? {
        return try {
            val bytes = context.assets.open(assetName).use { it.readBytes() }
            if (bytes.size != MEAN_IMAGE_BYTES) {
                Log.e(TAG, "mean image 文件大小不匹配: $assetName ${bytes.size} != $MEAN_IMAGE_BYTES")
                logError("mean image 文件大小不匹配: $assetName", IllegalStateException("size_mismatch"))
                return null
            }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val out = FloatArray(MEAN_IMAGE_SIZE)
            buf.get(out)
            Log.d(TAG, "loadMeanImageOrNull: $assetName SUCCESS - meanImage LOADED 224×224×3")
            out
        } catch (e: Exception) {
            Log.e(TAG, "loadMeanImageOrNull 失败: $assetName", e)
            logError("loadMeanImageOrNull $assetName failed", e)
            null
        }
    }
    
    /**
     * 张量构造函数：用 mean image 减（若可用），否则回退用 per-channel 标量
     */
    private fun bitmapToTensorWithMeanImage(
        bmp: Bitmap,
        inDim: Int,
        meanImage: FloatArray?,
        fallbackMean: FloatArray
    ): Tensor {
        val scaled = Bitmap.createScaledBitmap(bmp, inDim, inDim, true)
        
        if (meanImage == null) {
            // 兜底路径：使用后备均值
            Log.d(TAG, "bitmapToTensorWithMeanImage: meanImage=null, 使用后备均值")
            return bitmapToSimpleTensor(scaled, fallbackMean)
        }
        
        // 主路径：手动减 mean image
        Log.d(TAG, "bitmapToTensorWithMeanImage: 使用主路径 (per-pixel 减均值)")
        val pixels = IntArray(inDim * inDim)
        scaled.getPixels(pixels, 0, inDim, 0, 0, inDim, inDim)
        val data = FloatArray(3 * inDim * inDim)
        val planeR = 0
        val planeG = inDim * inDim
        val planeB = 2 * inDim * inDim
        
        for (i in 0 until inDim * inDim) {
            val p = pixels[i]
            val r = ((p shr 16) and 0xFF) / 255f
            val g = ((p shr 8) and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            // mean_image 是 H×W×3 行优先 RGB；data 是 CHW
            data[planeR + i] = r - meanImage[i * 3 + 0]
            data[planeG + i] = g - meanImage[i * 3 + 1]
            data[planeB + i] = b - meanImage[i * 3 + 2]
        }
        return Tensor.fromBlob(data, longArrayOf(1, 3, inDim.toLong(), inDim.toLong()))
    }
    
    /**
     * 简单张量构造：用 per-channel 均值
     */
    private fun bitmapToSimpleTensor(bmp: Bitmap, meanRGB: FloatArray): Tensor {
        val inDim = bmp.width
        val pixels = IntArray(inDim * inDim)
        bmp.getPixels(pixels, 0, inDim, 0, 0, inDim, inDim)
        val data = FloatArray(3 * inDim * inDim)
        val planeR = 0
        val planeG = inDim * inDim
        val planeB = 2 * inDim * inDim
        
        for (i in 0 until inDim * inDim) {
            val p = pixels[i]
            val r = ((p shr 16) and 0xFF) / 255f
            val g = ((p shr 8) and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            data[planeR + i] = r - meanRGB[0]
            data[planeG + i] = g - meanRGB[1]
            data[planeB + i] = b - meanRGB[2]
        }
        return Tensor.fromBlob(data, longArrayOf(1, 3, inDim.toLong(), inDim.toLong()))
    }
    
    // A3 实验结论(2026-06-06): swapEyes=true 的 LOO max 均值(38.25%) vs false(40.15%)
    // 差异 1.9pp < 5pp 阈值，按协议锁定 false。Capture 指标 swap=true 更好但非判据。
    var swapEyes = false

    /**
     * 推理：输入人脸/左眼/右眼 + faceGrid，输出 (px, py)
     */
    fun runInference(faceBmp: Bitmap, leftEyeBmp: Bitmap, rightEyeBmp: Bitmap,
                     faceX: Int = 0, faceY: Int = 0, faceW: Int = 224, faceH: Int = 224,
                     frameW: Int = 224, frameH: Int = 224): InferenceResult {
        val model = module ?: return InferenceResult(Float.NaN, Float.NaN, null, false, "model_null")
        
        try {
            val inDim = 224
            val faceT = bitmapToTensorWithMeanImage(faceBmp, inDim, faceMeanImage, fallbackFaceMean)
            val leftT = bitmapToTensorWithMeanImage(leftEyeBmp, inDim, leftMeanImage, fallbackLeftMean)
            val rightT = bitmapToTensorWithMeanImage(rightEyeBmp, inDim, rightMeanImage, fallbackRightMean)
            
            // faceGrid: 暂时回退全1——诊断 LOO 残差是否由 faceGrid 坐标系引起
            val gridArr = FloatArray(625) { 1f }  // TODO 诊断后决定保留全1还是恢复真实grid
            val gridT = Tensor.fromBlob(gridArr, longArrayOf(1, 25, 25))
            
            // 前向传播（A3实验：swapEyes 调换左右眼）
            val (eye1, eye2) = if (swapEyes) rightT to leftT else leftT to rightT
            val output = model.forward(IValue.from(faceT), IValue.from(eye1), IValue.from(eye2), IValue.from(gridT))
            
            val parsed = parseOutputToXY(output)
            return InferenceResult(
                parsed.px,
                parsed.py,
                null,
                parsed.parseOk,
                parsed.reason
            )
        } catch (e: Exception) {
            Log.e(TAG, "推理异常", e)
            logError("runInference exception", e)
            return InferenceResult(Float.NaN, Float.NaN, null, false, "inference_exception")
        }
    }
    
    /**
     * 解析模型输出为 (px, py)
     */
    private fun parseOutputToXY(iv: IValue): ParseResult {
        return try {
            when {
                iv.isTensor -> {
                    val arr = iv.toTensor().dataAsFloatArray
                    if (arr.size >= 2) {
                        ParseResult(arr[0], arr[1], true, "tensor")
                    } else {
                        ParseResult(Float.NaN, Float.NaN, false, "tensor_too_short")
                    }
                }
                iv.isTuple -> {
                    val elems = iv.toTuple()
                    if (elems.isNotEmpty() && elems[0].isTensor) {
                        val arr = elems[0].toTensor().dataAsFloatArray
                        if (arr.size >= 2) {
                            ParseResult(arr[0], arr[1], true, "tuple_tensor")
                        } else {
                            ParseResult(Float.NaN, Float.NaN, false, "tuple_tensor_too_short")
                        }
                    } else {
                        ParseResult(Float.NaN, Float.NaN, false, "tuple_unsupported")
                    }
                }
                iv.isTensorList -> {
                    val list = iv.toTensorList()
                    if (list.isNotEmpty()) {
                        val arr = list[0].dataAsFloatArray
                        if (arr.size >= 2) {
                            ParseResult(arr[0], arr[1], true, "tensor_list")
                        } else {
                            ParseResult(Float.NaN, Float.NaN, false, "tensor_list_too_short")
                        }
                    } else {
                        ParseResult(Float.NaN, Float.NaN, false, "tensor_list_empty")
                    }
                }
                else -> ParseResult(Float.NaN, Float.NaN, false, "unsupported_output")
            }
        } catch (e: Exception) {
            Log.e(TAG, "parseOutputToXY 异常", e)
            logError("parseOutputToXY", e)
            ParseResult(Float.NaN, Float.NaN, false, "parse_exception")
        }
    }
}

