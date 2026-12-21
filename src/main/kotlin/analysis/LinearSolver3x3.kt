package Shinigami.analysis

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sign
import kotlin.math.sqrt

data class MotorSurfaceModel(
    val alpha: Double,
    val beta: Double,
    val gamma: Double,
    val vMax: Double,
    val omegaMax: Double
) {
    fun quadraticForm(dAlpha: Double, dBeta: Double, dGamma: Double): Double {
        return (1.0 / 3.0) * dAlpha * dAlpha * vMax * vMax +
               (1.0 / 3.0) * dBeta * dBeta * omegaMax * omegaMax +
               dBeta * dGamma * omegaMax +
               dGamma * dGamma
    }

    fun driftScoreAgainst(baseline: MotorSurfaceModel): Double {
        val qBase = baseline.quadraticForm(baseline.alpha, baseline.beta, baseline.gamma)
        if (qBase <= 1e-12) return 0.0
        val qDiff = baseline.quadraticForm(
            alpha - baseline.alpha,
            beta - baseline.beta,
            gamma - baseline.gamma
        )
        return 100.0 * sqrt(max(0.0, qDiff)) / sqrt(qBase)
    }
}

object LinearSolver3x3 {
    /**
     * Fits I(V, w) = alpha*V + beta*w + gamma*sgn(w) via (X^T X + lambda I)^-1 X^T y
     */
    fun fitMotorSurface(
        voltages: List<Double>,
        velocities: List<Double>,
        currents: List<Double>,
        lambda: Double = 1e-4
    ): MotorSurfaceModel? {
        if (voltages.size < 5) return null

        // Symmetric 3x3 normal matrix A = X^T X + lambda I, and RHS b = X^T y
        var a00 = lambda; var a01 = 0.0;    var a02 = 0.0
        var a11 = lambda; var a12 = 0.0
        var a22 = lambda

        var b0 = 0.0; var b1 = 0.0; var b2 = 0.0
        var vMax = 0.0
        var wMax = 0.0

        for (i in voltages.indices) {
            val v = voltages[i]
            val w = velocities[i]
            val s = sign(w)
            val y = currents[i]

            vMax = max(vMax, abs(v))
            wMax = max(wMax, abs(w))

            a00 += v * v; a01 += v * w; a02 += v * s
            a11 += w * w; a12 += w * s
            a22 += s * s

            b0 += v * y
            b1 += w * y
            b2 += s * y
        }

        val m = arrayOf(
            doubleArrayOf(a00, a01, a02, b0),
            doubleArrayOf(a01, a11, a12, b1),
            doubleArrayOf(a02, a12, a22, b2)
        )

        // Gaussian elimination with partial pivoting
        for (col in 0 until 3) {
            var pivot = col
            for (row in col + 1 until 3) {
                if (abs(m[row][col]) > abs(m[pivot][col])) pivot = row
            }
            if (abs(m[pivot][col]) < 1e-12) return null
            val tmp = m[col]; m[col] = m[pivot]; m[pivot] = tmp

            val div = m[col][col]
            for (c in col..3) m[col][c] /= div

            for (row in 0 until 3) {
                if (row != col) {
                    val factor = m[row][col]
                    for (c in col..3) m[row][c] -= factor * m[col][c]
                }
            }
        }

        return MotorSurfaceModel(
            alpha = m[0][3],
            beta = m[1][3],
            gamma = m[2][3],
            vMax = vMax,
            omegaMax = wMax
        )
    }
}
