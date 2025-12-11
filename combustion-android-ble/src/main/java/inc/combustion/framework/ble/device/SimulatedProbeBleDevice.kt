/*
 * Project: Combustion Inc. Android Framework
 * File: SimulatedProbeBleDevice.kt
 * Author: http://github.com/miwright2
 *
 * MIT License
 *
 * Copyright (c) 2023. Combustion Inc.
 */

package inc.combustion.framework.ble.device

import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import inc.combustion.framework.ble.ProbeStatus
import inc.combustion.framework.ble.scanning.CombustionAdvertisingData
import inc.combustion.framework.ble.uart.LogResponse
import inc.combustion.framework.service.*
import kotlinx.coroutines.launch
import kotlin.concurrent.fixedRateTimer
import kotlin.random.Random

internal class SimulatedProbeBleDevice(
    private val owner: LifecycleOwner,
    override val mac: String = "%02X:%02X:%02X:%02X:%02X:%02X".format(
        Random.nextBytes(1).first(), Random.nextBytes(1).first(), Random.nextBytes(1).first(),
        Random.nextBytes(1).first(), Random.nextBytes(1).first(), Random.nextBytes(1).first()
    ),
    override val id: DeviceID = mac,
    override val probeSerialNumber: String = "%08X".format(Random.nextInt()),
    override val linkId: LinkID = probeSerialNumber + "_" + mac,
    override val hopCount: UInt = 0u,
    override val isInRange: Boolean = true,
    override val isConnectable: Boolean = true,
    override var isInDfuMode: Boolean = false,
    override val productType: CombustionProductType = CombustionProductType.PROBE,
    override var advertisement: CombustionAdvertisingData? = randomAdvertisement(
        mac, productType, probeSerialNumber, hopCount, ProbeID.ID1, ProbeColor.COLOR1
    ),
    var shouldConnect: Boolean = false
) : ProbeBleDeviceBase() {

    companion object {
        fun randomRSSI(): Int {
            return Random.nextInt(-80, -40)
        }

        fun randomAdvertisement(
            mac: String,
            productType: CombustionProductType,
            probeSerialNumber: String,
            hopCount: UInt,
            probeID: ProbeID,
            probeColor: ProbeColor
        ) : CombustionAdvertisingData {
            return CombustionAdvertisingData(
                mac, "CP", randomRSSI(), productType, true, probeSerialNumber,
                ProbeTemperatures(listOf(20.0, 21.0, 22.0, 23.0, 24.0, 25.0, 26.0, 27.0)),
                probeID, probeColor, ProbeMode.NORMAL, ProbeBatteryStatus.OK,
                ProbeVirtualSensors.DEFAULT, hopCount,
            )
        }
    }

    private var maxSequence = 0u
    
    // --- STATE VARIABLES ---
    private var simCoreTemp = 20.0
    private var simSurfaceTemp = 25.0
    private var simAmbientTemp = 120.0 
    
    // NEW: Allow the user to set these!
    private var simTargetTemp = 0.0 // Start at 0 (No target)
    private var simPredictionState = ProbePredictionState.PREDICTING // Force "Inserted" state
    private var simPredictionMode = ProbePredictionMode.TIME_TO_REMOVAL
    // -----------------------

    private var observeAdvertisingCallback: (suspend (advertisement: CombustionAdvertisingData) -> Unit)? = null
    private var observeRemoteRssiCallback: (suspend (rssi: Int) -> Unit)? = null
    private var observeConnectionStateCallback: (suspend (newConnectionState: DeviceConnectionState) -> Unit)? = null
    private var observeStatusUpdatesCallback: (suspend (status: ProbeStatus) -> Unit)? = null

    override var rssi: Int = randomRSSI()
        private set
    override var connectionState: DeviceConnectionState = DeviceConnectionState.ADVERTISING_CONNECTABLE
        private set
    override var isConnected: Boolean = false
        private set
    override var isDisconnected: Boolean = true
        private set
    override var deviceInfoSerialNumber: String? = null
        private set
    override var deviceInfoFirmwareVersion: FirmwareVersion? = null
        private set
    override var deviceInfoHardwareRevision: String? = null
        private set
    override var deviceInfoModelInformation: ModelInformation? = null
        private set

    private var probeID = ProbeID.ID1
    private var probeColor = ProbeColor.COLOR1

    init {
        fixedRateTimer(name = "SimAdvertising", initialDelay = 1000, period = 1000) {
            owner.lifecycleScope.launch {
                observeAdvertisingCallback?.let {
                    if(!isConnected) {
                        it(randomAdvertisement(mac, productType, probeSerialNumber, hopCount, probeID, probeColor))
                    }
                }
                observeRemoteRssiCallback?.let { it(randomRSSI()) }
            }
        }

        fixedRateTimer(name = "SimStatusNotifications", initialDelay = 1000, period = 1000) {
            owner.lifecycleScope.launch {
                maxSequence += 1u
                
                if (simCoreTemp < 95.0) simCoreTemp += 0.1
                if (simSurfaceTemp < simAmbientTemp - 10) simSurfaceTemp += 0.2

                observeStatusUpdatesCallback?.let {
                    if(isConnected) {
                        it(
                            ProbeStatus(
                                0u, maxSequence,
                                ProbeTemperatures(listOf(
                                    simCoreTemp, simCoreTemp + 2, simCoreTemp + 5, simCoreTemp + 10,
                                    simCoreTemp + 20, simCoreTemp + 40, simSurfaceTemp, simAmbientTemp
                                )),
                                probeID, probeColor, ProbeMode.NORMAL, ProbeBatteryStatus.OK,
                                ProbeVirtualSensors.DEFAULT,
                                // DYNAMIC STATUS
                                PredictionStatus(
                                    simPredictionState, 
                                    simPredictionMode, 
                                    ProbePredictionType.NONE, // Fixed: Use NONE to be safe
                                    simTargetTemp, 20.0, 600u, simCoreTemp
                                )
                            )
                        )
                    }
                }
            }
        }
    }

    // --- INTERACTIVE FUNCTIONS (The "Smart" Part) ---

    // This is called when you click "Set" in the app
    override fun sendSetPrediction(setPointTemperatureC: Double, mode: ProbePredictionMode, callback: ((Boolean, Any?) -> Unit)?) {
        // 1. Save the target the user entered
        simTargetTemp = setPointTemperatureC
        simPredictionMode = mode
        // 2. Ensure state is active
        simPredictionState = ProbePredictionState.PREDICTING 
        
        // 3. Tell the app "Success"
        callback?.let { it(true, null) }
    }

    override fun sendSetProbeColor(color: ProbeColor, callback: ((Boolean, Any?) -> Unit)?) {
        probeColor = color
        callback?.let { it(true, null) }
    }

    override fun sendSetProbeID(id: ProbeID, callback: ((Boolean, Any?) -> Unit)?) {
        probeID = id
        callback?.let { it(true, null) }
    }
    
    // ----------------------------------------------

    override fun connect() {
        isDisconnected = false
        isConnected = true
        connectionState = DeviceConnectionState.CONNECTED
        deviceInfoSerialNumber = probeSerialNumber
        deviceInfoFirmwareVersion = FirmwareVersion(1, 2, 3, null, null)
        deviceInfoHardwareRevision = "v2.3.4"
        deviceInfoModelInformation = ModelInformation("ABCDEF", "98765")
        observeConnectionStateCallback?.let {
            owner.lifecycleScope.launch { it(connectionState) }
        }
        publishConnectionState()
    }

    override fun disconnect() {
        isDisconnected = true
        isConnected = false
        deviceInfoSerialNumber = null
        deviceInfoFirmwareVersion = null
        deviceInfoHardwareRevision = null
        deviceInfoModelInformation = null
        connectionState = DeviceConnectionState.ADVERTISING_CONNECTABLE
        publishConnectionState()
    }

    override fun observeAdvertisingPackets(
        serialNumberFilter: String, macFilter: String,
        callback: (suspend (advertisement: CombustionAdvertisingData) -> Unit)?
    ) {
        observeAdvertisingCallback = callback
    }

    override fun observeRemoteRssi(callback: (suspend (rssi: Int) -> Unit)?) {
        observeRemoteRssiCallback = callback
    }

    override fun observeOutOfRange(timeout: Long, callback: (suspend () -> Unit)?) { }

    override fun observeConnectionState(callback: (suspend (newConnectionState: DeviceConnectionState) -> Unit)?) {
        observeConnectionStateCallback = callback
        publishConnectionState()
    }

    override suspend fun readSerialNumber() { }
    override suspend fun readFirmwareVersion() { }
    override suspend fun readHardwareRevision() { }
    override suspend fun readModelInformation() { }

    override fun observeProbeStatusUpdates(callback: (suspend (status: ProbeStatus) -> Unit)?) {
        observeStatusUpdatesCallback = callback
    }

    override fun sendSessionInformationRequest(callback: ((Boolean, Any?) -> Unit)?) {
        val sessionInformation = SessionInformation(0x12345678u, 5000u)
        callback?.let { it(true, sessionInformation) }
    }

    // Removed the duplicate sendSetPrediction function from here!

    override fun sendLogRequest(minSequence: UInt, maxSequence: UInt, callback: (suspend (LogResponse) -> Unit)?) { }

    private fun publishConnectionState() {
        observeConnectionStateCallback?.let {
            owner.lifecycleScope.launch { it(connectionState) }
        }
    }
}