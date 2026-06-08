package com.example.gazev2.calibration

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.*

/** B3 instrumented test: Kotlin KRR vs B2 Python 参考值, 运行在设备上 */
@RunWith(AndroidJUnit4::class)
class KernelRidgeRegressionTest {
    // B2 Python 的输入数据 (np.random.seed(42))
    private val px = doubleArrayOf(-4.0, -4.0, -4.0, 0.0, 0.0, 0.0, 4.0, 4.0, 4.0)
    private val py = doubleArrayOf(-3.0, 0.0, 3.0, -3.0, 0.0, 3.0, -3.0, 0.0, 3.0)
    private val sx = doubleArrayOf(
        1.4099342830602245e+02, 1.3972347139765762e+02, 1.4129537707620139e+02,
        5.4304605971281603e+02, 5.3953169325055330e+02, 5.3953172608610168e+02,
        9.4315842563101478e+02, 9.4153486945830582e+02, 9.3906105122813005e+02)
    private val sy = doubleArrayOf(
        9.0108512008717196e+02, 1.1990731646143752e+03, 1.4990685404928595e+03,
        9.0048392454313205e+02, 1.1961734395106844e+03, 1.4965501643349739e+03,
        8.9887542494151808e+02, 1.1979743377593311e+03, 1.5006284946651906e+03)
    // Python参考值
    private val refGamma = 4.0000000000000001e-02
    private val refLambda = 1.0000000000000000e-02
    private val refAx = doubleArrayOf(
        4.6181021604070565e+01, -8.4528461925799530e+00, 4.9095406164991722e+01,
        7.7742910922862251e+01, -8.6915423962957405e+01, 7.3369791698601730e+01,
        9.8785132296344409e+02, -4.4440368611975140e+02, 9.8460490785260470e+02)
    private val refAy = doubleArrayOf(
        8.0224280137023891e+02, -5.0867027078113870e+02, 1.5005110326494685e+03,
        1.3529289020307908e+02, -1.7697056694280130e+02, 1.7672325786462471e+02,
        8.0125366733587418e+02, -5.1212654730103623e+02, 1.5048009048093043e+03)
    private val refLoo = doubleArrayOf(
        2.3594844489587646e+02, 8.4262081876447709e+01, 4.4082320650448241e+02,
        3.4552085319975568e+01, 2.4937736031341853e+01, 4.2370782015647116e+01,
        3.7347632133919274e+02, 1.1230661978902563e+02, 5.2802485758840089e+02)

    @Test
    fun krrMatchesPythonReference() {
        val krr = KernelRidgeRegression()
        krr.fit(px, py, sx, sy)

        // 测试1: gamma, lambda对齐
        assertEquals(refGamma, krr.gamma, 1e-15)
        assertEquals(refLambda, krr.lambda, 1e-15)

        // 测试2: alpha系数对齐 (门槛 < 1e-6)
        val ax = krr.getAlphaX(); val ay = krr.getAlphaY()
        for (i in 0..8) {
            assertEquals("ax[$i]", refAx[i], ax[i], 1e-6)
            assertEquals("ay[$i]", refAy[i], ay[i], 1e-6)
        }

        // 测试3: 预测对齐 — predict() 输出与手工核求和一致
        for (i in 0..8) {
            val (predX, predY) = krr.predict(px[i], py[i])
            val expectX = (0..8).sumOf { j -> ax[j] *
                exp(-krr.gamma * ((px[j]-px[i]).pow(2)+(py[j]-py[i]).pow(2))) }
            val expectY = (0..8).sumOf { j -> ay[j] *
                exp(-krr.gamma * ((px[j]-px[i]).pow(2)+(py[j]-py[i]).pow(2))) }
            assertEquals("predX[$i]", expectX, predX, 1e-6)
            assertEquals("predY[$i]", expectY, predY, 1e-6)
        }

        // 测试4: LOO残差对齐
        val loo = krr.computeLoo()
        for (i in 0..8) {
            assertEquals("loo[$i]", refLoo[i], loo[i], 1e-6)
        }
    }

    @Test
    fun nanInfInputThrows() {
        val krr = KernelRidgeRegression()
        val bad = doubleArrayOf(0.0, Double.NaN, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        try {
            krr.fit(bad, py, sx, sy)
            fail("应该抛出KrrFitException")
        } catch (e: KrrFitException) {
            assertTrue(e.message?.contains("NaN") == true)
        }
    }

    @Test
    fun singularMatrixThrows() {
        val krr = KernelRidgeRegression()
        // 所有点相同 → 距离全0 → K全1 → 奇异
        val same = DoubleArray(9) { 0.0 }
        try {
            krr.fit(same, same, sx, sy)
            fail("应该抛出KrrFitException")
        } catch (e: KrrFitException) {
            // 预期：矩阵奇异
        }
    }
}
