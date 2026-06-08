package com.example.gazev2.usage

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.gazev2.R
import com.example.gazev2.calibration.CalibrationStorage
import com.example.gazev2.calibration.KernelRidgeRegression
import com.example.gazev2.inference.FaceDetectorHelper
import com.example.gazev2.inference.InferenceEngine
import com.example.gazev2.inference.YuvToRgbConverter
import com.google.mlkit.vision.face.FaceLandmark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/** 测试页 — 实时推理 + EMA + gaze overlay（5-α） */
class TestActivity : AppCompatActivity() {
    companion object { private const val TAG = "TestActivity" }
    private lateinit var tvStats: TextView
    private lateinit var gaze: GazeOverlayView
    private lateinit var krr: KernelRidgeRegression
    private lateinit var engine: InferenceEngine
    private lateinit var ema: EMASmoothing
    private val recWriter = RecordingWriter(this)
    private lateinit var btnRecord: Button
    private var fpsCount = 0; private var fpsStart = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_test)
        tvStats = findViewById(R.id.tvStats)
        gaze = findViewById(R.id.gazeOverlay)
        btnRecord = findViewById(R.id.btnRecord)
        btnRecord.isEnabled = false  // 模型加载后才启用
        btnRecord.setOnClickListener { toggleRecording() }
        findViewById<Button>(R.id.btnFinish).setOnClickListener {
            if (recWriter.isRecording) recWriter.stop()
            finish()
        }
        findViewById<Button>(R.id.btnCapture9).apply {
            isEnabled = false  // 模型加载后启用
            setOnClickListener { startActivity(Intent(this@TestActivity, CaptureActivity::class.java)) }
        }

        val inputs = CalibrationStorage.loadKrrInputs(this)
        if (inputs == null) {
            Toast.makeText(this, "请先校准", Toast.LENGTH_LONG).show(); finish(); return
        }
        krr = KernelRidgeRegression()
        try { krr.fit(inputs.pxCm, inputs.pyCm, inputs.gtX, inputs.gtY) }
        catch (e: Exception) { Toast.makeText(this, "KRR 加载失败", Toast.LENGTH_LONG).show(); finish(); return }
        ema = EMASmoothing()

        lifecycleScope.launch {
            engine = InferenceEngine { msg, ex -> Log.e(TAG, msg, ex) }
            val ok = withContext(Dispatchers.Main) { engine.loadModel(this@TestActivity) }
            if (!ok) { Toast.makeText(this@TestActivity, "模型加载失败", Toast.LENGTH_LONG).show(); finish(); return@launch }
            engine.initMeanImagesFromAssets(this@TestActivity)
            btnRecord.isEnabled = true
            findViewById<Button>(R.id.btnCapture9).isEnabled = true
            startCamera()
        }
    }

    private fun startCamera() {
        ProcessCameraProvider.getInstance(this).addListener({
            val provider = ProcessCameraProvider.getInstance(this).get()
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build().also {
                    it.setAnalyzer(Executors.newSingleThreadExecutor()) { proxy ->
                        lifecycleScope.launch(Dispatchers.Main) {
                            try {
                                val bmp = YuvToRgbConverter.imageProxyToBitmap(this@TestActivity, proxy)
                                val rotDeg = proxy.imageInfo.rotationDegrees
                                val fb = rotateOnly(bmp, rotDeg)
                                val face = FaceDetectorHelper.detect(fb) ?: run {
                                    tvStats.text = "FPS:-- 检测:❌"; return@launch
                                }
                                val box = face.boundingBox
                                val fw = box.width().coerceAtMost(fb.width - box.left)
                                val fh = box.height().coerceAtMost(fb.height - box.top)
                                val fx = box.left.coerceIn(0, fb.width - 1)
                                val fy = box.top.coerceIn(0, fb.height - 1)
                                val rfb = Bitmap.createBitmap(fb, fx, fy, fw, fh)
                                val le = face.getLandmark(FaceLandmark.LEFT_EYE)?.position
                                val re = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position
                                val es = if (le != null && re != null) {
                                    (kotlin.math.min(fw, fh) * 0.26f).toInt()
                                        .coerceIn((fw * 0.18f).toInt(), (fw * 0.34f).toInt())
                                } else (fw * 0.26f).toInt()
                                // 眼框裁剪（复用 VerificationActivity 同逻辑）
                                fun crop(c: android.graphics.PointF?, fallbackX: Float): Bitmap {
                                    val half = es / 2; val ex: Int; val ey: Int
                                    if (c != null) {
                                        ex = (c.x.toInt() - fx - half).coerceIn(0, rfb.width - es)
                                        ey = (c.y.toInt() - fy - half).coerceIn(0, rfb.height - es)
                                    } else {
                                        ex = fallbackX.toInt().coerceIn(0, rfb.width - es)
                                        ey = (rfb.height * 0.2f).toInt().coerceIn(0, rfb.height - es)
                                    }
                                    return Bitmap.createScaledBitmap(
                                        Bitmap.createBitmap(rfb, ex, ey, es, es), 224, 224, true)
                                }
                                val lb = crop(le, fw * 0.15f); val rb = crop(re, fw * 0.50f)
                                val fb224 = Bitmap.createScaledBitmap(rfb, 224, 224, true)
                                val res = engine.runInference(fb224, lb, rb, fx, fy, fw, fh, fb.width, fb.height)
                                if (res.parseOk && res.px.isFinite() && res.py.isFinite()) {
                                    val (sx, sy) = krr.predict(res.px.toDouble(), res.py.toDouble())
                                    val (smx, smy) = ema.smooth(sx.toFloat(), sy.toFloat())
                                    gaze.setGaze(smx, smy)
                                    // 录制中写入 CSV
                                    if (recWriter.isRecording) {
                                        val tsMs = 0L  // RecordingWriter 内部基于 startNanos 算
                                        recWriter.writeFrame(FrameData(
                                            timestampMs = tsMs, frameId = recWriter.frameCount,
                                            rawPxCm = res.px, rawPyCm = res.py,
                                            mappedX = sx.toInt(), mappedY = sy.toInt(),
                                            smoothedX = smx.toInt(), smoothedY = smy.toInt(),
                                            parseOk = res.parseOk,
                                            faceX = fx, faceY = fy, faceW = fw, faceH = fh,
                                            leftEyeX = le?.x?.toInt() ?: 0, leftEyeY = le?.y?.toInt() ?: 0,
                                            rightEyeX = re?.x?.toInt() ?: 0, rightEyeY = re?.y?.toInt() ?: 0,
                                            detectSource = "mlkit", smoothingAlpha = ema.alpha))
                                    }
                                }
                                // FPS + 录制状态
                                fpsCount++
                                val now = System.currentTimeMillis()
                                if (fpsStart == 0L) fpsStart = now
                                if (now - fpsStart >= 2000) {
                                    val fps = fpsCount * 1000.0 / (now - fpsStart)
                                    val recInfo = if (recWriter.isRecording) " | 录制 ${recWriter.frameCount}帧" else ""
                                    tvStats.text = "FPS:${"%.1f".format(fps)} 检测:✅$recInfo"
                                    fpsCount = 0; fpsStart = now
                                }
                            } catch (_: Exception) {}
                            finally { proxy.close() }
                        }
                    }
                }
            provider.unbindAll()
            provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
        }, ContextCompat.getMainExecutor(this))
    }

    private fun toggleRecording() {
        if (recWriter.isRecording) {
            recWriter.stop()
            btnRecord.text = "开始录制"
        } else {
            recWriter.start()
            btnRecord.text = "停止录制"
        }
    }

    private fun rotateOnly(src: Bitmap, rotDeg: Int): Bitmap {
        if (rotDeg == 0) return src
        val m = Matrix(); m.postRotate(rotDeg.toFloat())
        val dw = if (rotDeg % 180 == 0) src.width else src.height
        val dh = if (rotDeg % 180 == 0) src.height else src.width
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            .let { if (it.width == dw && it.height == dh) it
                   else Bitmap.createScaledBitmap(it, dw, dh, true) }
    }
}
