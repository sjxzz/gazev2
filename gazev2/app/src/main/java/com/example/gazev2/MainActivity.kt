package com.example.gazev2

import android.content.ContentValues
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.widget.Button
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.example.gazev2.calibration.CalibrationActivity
import com.example.gazev2.calibration.CalibrationStorage
import com.example.gazev2.calibration.PositioningActivity
import com.example.gazev2.usage.TestActivity
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

/**
 * 主页 — 三按钮布局
 * 定位 → 校准 或 定位 → 测试（统一调度）
 * 导出只导出未导出的新文件
 */
class MainActivity : AppCompatActivity() {
    private lateinit var btnStartTest: Button
    private lateinit var btnCalibrate: Button
    private lateinit var btnExport: Button
    private var pendingGoToTest = false  // 定位通过后跳测试还是校准

    private val posLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            if (pendingGoToTest) {
                startActivity(Intent(this, TestActivity::class.java))
            } else {
                startActivity(Intent(this, CalibrationActivity::class.java))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        btnStartTest = findViewById(R.id.btnStartTest)
        btnCalibrate = findViewById(R.id.btnCalibrate)
        btnExport = findViewById(R.id.btnExport)

        refreshUI()

        btnCalibrate.setOnClickListener {
            pendingGoToTest = false
            posLauncher.launch(Intent(this, PositioningActivity::class.java))
        }
        btnStartTest.setOnClickListener {
            if (CalibrationStorage.read(this).exists) {
                pendingGoToTest = true
                posLauncher.launch(Intent(this, PositioningActivity::class.java))
            } else {
                Toast.makeText(this, "请先校准", Toast.LENGTH_SHORT).show()
            }
        }
        refreshExportButton()
        btnExport.setOnClickListener { exportData() }
    }

    override fun onResume() {
        super.onResume()
        refreshUI()
        refreshExportButton()
    }

    private fun refreshUI() {
        val status = CalibrationStorage.read(this)
        if (status.exists) {
            btnStartTest.isEnabled = true
            val pct = "%.1f".format(status.looMaxPct)
            val cm = "%.2f".format(status.looMaxCm)
            val time = CalibrationStorage.relativeTime(status.calibratedAt)
            btnCalibrate.text = "校准 ✅ ${pct}% (${cm}cm)${if (time.isNotEmpty()) " · $time" else ""}"
        } else {
            btnStartTest.isEnabled = false
            btnCalibrate.text = "校准 ⚠️ 未完成"
        }
    }

    // ── 导出：只导出未导出过的文件 ──

    private val exportedLog: File get() = File(filesDir, "exported.txt")

    private fun getExportedSet(): Set<String> {
        if (!exportedLog.exists()) return emptySet()
        return exportedLog.readLines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    private fun markExported(names: List<String>) {
        val existing = if (exportedLog.exists()) exportedLog.readText() + "\n" else ""
        exportedLog.writeText(existing + names.joinToString("\n") + "\n")
    }

    private fun countUnexported(): Int {
        val done = getExportedSet()
        return filesDir.listFiles()?.count {
            (it.name.startsWith("recording_") || it.name.startsWith("capture_"))
                && it.name !in done
        } ?: 0
    }

    private fun refreshExportButton() {
        val n = countUnexported()
        if (n == 0) { btnExport.text = "导出数据"; btnExport.isEnabled = false }
        else { btnExport.text = "导出数据 ($n 份新)"; btnExport.isEnabled = true }
    }

    private fun exportData() {
        try {
            val done = getExportedSet()
            val toExport = mutableListOf<File>()
            filesDir.listFiles()?.forEach { f ->
                if ((f.name.startsWith("recording_") || f.name.startsWith("capture_"))
                    && f.name !in done) {
                    toExport.add(f)
                }
            }
            val calFile = File(filesDir, "calibration.json")
            if (calFile.exists() && calFile.name !in done) toExport.add(calFile)

            if (toExport.isEmpty()) {
                Toast.makeText(this, "没有新数据可导出", Toast.LENGTH_SHORT).show()
                return
            }

            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val relPath = "Download/GazeCapture/$ts"

            var n = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                for (src in toExport) {
                    val mime = if (src.extension == "json") "application/json" else "text/csv"
                    val cv = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, src.name)
                        put(MediaStore.Downloads.MIME_TYPE, mime)
                        put(MediaStore.Downloads.RELATIVE_PATH, "$relPath/")
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                        ?: throw Exception("MediaStore insert 失败: ${src.name}")
                    contentResolver.openOutputStream(uri)?.use { out ->
                        src.inputStream().use { it.copyTo(out) }
                    } ?: throw Exception("无法写入: ${src.name}")
                    n++
                }
            } else {
                val pubDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val destDir = File(pubDir, "GazeCapture/$ts")
                destDir.mkdirs()
                for (src in toExport) {
                    src.copyTo(File(destDir, src.name), true); n++
                }
            }

            // 记录已导出
            markExported(toExport.map { it.name })
            refreshExportButton()
            Toast.makeText(this, "已导出 $n 份至\nDownload/GazeCapture/$ts", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "导出失败: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
