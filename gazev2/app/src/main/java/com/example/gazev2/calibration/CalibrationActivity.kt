package com.example.gazev2.calibration

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PointF
import android.graphics.Rect
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.gazev2.R
import com.example.gazev2.inference.FaceDetectorHelper
import com.example.gazev2.inference.InferenceEngine
import com.example.gazev2.inference.YuvToRgbConverter
import com.google.mlkit.vision.face.FaceLandmark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/** 单帧采集数据 */
data class FrameSample(
    val pxCm: Float, val pyCm: Float,
    val faceX: Int, val faceY: Int, val faceW: Int, val faceH: Int,
    val parseOk: Boolean, val frameId: Long, val timestampNs: Long
)

/** 一个目标的采集结果 */
data class TargetCapture(
    val targetIdx: Int,
    val screenXPct: Float, val screenYPct: Float,
    val pxCmMedian: Double, val pyCmMedian: Double,
    val frames: List<FrameSample>
)

/** 校准采集页 — spec.md §3.2 */
class CalibrationActivity : AppCompatActivity() {
    companion object { private const val TAG = "CalibrationActivity" }
    // 9点位置百分比
    private val targetPcts = arrayOf(
        0.10f to 0.10f, 0.50f to 0.10f, 0.90f to 0.10f,
        0.10f to 0.50f, 0.50f to 0.50f, 0.90f to 0.50f,
        0.10f to 0.90f, 0.50f to 0.90f, 0.90f to 0.90f)

