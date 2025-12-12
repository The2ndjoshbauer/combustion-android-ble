package inc.combustion.framework.ble.device

import kotlin.math.pow
import kotlin.math.max

/**
 * V4 Physics Engine: Crank-Nicolson Solver with Evaporative Cooling ("The Stall").
 *
 * @param diffusivity Thermal diffusivity (alpha) - Speed of heat.
 * @param thicknessMeters Total thickness.
 * @param numNodes Number of sensor nodes.
 * @param timeStepSeconds dt.
 * @param waterContentPercent (0.0 - 1.0) Determines how long the stall lasts.
 */
class ThermalSimulator(
    private val diffusivity: Double = 1.4e-7,
    private val thicknessMeters: Double = 0.05,
    private val numNodes: Int = 8,
    private val timeStepSeconds: Double = 1.0,
    private val waterContentPercent: Double = 0.50 // Default 50% water
) {

    private val dx = thicknessMeters / (numNodes - 1)
    private val r = (diffusivity * timeStepSeconds) / (2 * dx.pow(2))
    private val k = 0.5 // Thermal Conductivity approx

    // State Variables
    private var nodeTemperatures = DoubleArray(numNodes) { 20.0 }
    
    // "The Stall" State:
    // We treat moisture as a generic unit (0.0 to 1.0).
    // A high water content meat starts with more moisture "credits".
    private var surfaceMoisture = waterContentPercent * 2.0 // Multiplier for simulation duration

    /**
     * Advances the physics simulation by one time step.
     */
    fun step(ambientTemp: Double, heatTransferCoefficient: Double = 15.0): DoubleArray {
        
        // --- 1. CALCULATE EVAPORATIVE COOLING (THE STALL) ---
        // Evaporation happens significantly above 60°C (140°F)
        val surfaceTemp = nodeTemperatures[0]
        var evaporativeCoolingFlux = 0.0

        if (surfaceTemp > 60.0 && surfaceMoisture > 0) {
            // The hotter it is, the faster it evaporates (driving force)
            val evaporationRate = (surfaceTemp - 60.0) * 0.0005
            
            // Deplete the moisture "tank"
            surfaceMoisture -= evaporationRate * timeStepSeconds
            surfaceMoisture = max(0.0, surfaceMoisture) // Clamp to 0

            // Physics: Evaporation removes heat energy (Latent Heat of Vaporization)
            // We simulate this by reducing the effective temperature driving the surface
            evaporativeCoolingFlux = evaporationRate * 2500.0 // Arbitrary latent heat factor for sim
        }

        // --- 2. CRANK-NICOLSON SOLVER ---
        val n = numNodes
        val a = DoubleArray(n)
        val b = DoubleArray(n)
        val c = DoubleArray(n)
        val d = DoubleArray(n)

        // Interior Nodes
        for (i in 1 until n - 1) {
            a[i] = -r
            b[i] = 1 + 2 * r
            c[i] = -r
            d[i] = r * nodeTemperatures[i - 1] + (1 - 2 * r) * nodeTemperatures[i] + r * nodeTemperatures[i + 1]
        }

        // Boundary: Surface (Index 0) - Convection MINUS Evaporation
        val beta = (heatTransferCoefficient * dx) / k
        b[0] = 1 + 2 * r * (1 + beta)
        c[0] = -2 * r
        
        // Apply the cooling flux here: effectively lowering the 'ambientTemp' seen by the surface
        val effectiveAmbient = ambientTemp - evaporativeCoolingFlux
        d[0] = nodeTemperatures[0] + 2 * r * ((1 - beta) * nodeTemperatures[0] + 2 * beta * effectiveAmbient)

        // Boundary: Core (Index n-1) - Symmetry
        a[n - 1] = -2 * r
        b[n - 1] = 1 + 2 * r
        d[n - 1] = nodeTemperatures[n - 1] + r * nodeTemperatures[n - 2]

        // Solve
        nodeTemperatures = thomasAlgorithm(a, b, c, d)
        return nodeTemperatures
    }

    private fun thomasAlgorithm(a: DoubleArray, b: DoubleArray, c: DoubleArray, d: DoubleArray): DoubleArray {
        val n = d.size
        val cPrime = DoubleArray(n)
        val dPrime = DoubleArray(n)
        val result = DoubleArray(n)

        cPrime[0] = c[0] / b[0]
        dPrime[0] = d[0] / b[0]

        for (i in 1 until n) {
            val temp = b[i] - a[i] * cPrime[i - 1]
            if (i < n - 1) cPrime[i] = c[i] / temp
            dPrime[i] = (d[i] - a[i] * dPrime[i - 1]) / temp
        }

        result[n - 1] = dPrime[n - 1]
        for (i in n - 2 downTo 0) {
            result[i] = dPrime[i] - cPrime[i] * result[i + 1]
        }
        return result
    }
}