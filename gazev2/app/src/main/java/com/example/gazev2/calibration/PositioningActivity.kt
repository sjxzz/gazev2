package com.example.gazev2.calibration

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.gazev2.R
import com.example.gazev2.inference.FaceDetectorHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

/**
 * 头位准备页 (spec.md §3.1)
 * 前置预览 + ML Kit人脸检测 → 距离/居中判定 → 1秒稳定后【确认位置】可点
 */
class PositioningActivity : AppCompatActivity() {
    private lateinit var tvStatus: TextView
    private lateinit var tvFaceInfo: TextView
    private lateinit var btnConfirm: Button
    private var stableStartMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_positioning)
        tvStatus = findViewById(R.id.tvStatus)
        tvFaceInfo = findViewById(R.id.tvFaceInfo)
        btnConfirm = findViewById(R.id.btnConfirm)
        btnConfirm.setOnClickListener {
            setResult(RESULT_OK)
            finish()
        }
        // 检查摄像头权限后才启动
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(this,
                arrayOf(Manifest.permission.CAMERA), 100)
        }
    }

    override fun onRequestPermissionsResult(
        code: Int, perms: Array<String>, grants: IntArray
    ) {
        super.onRequestPermissionsResult(code, perms, grants)
        if (code == 100 && grants.isNotEmpty()
            && grants[0] == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val preview = androidx.camera.core.Preview.Builder().build().also {
                it.setSurfaceProvider(findViewById<PreviewView>(R.id.previewView).surfaceProvider)
            }
            // ImageAnalysis: 每帧跑人脸检测（不跑模型）
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build().also {
                    it.setAnalyzer(Executors.newSingleThreadExecutor()) { proxy ->
                        lifecycleScope.launch(Dispatchers.Main) {
                            processFrame(proxy)
                            proxy.close()  // 协程内关闭，确保ML Kit先用完
                        }
                    }
                }
            cameraProvider.unbindAll()
            cameraProvider.bindToLifecycle(
                this, CameraSelector.DEFAULT_FRONT_CAMERA, preview, analysis)
        }, ContextCompat.getMainExecutor(this))
    }

    private suspend fun processFrame(proxy: androidx.camera.core.ImageProxy) {
        val face = FaceDetectorHelper.detect(proxy) ?: run {
            tvStatus.text = "未检测到人脸"
            tvFaceInfo.text = ""
            stableStartMs = 0
            btnConfirm.isEnabled = false
            return
        }
        val box = face.boundingBox
        val rawW = proxy.width; val rawH = proxy.height
        // 人脸面积占比（w*h 与方向无关）
        val areaRatio = (box.width() * box.height()).toDouble() / (rawW * rawH)
        val distOk = areaRatio in 0.12..0.30
        // 居中判定：前置摄像头PreviewView镜像 → cx需翻转
        // ML Kit在原始图像坐标上检测，PreviewView自动scaleX=-1
        val cxRaw = box.centerX().toDouble() / rawW
        val cxVisual = 1.0 - cxRaw  // 镜像翻转，与用户看到的对齐
        val cyVisual = box.centerY().toDouble() / rawH
        val centerOk = kotlin.math.abs(cxVisual - 0.5) < 0.2
                && kotlin.math.abs(cyVisual - 0.5) < 0.2
        val allOk = distOk && centerOk

        // 状态文字
        val distHint = when {
            areaRatio < 0.12 -> "请靠近"
            areaRatio > 0.30 -> "请远离"
            else -> "距离合适"
        }
        val centerHint = when {
            !centerOk && cxVisual < 0.3 -> "偏左"
            !centerOk && cxVisual > 0.7 -> "偏右"
            !centerOk && cyVisual < 0.3 -> "偏上"
            !centerOk && cyVisual > 0.7 -> "偏下"
            else -> "居中"
        }
        tvFaceInfo.text = "$distHint · $centerHint · 面积${"%.0f".format(areaRatio*100)}%"

        // 1秒持续判定
        val now = System.currentTimeMillis()
        if (allOk) {
            if (stableStartMs == 0L) stableStartMs = now
            val elapsed = now - stableStartMs
            tvStatus.text = if (elapsed < 1000) {
                "✅ 检测到人脸，保持 ${"%.1f".format((1000-elapsed)/1000.0)} 秒"
            } else {
                "✅ 可以开始校准"
            }
            btnConfirm.isEnabled = elapsed >= 1000
        } else {
            stableStartMs = 0L
            tvStatus.text = "请调整位置"
            btnConfirm.isEnabled = false
        }
    }
}
