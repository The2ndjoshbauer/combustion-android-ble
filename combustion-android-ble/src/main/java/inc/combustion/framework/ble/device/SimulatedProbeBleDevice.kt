package inc.combustion.framework.ble.device

import android.util.Log
import inc.combustion.framework.ble.ProbeStatus
import inc.combustion.framework.ble.scanning.CombustionAdvertisingData
import inc.combustion.framework.ble.uart.LogResponse
import inc.combustion.framework.service.*
import kotlinx.coroutines.*
import java.util.*
import kotlin.random.Random

// --- IMPORTS ---
import inc.combustion.framework.service.ProbePredictionMode
import inc.combustion.framework.service.ProbePredictionState
import inc.combustion.framework.service.ProbePredictionType

internal class SimulatedProbeBleDevice(
    override val mac: String = "00:00:00:00:00:00",
    override val probeSerialNumber: String = "SIM-12345",
    override val advertisement: CombustionAdvertisingData? = null
) : ProbeBleDeviceBase() {

    override val id: DeviceID = UUID.randomUUID().toString()
    override val linkId: LinkID = makeLinkId(advertisement)
    
    override val rssi: Int = -40
    override val connectionState: DeviceConnectionState = DeviceConnectionState.CONNECTED
    override val isConnected: Boolean = true
    override val isDisconnected: Boolean = false
    override val isInRange: Boolean = true
    override val isConnectable: Boolean = false
    override var isInDfuMode: Boolean = false

    override var shouldConnect: Boolean = true

    override val deviceInfoSerialNumber: String = "SIM-12345"
    override val deviceInfoFirmwareVersion: FirmwareVersion = FirmwareVersion(1, 2, 3, null) 
    override val deviceInfoHardwareRevision: String = "v1.0"
    override val deviceInfoModelInformation: ModelInformation = ModelInformation("SimProbe", "Lot-1")
    
    override val hopCount: UInt = 0u
    override val productType: CombustionProductType = CombustionProductType.PROBE

    // --- PHYSICS ENGINE ---
    private var currentMaterial = MeatMaterials.BEEF_BRISKET
    private var physics = ThermalSimulator(currentMaterial.diffusivity, 0.04, 8, currentMaterial.waterContentPercent)
    private var ovenTemp = 20.0
    private var targetOvenTemp = 107.0
    private var heatTransferH = 15.0

    // --- PREDICTION MEMORY (Fixes the UI Glitching) ---
    private var currentPrediction = PredictionStatus(
        predictionState = ProbePredictionState.PROBE_NOT_INSERTED,
        predictionMode = ProbePredictionMode.NONE,
        predictionType = ProbePredictionType.NONE,
        setPointTemperature = 0.0,
        heatStartTemperature = 0.0,
        predictionValueSeconds = 0u,
        estimatedCoreTemperature = 0.0
    )

    private var simulationJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.Default + Job())
    private var statusCallback: (suspend (status: ProbeStatus) -> Unit)? = null

    companion object {
        private const val TAG = "SimulatedProbe"
    }

    override fun connect() {
        Log.i(TAG, "Simulated Probe Connected")
        startSimulation()
    }

    override fun disconnect() {
        Log.i(TAG, "Simulated Probe Disconnected")
        simulationJob?.cancel()
    }

    private fun startSimulation() {
        simulationJob?.cancel()
        simulationJob = scope.launch {
            while (isActive) {
                stepPhysics()
                delay(1000L)
            }
        }
    }

    private suspend fun stepPhysics() {
        val newTemps = physics.step(ovenTemp, heatTransferH)
        
        Log.d(TAG, "Physics Step: Core=${newTemps[7]} Surface=${newTemps[0]}")

        try {
            // FIX: Use the stored 'currentPrediction' instead of Random Data
            // We update the 'estimatedCoreTemperature' with real physics data so the graph looks alive
            val livePrediction = currentPrediction.copy(
                estimatedCoreTemperature = newTemps[7] // Use T1 (Tip) as core
            )

            val status = ProbeStatus(
                minSequenceNumber = 0u,
                maxSequenceNumber = 0u,
                temperatures = ProbeTemperatures(
                    values = listOf(
                        newTemps[7], newTemps[6], newTemps[5], newTemps[4],
                        newTemps[3], newTemps[2], newTemps[1], newTemps[0]
                    )
                ),
                id = ProbeID.ID1,
                color = ProbeColor.COLOR1,
                mode = ProbeMode.NORMAL,
                batteryStatus = ProbeBatteryStatus.OK,
                virtualSensors = ProbeVirtualSensors(),
                predictionStatus = livePrediction
            )
            statusCallback?.invoke(status)
        } catch (e: Exception) {
            Log.e(TAG, "Error creating ProbeStatus: ${e.message}")
        }
        
        val noise = (Random.nextDouble() - 0.5) * 2.0
        val actualAmbient = targetOvenTemp + noise
        if (ovenTemp < actualAmbient) ovenTemp += 0.5
        if (ovenTemp > actualAmbient) ovenTemp -= 0.5
    }

    override fun observeProbeStatusUpdates(callback: (suspend (status: ProbeStatus) -> Unit)?) {
        this.statusCallback = callback
    }

    // --- BOILERPLATE OVERRIDES ---
    override fun observeAdvertisingPackets(serialNumberFilter: String, macFilter: String, callback: (suspend (advertisement: CombustionAdvertisingData) -> Unit)?) {}
    override fun observeConnectionState(callback: (suspend (newConnectionState: DeviceConnectionState) -> Unit)?) {}
    override fun observeRemoteRssi(callback: (suspend (rssi: Int) -> Unit)?) {}
    override fun observeOutOfRange(timeout: Long, callback: (suspend () -> Unit)?) {}
    override suspend fun readSerialNumber() {}
    override suspend fun readFirmwareVersion() {}
    override suspend fun readHardwareRevision() {}
    override suspend fun readModelInformation() {}

    override fun sendSessionInformationRequest(callback: ((Boolean, Any?) -> Unit)?) { callback?.invoke(true, null) }
    override fun sendSetProbeColor(color: ProbeColor, callback: ((Boolean, Any?) -> Unit)?) { callback?.invoke(true, null) }
    override fun sendSetProbeID(id: ProbeID, callback: ((Boolean, Any?) -> Unit)?) { callback?.invoke(true, null) }
    
    // --- FIX: Implement the Set Prediction Command ---
    override fun sendSetPrediction(setPointTemperatureC: Double, mode: ProbePredictionMode, callback: ((Boolean, Any?) -> Unit)?) {
        Log.i(TAG, "Setting Prediction: $setPointTemperatureC C, Mode: $mode")
        
        // Update our memory so the next status update reflects this change
        currentPrediction = currentPrediction.copy(
            setPointTemperature = setPointTemperatureC,
            predictionMode = mode,
            predictionState = ProbePredictionState.PREDICTING, // Mock that we are now predicting
            predictionType = ProbePredictionType.REMOVAL
        )
        
        callback?.invoke(true, null)
    }
    
    override fun sendLogRequest(minSequence: UInt, maxSequence: UInt, callback: (suspend (LogResponse) -> Unit)?) {}
    
    fun setMeatType(material: MeatMaterials) {
        currentMaterial = material
        physics = ThermalSimulator(currentMaterial.diffusivity, 0.04, 8, currentMaterial.waterContentPercent)
    }
}