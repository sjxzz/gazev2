package com.example.gazev2.usage

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.gazev2.R
import com.example.gazev2.calibration.CalibrationSession
import com.example.gazev2.calibration.CalibrationStorage
import com.example.gazev2.calibration.KernelRidgeRegression
import com.example.gazev2.inference.FaceDetectorHelper
import com.example.gazev2.inference.InferenceEngine
import com.example.gazev2.inference.YuvToRgbConverter
import com.google.mlkit.vision.face.FaceLandmark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors
import kotlin.math.hypot

/** 捕捉 9 点：自动推进，写 capture_*.csv（25列），弹精度弹窗 */
class CaptureActivity : AppCompatActivity() {
    companion object { private const val TAG = "CaptureActivity" }
    private val dots = arrayOfNulls<View>(9)
    private lateinit var tvStatus: TextView
    private lateinit var btnCancel: Button
    private lateinit var engine: InferenceEngine
    private lateinit var krr: KernelRidgeRegression
    private var isCapturing = false
    private var currentIdx = 0
    private val frameBuffer = mutableListOf<Pair<Float, Float>>()
    private val allResults = mutableListOf<Triple<Int, Float, Float>>()  // idx, medianX, medianY
    private var frameSeq = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_capture)
        val dotIds = intArrayOf(R.id.dot0, R.id.dot1, R.id.dot2, R.id.dot3, R.id.dot4,
            R.id.dot5, R.id.dot6, R.id.dot7, R.id.dot8)
        for (i in 0..8) dots[i] = findViewById(dotIds[i])
        tvStatus = findViewById(R.id.tvCalibStatus)
        btnCancel = findViewById(R.id.btnCancelCalib)
        btnCancel.setOnClickListener { finish() }

        val inputs = CalibrationStorage.loadKrrInputs(this)
        if (inputs == null) { Toast.makeText(this, "请先校准", Toast.LENGTH_LONG).show(); finish(); return }
        krr = KernelRidgeRegression()
        krr.fit(inputs.pxCm, inputs.pyCm, inputs.gtX, inputs.gtY)

        lifecycleScope.launch {
            engine = InferenceEngine { msg, ex -> Log.e(TAG, msg, ex) }
            if (!withContext(Dispatchers.Main) { engine.loadModel(this@CaptureActivity) }) {
                Toast.makeText(this@CaptureActivity, "模型加载失败", Toast.LENGTH_LONG).show(); finish(); return@launch
            }
            engine.initMeanImagesFromAssets(this@CaptureActivity)
            highlightDot(0)
            lifecycleScope.launch { startAutoCapture() }
            startCamera()
        }
    }

    private suspend fun startAutoCapture() {
        delay(2000)  // 缓冲
        for (i in 0..8) {
            currentIdx = i; frameBuffer.clear()
            highlightDot(i)
            tvStatus.text = "目标 ${i + 1} / 9 自动采集中 (0/8)"
            delay(1000)  // 等待视线稳定
            isCapturing = true
            // 等 8 帧
            var wait = 0
            while (frameBuffer.size < 8 && wait < 50) { delay(100); wait++ }
            isCapturing = false
            if (frameBuffer.size >= 4) {
                val sortedX = frameBuffer.map { it.first }.sorted()
                val sortedY = frameBuffer.map { it.second }.sorted()
                val mx = sortedX[sortedX.size / 2]; val my = sortedY[sortedY.size / 2]
                allResults.add(Triple(i, mx, my))
                tvStatus.text = "目标 ${i + 1} / 9 ✅"
            } else {
                tvStatus.text = "目标 ${i + 1} / 9 ❌ 帧不足"
            }
            delay(500)
        }
        // 全部完成 → 写 CSV + 弹窗
        writeCaptureCsv()
    }

    private fun startCamera() {
        ProcessCameraProvider.getInstance(this).addListener({
            val provider = ProcessCameraProvider.getInstance(this).get()
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build().also {
                    it.setAnalyzer(Executors.newSingleThreadExecutor()) { proxy ->
                        if (!isCapturing) { proxy.close(); return@setAnalyzer }
                        lifecycleScope.launch(Dispatchers.Main) {
                            try {
                                val bmp = YuvToRgbConverter.imageProxyToBitmap(this@CaptureActivity, proxy)
                                val rotDeg = proxy.imageInfo.rotationDegrees
                                val fb = rotateOnly(bmp, rotDeg)
                                val face = FaceDetectorHelper.detect(fb) ?: run { proxy.close(); return@launch }
                                val box = face.boundingBox
                                val fw = box.width().coerceAtMost(fb.width - box.left)
                                val fh = box.height().coerceAtMost(fb.height - box.top)
                                val fx = box.left.coerceIn(0, fb.width - 1)
                                val fy = box.top.coerceIn(0, fb.height - 1)
                                val rfb = Bitmap.createBitmap(fb, fx, fy, fw, fh)
                                val le = face.getLandmark(FaceLandmark.LEFT_EYE)?.position
                                val re = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position
                                val es = if (le != null && re != null)
                                    (kotlin.math.min(fw, fh) * 0.26f).toInt().coerceIn((fw * 0.18f).toInt(), (fw * 0.34f).toInt())
                                else (fw * 0.26f).toInt()
                                fun crop(c: android.graphics.PointF?, fbX: Float): Bitmap {
                                    val half = es / 2; val ex: Int; val ey: Int
                                    if (c != null) {
                                        ex = (c.x.toInt() - fx - half).coerceIn(0, rfb.width - es)
                                        ey = (c.y.toInt() - fy - half).coerceIn(0, rfb.height - es)
                                    } else {
                                        ex = fbX.toInt().coerceIn(0, rfb.width - es)
                                        ey = (rfb.height * 0.2f).toInt().coerceIn(0, rfb.height - es)
                                    }
                                    return Bitmap.createScaledBitmap(Bitmap.createBitmap(rfb, ex, ey, es, es), 224, 224, true)
                                }
                                val lb = crop(le, fw * 0.15f); val rb = crop(re, fw * 0.50f)
                                val fb224 = Bitmap.createScaledBitmap(rfb, 224, 224, true)
                                val res = engine.runInference(fb224, lb, rb, fx, fy, fw, fh, fb.width, fb.height)
                                if (res.parseOk && res.px.isFinite() && res.py.isFinite())
                                    frameBuffer.add(res.px to res.py)
                            } catch (_: Exception) {}
                            finally { proxy.close() }
                        }
                    }
                }
            provider.unbindAll()
            provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
        }, ContextCompat.getMainExecutor(this))
    }

    private fun writeCaptureCsv() {
        try {
            val dm = resources.displayMetrics
            val sw = dm.widthPixels; val sh = dm.heightPixels
            val diagPx = hypot(sw.toDouble(), sh.toDouble())
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val file = File(filesDir, "capture_$ts.csv")
            val fos = FileOutputStream(file)
            fos.write(0xEF); fos.write(0xBB); fos.write(0xBF)
            fos.write("timestamp_ms,frame_id,raw_px_cm,raw_py_cm,mapped_x_px,mapped_y_px,smoothed_x_px,smoothed_y_px,parse_ok,face_x,face_y,face_w,face_h,left_eye_x,left_eye_y,right_eye_x,right_eye_y,detect_source,smoothing_alpha,task_id,stimulus_id,task_phase,target_idx,target_x_px,target_y_px\n".toByteArray())
            val gtPcts = arrayOf(0.10f to 0.10f, 0.50f to 0.10f, 0.90f to 0.10f, 0.10f to 0.50f, 0.50f to 0.50f, 0.90f to 0.50f, 0.10f to 0.90f, 0.50f to 0.90f, 0.90f to 0.90f)
            var errors = mutableListOf<Double>()
            for ((idx, mx, my) in allResults) {
                val (sxPct, syPct) = gtPcts[idx]
                val (mxPx, myPx) = krr.predict(mx.toDouble(), my.toDouble())
                val gtx = (sxPct * sw).toInt(); val gty = (syPct * sh).toInt()
                errors.add(hypot(mxPx - gtx, myPx - gty))
                val line = "0,$frameSeq,$mx,$my,${mxPx.toInt()},${myPx.toInt()},0,0,true,0,0,0,0,0,0,0,0,mlkit,0.3,,,,$idx,$gtx,$gty\n"
                fos.write(line.toByteArray()); frameSeq++
            }
            fos.close()
            val meanPx = errors.average(); val maxPx = errors.max()
            val meanPct = meanPx / diagPx * 100; val maxPct = maxPx / diagPx * 100
            AlertDialog.Builder(this).setTitle("捕捉完成")
                .setMessage("max ${"%.1f".format(maxPct)}% / mean ${"%.1f".format(meanPct)}%")
                .setPositiveButton("知道了") { _, _ -> finish() }.show()
        } catch (e: Exception) {
            Toast.makeText(this, "写 CSV 失败: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun highlightDot(idx: Int) {
        for (i in 0..8) dots[i]?.setBackgroundResource(
            if (i == idx) R.drawable.dot_active else R.drawable.dot_dim)
    }

    private fun rotateOnly(src: Bitmap, rotDeg: Int): Bitmap {
        if (rotDeg == 0) return src
        val m = Matrix(); m.postRotate(rotDeg.toFloat())
        val dw = if (rotDeg % 180 == 0) src.width else src.height
        val dh = if (rotDeg % 180 == 0) src.height else src.width
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            .let { if (it.width == dw && it.height == dh) it else Bitmap.createScaledBitmap(it, dw, dh, true) }
    }
}
