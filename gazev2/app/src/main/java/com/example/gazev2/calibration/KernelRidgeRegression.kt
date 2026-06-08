package com.example.gazev2.calibration

import kotlin.math.*

/** KRR校准核心 — Gauss-Jordan求逆, 无外部矩阵库依赖 */
class KrrFitException(message: String) : Exception(message)

class KernelRidgeRegression {
    var gamma = 0.0; private set
    var lambda = 0.0; private set
    private lateinit var ax: DoubleArray; private lateinit var ay: DoubleArray
    private lateinit var tp: DoubleArray; private lateinit var tq: DoubleArray
    private lateinit var sx: DoubleArray; private lateinit var sy: DoubleArray
    val isTrained get() = ::ax.isInitialized
    fun getAlphaX() = ax; fun getAlphaY() = ay

    /** 训练: 9点→解KRR，公式按facts.md §1.1-1.2 */
    fun fit(px: DoubleArray, py: DoubleArray, scrX: DoubleArray, scrY: DoubleArray) {
        if (px.size != 9) throw KrrFitException("输入必须为9点，实际${px.size}点")
        for (v in px + py + scrX + scrY) {
            if (!v.isFinite()) throw KrrFitException("输入含NaN/Inf")
        }
        // γ = 1/median(pairwise distance²)
        val ds = DoubleArray(36)
        var k = 0
        for (i in 0..7) {
            for (j in i + 1..8) {
                ds[k++] = (px[i] - px[j]).pow(2) + (py[i] - py[j]).pow(2)
            }
        }
        ds.sort()
        gamma = 1.0 / ds[17]
        // RBF核 K[i,j] = exp(-γ·dist²)
        val K = Array(9) { i ->
            DoubleArray(9) { j ->
                exp(-gamma * ((px[i] - px[j]).pow(2) + (py[i] - py[j]).pow(2)))
            }
        }
        lambda = 0.01 * (0..8).sumOf { K[it][it] } / 9.0
        // 求解 (K+λI)α_x = screen_x, (K+λI)α_y = screen_y
        val A = Array(9) { i ->
            DoubleArray(9) { j -> K[i][j] + if (i == j) lambda else 0.0 }
        }
        ax = gauss(copyM(A), scrX.copyOf())
        ay = gauss(copyM(A), scrY.copyOf())
        for (v in ax + ay) {
            if (!v.isFinite()) throw KrrFitException("矩阵求解出现NaN/Inf")
        }
        tp = px; tq = py; sx = scrX; sy = scrY
    }

    /** 单点推理 → (screen_x_px, screen_y_px) */
    fun predict(px: Double, py: Double): Pair<Double, Double> {
        if (!isTrained) throw KrrFitException("未训练，请先调用fit()")
        var ox = 0.0
        var oy = 0.0
        for (i in tp.indices) {
            val kv = exp(-gamma * ((tp[i] - px).pow(2) + (tq[i] - py).pow(2)))
            ox += ax[i] * kv
            oy += ay[i] * kv
        }
        return ox to oy
    }

    /** LOO残差: 9个逐点误差(px)，与B2 Python对齐 */
    fun computeLoo(): DoubleArray {
        if (!isTrained) throw KrrFitException("未训练，请先调用fit()")
        val e = DoubleArray(9)
        for (i in 0..8) {
            val idx = (0..8).filter { it != i }
            // 局部函数: 8×8核矩阵元素
            fun k8(r: Int, c: Int) = exp(-gamma *
                ((tp[idx[r]] - tp[idx[c]]).pow(2) + (tq[idx[r]] - tq[idx[c]]).pow(2)))
            val K8 = Array(8) { r -> DoubleArray(8) { c -> k8(r, c) } }
            // 构建 (K8+λI) 矩阵（每次调用重建，因gauss会原地修改）
            fun buildA() = Array(8) { r ->
                DoubleArray(8) { c -> K8[r][c] + if (r == c) lambda else 0.0 }
            }
            val axi = gauss(buildA(), idx.map { sx[it] }.toDoubleArray())
            val ayi = gauss(buildA(), idx.map { sy[it] }.toDoubleArray())
            // 核向量: exp(-γ·dist_to_removed_point)
            val di = idx.map { (tp[it] - tp[i]).pow(2) + (tq[it] - tq[i]).pow(2) }
            val ki = di.map { exp(-gamma * it) }
            e[i] = hypot(
                axi.zip(ki).sumOf { (a, kv) -> a * kv } - sx[i],
                ayi.zip(ki).sumOf { (a, kv) -> a * kv } - sy[i])
        }
        return e
    }

    /** Gauss-Jordan消元（带部分主元），A和b原地修改 */
    private fun gauss(A: Array<DoubleArray>, b: DoubleArray): DoubleArray {
        val n = A.size
        for (col in 0 until n) {
            // 部分主元：找列中绝对值最大行
            var piv = col
            for (row in col + 1 until n) {
                if (abs(A[row][col]) > abs(A[piv][col])) piv = row
            }
            if (piv != col) {
                A[col] = A[piv].also { A[piv] = A[col] }
                b[col] = b[piv].also { b[piv] = b[col] }
            }
            val pv = A[col][col]
            // known limitation: 1e-15阈值可能漏过病态情形，暂不改（见facts.md §5）
            if (!pv.isFinite() || abs(pv) <= 1e-15) {
                throw KrrFitException("矩阵奇异 col=$col pivot=$pv")
            }
            for (j in col until n) A[col][j] /= pv
            b[col] /= pv
            for (row in 0 until n) {
                if (row == col) continue
                val f = A[row][col]
                for (j in col until n) A[row][j] -= f * A[col][j]
                b[row] -= f * b[col]
            }
        }
        return b
    }

    private fun copyM(m: Array<DoubleArray>) = Array(m.size) { m[it].copyOf() }
}
