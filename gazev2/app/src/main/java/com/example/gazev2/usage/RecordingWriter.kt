package com.example.gazev2.usage

import android.content.Context
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.*

/** 单帧录制数据（spec.md §6.2） */
data class FrameData(
    val timestampMs: Long, val frameId: Long,
    val rawPxCm: Float, val rawPyCm: Float,
    val mappedX: Int, val mappedY: Int,
    val smoothedX: Int, val smoothedY: Int,
    val parseOk: Boolean,
    val faceX: Int, val faceY: Int, val faceW: Int, val faceH: Int,
    val leftEyeX: Int, val leftEyeY: Int,
    val rightEyeX: Int, val rightEyeY: Int,
    val detectSource: String, val smoothingAlpha: Float
)

/** CSV 录制写入器：22 列 schema，nanoTime 时间戳，UTF-8 BOM */
class RecordingWriter(private val context: Context) {
    private var bw: BufferedWriter? = null
    private var fos: FileOutputStream? = null
    private var startNanos = 0L
    private var frameSeq = 0L
    var currentFile: File? = null; private set
    val isRecording get() = bw != null
    val frameCount get() = frameSeq

    /** 开始录制：建文件 + 写 header */
    fun start(): File {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(context.filesDir, "recording_$ts.csv")
        fos = FileOutputStream(file)
        // UTF-8 BOM
        fos!!.write(0xEF); fos!!.write(0xBB); fos!!.write(0xBF)
        bw = BufferedWriter(OutputStreamWriter(fos!!, Charsets.UTF_8))
        bw!!.write("timestamp_ms,frame_id,raw_px_cm,raw_py_cm,mapped_x_px,mapped_y_px,smoothed_x_px,smoothed_y_px,parse_ok,face_x,face_y,face_w,face_h,left_eye_x,left_eye_y,right_eye_x,right_eye_y,detect_source,smoothing_alpha,task_id,stimulus_id,task_phase\n")
        startNanos = System.nanoTime()
        frameSeq = 0
        currentFile = file
        return file
    }

    /** 每帧写一行 */
    fun writeFrame(d: FrameData) {
        val b = bw ?: return
        frameSeq++
        val tMs = (System.nanoTime() - startNanos) / 1_000_000
        b.write("$tMs,${d.frameId},${d.rawPxCm},${d.rawPyCm},${d.mappedX},${d.mappedY},${d.smoothedX},${d.smoothedY},")
        b.write("${d.parseOk},${d.faceX},${d.faceY},${d.faceW},${d.faceH},")
        b.write("${d.leftEyeX},${d.leftEyeY},${d.rightEyeX},${d.rightEyeY},")
        b.write("${clean(d.detectSource)},${d.smoothingAlpha},,,\n")  // task_id/stimulus_id/task_phase 留空
    }

    /** 停止录制 */
    fun stop() {
        try { bw?.flush() } catch (_: Exception) {}
        try { bw?.close() } catch (_: Exception) {}
        try { fos?.close() } catch (_: Exception) {}
        bw = null; fos = null
    }

    private fun clean(s: String) = s.replace(",", ";")
}