    private val dots = arrayOfNulls<View>(9)
    private lateinit var tvStatus: TextView
    private lateinit var btnCapture: Button
    private lateinit var btnNext: Button
    private var currentIdx = 0
    private var isCapturing = false
    private var captureCount = 0
    private val currentFrames = mutableListOf<FrameSample>()
    private val capturedTargets = mutableListOf<TargetCapture>()
    private var frameSeq = 0L
    private lateinit var engine: InferenceEngine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_calibration)
        val dotIds = intArrayOf(R.id.dot0, R.id.dot1, R.id.dot2, R.id.dot3, R.id.dot4,
            R.id.dot5, R.id.dot6, R.id.dot7, R.id.dot8)
        for (i in 0..8) dots[i] = findViewById(dotIds[i])
        tvStatus = findViewById(R.id.tvCalibStatus)
        btnCapture = findViewById(R.id.btnCapture)
        btnNext = findViewById(R.id.btnNext)
        val btnCancel = findViewById<Button>(R.id.btnCancelCalib)

        // 立即高亮 target 0（不等模型加载，避免初始全灰）
        highlightDot(0)
        tvStatus.text = "目标 1 / 9 | 加载模型中..."

        lifecycleScope.launch {
            engine = InferenceEngine { msg, ex -> Log.e(TAG, msg, ex) }
            val ok = withContext(Dispatchers.Main) { engine.loadModel(this@CalibrationActivity) }
            if (!ok) { Log.e(TAG, "模型加载失败"); return@launch }
            engine.initMeanImagesFromAssets(this@CalibrationActivity)
            tvStatus.text = "目标 1 / 9 | 已采: 0 / 8 帧"
            startCameraAnalysis()
        }

        btnCapture.setOnClickListener { onCapture() }
        btnNext.setOnClickListener { onNext() }
        btnCancel.setOnClickListener {
            AlertDialog.Builder(this).setTitle("取消校准")
                .setMessage("确定要取消？已采集数据将丢失。")
                .setPositiveButton("确定") { _, _ -> finish() }
                .setNegativeButton("继续校准", null).show()
        }
    }

    // ── CameraX 后台帧分析（不绑 Preview） ──
    private fun startCameraAnalysis() {
        val camFuture = ProcessCameraProvider.getInstance(this)
        camFuture.addListener({
            val provider = camFuture.get()
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build().also {
                    it.setAnalyzer(Executors.newSingleThreadExecutor()) { proxy ->
                        if (isCapturing) processFrame(proxy) else proxy.close()
                    }
                }
            provider.unbindAll()
            provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
        }, ContextCompat.getMainExecutor(this))
    }

    // ── 单帧处理 ──
    private fun processFrame(proxy: androidx.camera.core.ImageProxy) {
        if (!isCapturing) { proxy.close(); return }
        val rotDeg = proxy.imageInfo.rotationDegrees
        lifecycleScope.launch(Dispatchers.Main) {
            try {
                val rawBmp = YuvToRgbConverter.imageProxyToBitmap(this@CalibrationActivity, proxy)
                // 旋转+镜像（与旧项目 prepareModelInputBitmap 对齐）：人脸竖正→ML Kit能定位landmark
                val frameBmp = rotateAndMirror(rawBmp, rotDeg)
                val face = FaceDetectorHelper.detect(frameBmp)
                if (face == null) { proxy.close(); return@launch }
                val box = face.boundingBox
                val faceW = box.width().coerceAtMost(frameBmp.width - box.left)
                val faceH = box.height().coerceAtMost(frameBmp.height - box.top)
                val faceX = box.left.coerceIn(0, frameBmp.width - 1)
                val faceY = box.top.coerceIn(0, frameBmp.height - 1)
                val rawFaceBmp = Bitmap.createBitmap(frameBmp, faceX, faceY, faceW, faceH)

                // 眼睛裁剪：检测在旋正后的图上做，landmark不会MISSING
                val lePos = face.getLandmark(FaceLandmark.LEFT_EYE)?.position
                val rePos = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position
                val eyeSize = computeEyeCrop(faceW, faceH, lePos, rePos)

                val leftBmp = cropEyeFromFace(rawFaceBmp, faceX, faceY, eyeSize,
                    lePos) { faceW * 0.15f }
                val rightBmp = cropEyeFromFace(rawFaceBmp, faceX, faceY, eyeSize,
                    rePos) { faceW * 0.50f }

                val faceBmp = Bitmap.createScaledBitmap(rawFaceBmp, 224, 224, true)
                val result = engine.runInference(faceBmp, leftBmp, rightBmp,
                    faceX, faceY, faceW, faceH, frameBmp.width, frameBmp.height)
                val ts = System.nanoTime()
                frameSeq++
                val fs = FrameSample(result.px, result.py,
                    box.left, box.top, box.width(), box.height(),
                    result.parseOk, frameSeq, ts)
                currentFrames.add(fs)
                captureCount++
                tvStatus.text = "目标 ${currentIdx + 1} / 9 | 已采: $captureCount / 8 帧"
                btnCapture.text = "捕捉中 ($captureCount/8)"
                if (captureCount == 1) {
                    val ar = (box.width()*box.height()).toDouble()/(frameBmp.width*frameBmp.height)
                    Log.d(TAG, "TGT=$currentIdx targetX_pct=${"%.0f".format(targetPcts[currentIdx].first*100)} px_cm=${result.px} areaRatio=${"%.2f".format(ar)} imgW=${frameBmp.width} imgH=${frameBmp.height}")
                }
                if (captureCount >= 8) finishCapture()
            } catch (e: Exception) { Log.e(TAG, "帧处理异常", e) }
            finally { proxy.close() }
        }
    }

    // ── 8帧凑齐 → median 聚合 ──
    private fun finishCapture() {
        isCapturing = false
        val successFrames = currentFrames.filter { it.parseOk && it.pxCm.isFinite() && it.pyCm.isFinite() }
        if (successFrames.size < 4) {
            AlertDialog.Builder(this).setTitle("采集失败")
                .setMessage("检测不稳定，请重采（成功${successFrames.size}/8帧）")
                .setPositiveButton("确定") { _, _ -> resetCurrentTarget() }.show()
            return
        }
        // median 聚合
        val pxs = successFrames.map { it.pxCm.toDouble() }.sorted()
        val pys = successFrames.map { it.pyCm.toDouble() }.sorted()
        val medX = pxs[pxs.size / 2]
        val medY = pys[pys.size / 2]
        // 帧内噪声诊断
        val pxMean = pxs.average(); val pyMean = pys.average()
        val pxStd = Math.sqrt(pxs.map { (it - pxMean).let { d -> d * d } }.average())
        val pyStd = Math.sqrt(pys.map { (it - pyMean).let { d -> d * d } }.average())
        Log.d(TAG, "TGT=$currentIdx px_std=${"%.3f".format(pxStd)} py_std=${"%.3f".format(pyStd)} px_median=${"%.2f".format(medX)} py_median=${"%.2f".format(medY)}")
        val (sxPct, syPct) = targetPcts[currentIdx]
        capturedTargets.add(TargetCapture(currentIdx, sxPct, syPct, medX, medY, currentFrames.toList()))
        tvStatus.text = "目标 ${currentIdx + 1} / 9 | 已采: 8 / 8 ✅"
        btnCapture.text = "已采 8/8 ✅"
        btnCapture.isEnabled = false
        btnNext.isEnabled = true
    }

    private fun resetCurrentTarget() {
        currentFrames.clear(); captureCount = 0; isCapturing = false
        tvStatus.text = "目标 ${currentIdx + 1} / 9 | 已采: 0 / 8 帧"
        btnCapture.text = "捕捉"; btnCapture.isEnabled = true
        btnNext.isEnabled = false
    }

    // ── 按钮逻辑 ──
    private fun onCapture() {
        if (isCapturing) return
        if (currentFrames.isNotEmpty()) { currentFrames.clear(); captureCount = 0 }
        isCapturing = true
        tvStatus.text = "目标 ${currentIdx + 1} / 9 | 已采: 0 / 8 帧"
        btnCapture.text = "捕捉中 (0/8)"
        btnCapture.isEnabled = false
        btnNext.isEnabled = false
    }

    private fun onNext() {
        if (currentIdx >= 8) {
            CalibrationSession.targets = capturedTargets.toList()
            startActivity(android.content.Intent(this, VerificationActivity::class.java))
            finish()
            return
        }
        if (currentFrames.isEmpty() || captureCount < 8) {
            AlertDialog.Builder(this).setMessage("请先捕捉本点")
                .setPositiveButton("确定", null).show()
            return
        }
        currentIdx++
        currentFrames.clear(); captureCount = 0; isCapturing = false
        highlightDot(currentIdx); updateStatus()
    }

    // ── UI ──
    private fun highlightDot(idx: Int) {
        for (i in 0..8) dots[i]?.setBackgroundResource(
            if (i == idx) R.drawable.dot_active else R.drawable.dot_dim)
    }

    private fun updateStatus() {
        tvStatus.text = "目标 ${currentIdx + 1} / 9 | 已采: 0 / 8 帧"
        btnCapture.text = "捕捉"; btnCapture.isEnabled = true
        btnNext.isEnabled = false
    }

    // ── 眼框裁剪（与旧项目 CalibrationInferenceEngine:586-605 + 233-252 对齐） ──
    private fun computeEyeCrop(faceW: Int, faceH: Int,
                               le: android.graphics.PointF?,
                               re: android.graphics.PointF?): Int {
        val minFaceDim = kotlin.math.min(faceW, faceH).coerceAtLeast(1)
        val baseByFace = minFaceDim * 0.26f
        val blended = if (le != null && re != null) {
            val interEye = kotlin.math.abs(le.x - re.x)
            baseByFace * 0.6f + interEye * 0.40f * 0.4f
        } else baseByFace
        val minSize = (faceW * 0.18f).toInt().coerceAtLeast(1)
        val maxSize = kotlin.math.min((faceW * 0.34f).toInt().coerceAtLeast(minSize), minFaceDim)
        return blended.toInt().coerceIn(minSize, maxSize)
    }

    /** 从 rawFaceBmp 裁眼睛，center 是相对于 faceBmp 的坐标（已减 faceX/faceY） */
    private fun cropEyeFromFace(rawFaceBmp: Bitmap, faceX: Int, faceY: Int,
                                eyeSz: Int, eyePt: android.graphics.PointF?,
                                fallbackX: () -> Float): Bitmap {
        val half = eyeSz / 2
        val ex: Int; val ey: Int
        if (eyePt != null) {
            ex = (eyePt.x.toInt() - faceX - half).coerceIn(0, rawFaceBmp.width - eyeSz)
            ey = (eyePt.y.toInt() - faceY - half).coerceIn(0, rawFaceBmp.height - eyeSz)
        } else {
            ex = fallbackX().toInt().coerceIn(0, rawFaceBmp.width - eyeSz)
            ey = (rawFaceBmp.height * 0.2f).toInt().coerceIn(0, rawFaceBmp.height - eyeSz)
        }
        return Bitmap.createScaledBitmap(
            Bitmap.createBitmap(rawFaceBmp, ex, ey, eyeSz, eyeSz), 224, 224, true)
    }

    /** 旋转（不镜像）：横向传感器图→竖正人脸图，ML Kit 能定位 landmark */
    private fun rotateAndMirror(src: Bitmap, rotDeg: Int): Bitmap {
        val m = Matrix()
        if (rotDeg != 0) m.postRotate(rotDeg.toFloat())
        // 不镜像——尝试修复 faceGrid 语义（模型可能训练于无镜像的 iOS 数据）
        val dstW = if (rotDeg % 180 == 0) src.width else src.height
        val dstH = if (rotDeg % 180 == 0) src.height else src.width
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            .let { if (it.width == dstW && it.height == dstH) it
                   else Bitmap.createScaledBitmap(it, dstW, dstH, true) }
    }
}
