package com.example.gazev2.calibration

import android.content.Context
import android.os.Build
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

/** calibration.json 读写 */
data class CalibrationStatus(
    val exists: Boolean,
    val looMaxPct: Double = 0.0,
    val looMaxCm: Double = 0.0,
    val validationStatus: String = "",
    val calibratedAt: String = ""
)

data class CalibrationWriteData(
    val targets: List<TargetCapture>,
    val krr: KernelRidgeRegression,
    val loo: DoubleArray,
    val meanPx: Double, val maxPx: Double,
    val meanPct: Double, val maxPct: Double,
    val meanCm: Double, val maxCm: Double,
    val diagPx: Double, val diagCm: Double,
    val screenW: Int, val screenH: Int,
    val validationStatus: String
)

data class KrrInputs(
    val pxCm: DoubleArray, val pyCm: DoubleArray,
    val gtX: DoubleArray, val gtY: DoubleArray
)

object CalibrationStorage {
    private const val FILENAME = "calibration.json"

    /** 读 calibration.json，不存在或损坏返回 CalibrationStatus(exists=false) */
    fun read(context: Context): CalibrationStatus {
        val file = File(context.filesDir, FILENAME)
        if (!file.exists()) return CalibrationStatus(false)
        return try {
            val json = JSONObject(file.readText())
            val v = json.getJSONObject("validation")
            CalibrationStatus(
                exists = true,
                looMaxPct = v.getDouble("loo_max_pct"),
                looMaxCm = v.getDouble("loo_max_cm"),
                validationStatus = v.getString("validation_status"),
                calibratedAt = json.optString("calibrated_at", "")
            )
        } catch (e: Exception) {
            CalibrationStatus(false)  // JSON 解析失败 → 视为未校准
        }
    }

    /** 从 JSON 读 KRR 训练输入：9 个 (px_cm,py_cm) + screen 坐标 */
    fun loadKrrInputs(context: Context): KrrInputs? {
        val file = File(context.filesDir, FILENAME)
        if (!file.exists()) return null
        return try {
            val json = JSONObject(file.readText())
            val svs = json.getJSONObject("krr_params").getJSONArray("support_vectors_cm")
            val targets = json.getJSONArray("calibration_targets_px")
            val n = svs.length()
            val pxCm = DoubleArray(n); val pyCm = DoubleArray(n)
            val gtX = DoubleArray(n); val gtY = DoubleArray(n)
            for (i in 0 until n) {
                val sv = svs.getJSONObject(i)
                pxCm[i] = sv.getDouble("px_cm"); pyCm[i] = sv.getDouble("py_cm")
                val t = targets.getJSONObject(i)
                gtX[i] = t.getDouble("x"); gtY[i] = t.getDouble("y")
            }
            KrrInputs(pxCm, pyCm, gtX, gtY)
        } catch (e: Exception) { null }
    }

    /** 计算相对时间文字（"刚刚" / "3 分前" / "1 小时前" / "昨天"） */
    fun relativeTime(isoTimestamp: String): String {
        if (isoTimestamp.isEmpty()) return ""
        return try {
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US)
            fmt.timeZone = java.util.TimeZone.getTimeZone("Asia/Shanghai")
            // 去掉时区后缀取前19字符
            val clean = isoTimestamp.replace(Regex("[+\\-]\\d{2}:\\d{2}$"), "")
                .replace("Z", "")
            val then = fmt.parse(clean)?.time ?: return ""
            val diff = System.currentTimeMillis() - then
            val minutes = diff / 60000
            when {
                minutes < 1 -> "刚刚"
                minutes < 60 -> "${minutes} 分前"
                minutes < 1440 -> "${minutes / 60} 小时前"
                else -> "昨天"
            }
        } catch (e: Exception) { "" }
    }

    /** 原子写入 calibration.json（tmp→删旧→改名→验证） */
    fun write(context: Context, data: CalibrationWriteData) {
        val dir = context.filesDir
        val tmpFile = File(dir, "$FILENAME.tmp")
        val finalFile = File(dir, FILENAME)
        val now = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date())

        val json = JSONObject().apply {
            put("version", "v1.0")
            put("calibrated_at", now)
            put("method", "krr")
            put("screen_size_px", JSONArray(listOf(data.screenW, data.screenH)))
            put("screen_diagonal_px", data.diagPx.toInt())
            put("screen_diagonal_cm", Math.round(data.diagCm * 100.0) / 100.0)
            put("device_orientation", "portrait")
            put("device_model", Build.MODEL)
            put("android_version", Build.VERSION.RELEASE)

            val krrParams = JSONObject().apply {
                put("gamma", data.krr.gamma)
                put("lambda", data.krr.lambda)
                put("alpha_x", JSONArray(data.krr.getAlphaX().toList()))
                put("alpha_y", JSONArray(data.krr.getAlphaY().toList()))
                val svs = JSONArray()
                for (t in data.targets.sortedBy { it.targetIdx }) {
                    svs.put(JSONObject().apply {
                        put("px_cm", t.pxCmMedian); put("py_cm", t.pyCmMedian) })
                }
                put("support_vectors_cm", svs)
            }
            put("krr_params", krrParams)

            val cts = JSONArray()
            for (t in data.targets.sortedBy { it.targetIdx }) {
                cts.put(JSONObject().apply {
                    put("target_idx", t.targetIdx)
                    put("x", (t.screenXPct * data.screenW).toInt())
                    put("y", (t.screenYPct * data.screenH).toInt()) })
            }
            put("calibration_targets_px", cts)

            val rs = JSONArray()
            for (t in data.targets.sortedBy { it.targetIdx }) {
                val frames = JSONArray()
                for (f in t.frames) {
                    frames.put(JSONObject().apply {
                        put("frame_id", f.frameId); put("px_cm", f.pxCm.toDouble())
                        put("py_cm", f.pyCm.toDouble()); put("face_x", f.faceX)
                        put("face_y", f.faceY); put("face_w", f.faceW)
                        put("face_h", f.faceH); put("parse_ok", f.parseOk) })
                }
                rs.put(JSONObject().apply {
                    put("target_idx", t.targetIdx); put("frames", frames) })
            }
            put("raw_samples", rs)

            put("validation", JSONObject().apply {
                put("loo_residuals_px", JSONArray(data.loo.toList()))
                put("loo_mean_px", data.meanPx); put("loo_max_px", data.maxPx)
                put("loo_mean_pct", Math.round(data.meanPct * 100.0) / 100.0)
                put("loo_max_pct", Math.round(data.maxPct * 100.0) / 100.0)
                put("loo_mean_cm", Math.round(data.meanCm * 100.0) / 100.0)
                put("loo_max_cm", Math.round(data.maxCm * 100.0) / 100.0)
                put("validation_status", data.validationStatus)
            })
        }

        // 原子写入
        tmpFile.writeText(json.toString(2))
        if (finalFile.exists()) finalFile.delete()
        if (!tmpFile.renameTo(finalFile)) throw IllegalStateException("rename 失败")
        // 验证
        val readBack = JSONObject(finalFile.readText())
        require(readBack.getString("version") == "v1.0") { "验证读回失败" }
        Log.d("CalibrationStorage", "calibration.json 写入成功")
    }
}
