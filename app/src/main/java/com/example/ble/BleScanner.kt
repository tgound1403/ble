package com.example.ble

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.annotation.RequiresPermission

class BleScanner(
    private val context: Context,
    private val onDeviceFound: (BluetoothDevice, Int) -> Unit,
    private val onScanProgress: (Int, Int) -> Unit = { _, _ -> }
) {
    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager
    private val bluetoothAdapter = bluetoothManager.adapter
    private val scanner = bluetoothAdapter?.bluetoothLeScanner

    private var scanCallbackInternal: ScanCallback? = null

    // Constants
    private val MIN_RSSI = -100 // Allow all signal strengths
    private val MAX_SCAN_RETRY = 3
    private var scanRetryCount = 0

    private fun hasBluetoothScanPermission(): Boolean {
        return ActivityCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_SCAN
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun createScanCallback(): ScanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            // Check permission before accessing device info
            if (!hasBluetoothScanPermission()) {
                Log.w("BLE_SCANNER", "Missing BLUETOOTH_SCAN permission")
                return
            }

            try {
                val device = result.device
                val rssi = result.rssi

                // Skip devices with very weak signal (optional)
                if (rssi < MIN_RSSI) {
                    return
                }

                // Get device name (use address if no name)
                val deviceName = device.name
                deviceName?.takeIf { it.isNotBlank() }?.let {

                    // Log all discovered devices
                    Log.d(
                        "BLE_SCANNER",
                        "Device: $deviceName | RSSI: $rssi | MAC: ${device.address}"
                    )

                    // Report ALL devices (no filtering)
                    onDeviceFound(device, rssi)
                }

            } catch (e: SecurityException) {
                Log.e("BLE_SCANNER", "SecurityException: ${e.message}")
            }
        }

        override fun onBatchScanResults(results: List<ScanResult>) {
            if (!hasBluetoothScanPermission()) {
                return
            }

            try {
                results.forEach { result ->
                    val device = result.device
                    val rssi = result.rssi
                    val deviceName = device.name
                    deviceName.takeIf { it.isNotBlank() }?.let {
                        Log.d(
                            "BLE_SCANNER",
                            "Batch: $deviceName | RSSI: $rssi | MAC: ${device.address}"
                        )
                        onDeviceFound(device, rssi)
                    }
                }
            } catch (e: SecurityException) {
                Log.e("BLE_SCANNER", "SecurityException: ${e.message}")
            }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.e("BLE_SCANNER", "Scan failed with error: $errorCode")
            onScanProgress(scanRetryCount, MAX_SCAN_RETRY)

            if (scanRetryCount < MAX_SCAN_RETRY) {
                scanRetryCount++
                Log.w("BLE_SCANNER", "Retrying scan... ($scanRetryCount/$MAX_SCAN_RETRY)")
                startScanning()
            } else {
                Log.e("BLE_SCANNER", "Max retries reached, giving up")
            }
        }
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_SCAN)
    fun startScanning() {
        // Check Bluetooth adapter
        if (bluetoothAdapter == null) {
            Log.e("BLE_SCANNER", "Bluetooth adapter is null")
            return
        }

        if (!bluetoothAdapter.isEnabled) {
            Log.e("BLE_SCANNER", "Bluetooth is disabled")
            return
        }

        if (scanner == null) {
            Log.e("BLE_SCANNER", "BluetoothLeScanner is null")
            return
        }

        // Check permission explicitly
        if (!hasBluetoothScanPermission()) {
            Log.e("BLE_SCANNER", "BLUETOOTH_SCAN permission not granted")
            return
        }

        scanRetryCount = 0
        scanCallbackInternal = createScanCallback()

        // No filters - show all devices
        val filters = listOf(ScanFilter.Builder().build())

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setReportDelay(0)
            .build()

        try {
            scanner.startScan(filters, settings, scanCallbackInternal)
            Log.d("BLE_SCANNER", "Started scanning - showing ALL devices")
        } catch (e: SecurityException) {
            Log.e("BLE_SCANNER", "SecurityException when starting scan: ${e.message}")
        }
    }

    fun stopScanning() {
        if (!hasBluetoothScanPermission()) {
            Log.w("BLE_SCANNER", "No permission to stop scan")
            scanCallbackInternal = null
            return
        }

        try {
            scanCallbackInternal?.let {
                scanner?.stopScan(it)
            }
            Log.d("BLE_SCANNER", "Stopped scanning")
        } catch (e: SecurityException) {
            Log.e("BLE_SCANNER", "SecurityException when stopping scan: ${e.message}")
        } finally {
            scanCallbackInternal = null
        }
    }

    fun isScanning(): Boolean = scanner != null && scanCallbackInternal != null
}