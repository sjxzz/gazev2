package com.example.gazev2.calibration

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.os.Bundle
import android.util.DisplayMetrics
import android.util.Log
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
import com.example.gazev2.inference.FaceDetectorHelper
import com.example.gazev2.inference.InferenceEngine
import com.example.gazev2.inference.YuvToRgbConverter
import com.example.gazev2.usage.GazeOverlayView
import com.google.mlkit.vision.face.FaceLandmark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.math.sqrt

/** 校准验证页 — 4-γ-3: KRR + gaze overlay + JSON 写入 */
class VerificationActivity : AppCompatActivity() {
    companion object { private const val TAG = "VerificationActivity" }
    private lateinit var krr: KernelRidgeRegression
    private lateinit var engine: InferenceEngine
    private lateinit var gaze: GazeOverlayView
    private var diagPx = 0.0; private var diagCm = 0.0
    private var sw = 0; private var sh = 0
    private var meanPx = 0.0; private var maxPx = 0.0
    private var meanPct = 0.0; private var maxPct = 0.0
    private var meanCm = 0.0; private var maxCm = 0.0
    private var valStatus = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_verification)
        val tv = findViewById<TextView>(R.id.tvKrrResult)
        gaze = findViewById(R.id.gazeOverlay)
        val targets = CalibrationSession.targets
        if (targets == null || targets.size != 9) { tv.text = "数据异常"; return }
        val sorted = targets.sortedBy { it.targetIdx }
        val dm: DisplayMetrics = resources.displayMetrics
        sw = dm.widthPixels; sh = dm.heightPixels

        try {
            val px = sorted.map { it.pxCmMedian }.toDoubleArray()
            val py = sorted.map { it.pyCmMedian }.toDoubleArray()
            val gtX = sorted.map { it.screenXPct.toDouble() * sw }.toDoubleArray()
            val gtY = sorted.map { it.screenYPct.toDouble() * sh }.toDoubleArray()
            krr = KernelRidgeRegression(); krr.fit(px, py, gtX, gtY)
            val loo = krr.computeLoo()
            meanPx = loo.average(); maxPx = loo.max()
            diagPx = sqrt((sw * sw + sh * sh).toDouble())
            meanPct = meanPx / diagPx * 100; maxPct = maxPx / diagPx * 100
            diagCm = sqrt((sw.toDouble() / dm.xdpi).let { it*it } + (sh.toDouble() / dm.ydpi).let { it*it }) * 2.54
            meanCm = meanPct / 100 * diagCm; maxCm = maxPct / 100 * diagCm
            valStatus = when { maxPct < 12 -> "OK"; maxPct <= 25 -> "MARGINAL"; maxPct <= 50 -> "POOR"; else -> "VERY_POOR" }
            val color = when { maxPct < 12 -> Color.GREEN; maxPct <= 25 -> Color.YELLOW; else -> Color.RED }
            tv.setTextColor(color)
            tv.text = "max ${"%.1f".format(maxPct)}% (${"%.2f".format(maxCm)}cm)\nmean ${"%.1f".format(meanPct)}% (${"%.2f".format(meanCm)}cm)\n\n${when(valStatus){"OK"->"合格";"MARGINAL"->"可用";"POOR"->"建议重做";else->"残差过大"}}"
        } catch (e: Exception) {
            tv.text = "校准计算失败"
            AlertDialog.Builder(this).setTitle("校准失败")
                .setMessage("数值异常，请重做\n${e.message}")
                .setPositiveButton("重做") { _, _ ->
                    CalibrationSession.targets = null
                    startActivity(Intent(this, PositioningActivity::class.java)); finish() }
                .setCancelable(false).show()
            return
        }

        // 启动 gaze overlay
        lifecycleScope.launch {
            engine = InferenceEngine { msg, ex -> Log.e(TAG, msg, ex) }
            val ok = withContext(Dispatchers.Main) { engine.loadModel(this@VerificationActivity) }
            if (!ok) return@launch
            engine.initMeanImagesFromAssets(this@VerificationActivity)
            startGazeCamera()
        }

        findViewById<android.widget.Button>(R.id.btnSave).setOnClickListener { onSave() }
        findViewById<android.widget.Button>(R.id.btnRedo).setOnClickListener {
            CalibrationSession.targets = null
            startActivity(Intent(this, PositioningActivity::class.java)); finish()
        }
    }

    private fun startGazeCamera() {
        ProcessCameraProvider.getInstance(this).addListener({
            val provider = (ProcessCameraProvider.getInstance(this).get())
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build().also {
                    it.setAnalyzer(Executors.newSingleThreadExecutor()) { proxy ->
                        lifecycleScope.launch(Dispatchers.Main) {
                            try {
                                val bmp = YuvToRgbConverter.imageProxyToBitmap(this@VerificationActivity, proxy)
                                val rotDeg = proxy.imageInfo.rotationDegrees
                                val fb = rotateOnly(bmp, rotDeg)
                                val face = FaceDetectorHelper.detect(fb) ?: return@launch
                                val box = face.boundingBox
                                val fw = box.width().coerceAtMost(fb.width-box.left)
                                val fh = box.height().coerceAtMost(fb.height-box.top)
                                val fx = box.left.coerceIn(0, fb.width-1)
                                val fy = box.top.coerceIn(0, fb.height-1)
                                val rfb = Bitmap.createBitmap(fb, fx, fy, fw, fh)
                                val le = face.getLandmark(FaceLandmark.LEFT_EYE)?.position
                                val re = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position
                                val es = if (le!=null&&re!=null) {
                                    (kotlin.math.min(fw,fh)*0.26f).toInt().coerceIn((fw*0.18f).toInt(), (fw*0.34f).toInt()) }
                                    else (fw*0.26f).toInt()
                                // 眼框裁剪：和 CalibrationActivity cropEyeFromFace 一致
                                // c是全帧坐标→减fx/fy变脸内坐标；fbX是脸内相对偏移(fallback用)
                                fun crop(c: android.graphics.PointF?, fallbackX: Float): Bitmap {
                                    val half = es/2; val ex: Int; val ey: Int
                                    if (c != null) {
                                        ex = (c.x.toInt() - fx - half).coerceIn(0, rfb.width - es)
                                        ey = (c.y.toInt() - fy - half).coerceIn(0, rfb.height - es)
                                    } else {
                                        ex = fallbackX.toInt().coerceIn(0, rfb.width - es)
                                        ey = (rfb.height * 0.2f).toInt().coerceIn(0, rfb.height - es)
                                    }
                                    return Bitmap.createScaledBitmap(Bitmap.createBitmap(rfb, ex, ey, es, es), 224, 224, true)
                                }
                                val lb = crop(le, (fw*0.15f)); val rb = crop(re, (fw*0.50f))
                                val fb224 = Bitmap.createScaledBitmap(rfb, 224, 224, true)
                                val res = engine.runInference(fb224, lb, rb, fx, fy, fw, fh, fb.width, fb.height)
                                if (res.parseOk && res.px.isFinite() && res.py.isFinite()) {
                                    val (sx, sy) = krr.predict(res.px.toDouble(), res.py.toDouble())
                                    gaze.setGaze(sx.toFloat(), sy.toFloat())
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

    private fun onSave() {
        if (maxPct > 50) {
            AlertDialog.Builder(this).setTitle("残差过大")
                .setMessage("校准残差过大 (${"%.1f".format(maxPct)}%)，建议重做。是否仍要保存？")
                .setPositiveButton("保存") { _, _ -> doSave() }
                .setNegativeButton("重做") { _, _ ->
                    CalibrationSession.targets = null
                    startActivity(Intent(this, PositioningActivity::class.java)); finish() }
                .show()
            return
        }
        doSave()
    }

    private fun doSave() {
        try {
            val sorted = CalibrationSession.targets!!.sortedBy { it.targetIdx }
            CalibrationStorage.write(this, CalibrationWriteData(
                targets = sorted, krr = krr,
                loo = krr.computeLoo(), meanPx = meanPx, maxPx = maxPx,
                meanPct = meanPct, maxPct = maxPct, meanCm = meanCm, maxCm = maxCm,
                diagPx = diagPx, diagCm = diagCm, screenW = sw, screenH = sh,
                validationStatus = valStatus))
            CalibrationSession.targets = null; finish()
        } catch (e: Exception) {
            Toast.makeText(this, "保存失败: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun rotateOnly(src: Bitmap, rotDeg: Int): Bitmap {
        if (rotDeg == 0) return src
        val m = Matrix(); m.postRotate(rotDeg.toFloat())
        val dw = if (rotDeg % 180 == 0) src.width else src.height
        val dh = if (rotDeg % 180 == 0) src.height else src.width
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            .let { if (it.width==dw && it.height==dh) it else Bitmap.createScaledBitmap(it, dw, dh, true) }
    }
}
