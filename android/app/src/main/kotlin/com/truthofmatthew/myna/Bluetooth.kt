package com.truthofmatthew.myna

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.ParcelUuid
import android.util.Log
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The Bluetooth way to the Mac, for when Wi-Fi can't reach it (docs/PROTOCOL.md, "Bluetooth"): find the Mac's BLE
 * service by its id, read the L2CAP channel number from it, and open that channel. Our own handshake and
 * encryption run on top, as over Wi-Fi.
 */
object Bluetooth {
    private const val TAG = "MynaBluetooth"
    private val PSM = UUID.fromString("ABDD3056-28FA-441D-A470-55A75A52553A") // Apple's L2CAP PSM characteristic

    /** An open channel to the paired Mac, or null if Bluetooth is off, not allowed, or the Mac isn't in range. */
    @SuppressLint("MissingPermission") // checked in allowed()
    fun connect(context: Context, pairing: Pairing): BluetoothSocket? {
        if (!allowed(context)) return null
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        if (!adapter.isEnabled) return null
        val service = runCatching { UUID.fromString(pairing.id) }.getOrNull() ?: return null
        val device = find(adapter.bluetoothLeScanner ?: return null, service) ?: return null
        val psm = readPsm(context, device, service) ?: return null
        return runCatching { device.createInsecureL2capChannel(psm).apply { connect() } }
            .onFailure { Log.i(TAG, "channel $psm: $it") }.getOrNull()
    }

    fun allowed(context: Context) = listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        .all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    @SuppressLint("MissingPermission")
    private fun find(scanner: android.bluetooth.le.BluetoothLeScanner, service: UUID): BluetoothDevice? {
        val found = CountDownLatch(1)
        var device: BluetoothDevice? = null
        val callback = object : ScanCallback() {
            override fun onScanResult(type: Int, result: ScanResult) { device = result.device; found.countDown() }
            override fun onScanFailed(errorCode: Int) { Log.i(TAG, "scan failed: $errorCode"); found.countDown() }
        }
        scanner.startScan(listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(service)).build()),
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
        found.await(6, TimeUnit.SECONDS)
        runCatching { scanner.stopScan(callback) }
        return device
    }

    @SuppressLint("MissingPermission")
    private fun readPsm(context: Context, device: BluetoothDevice, service: UUID): Int? {
        val done = CountDownLatch(1)
        var psm: Int? = null
        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) gatt.discoverServices() else done.countDown()
            }
            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                val characteristic = gatt.getService(service)?.getCharacteristic(PSM)
                if (characteristic == null || !gatt.readCharacteristic(characteristic)) done.countDown()
            }
            override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS && value.size >= 2) psm = (value[0].toInt() and 0xff) or ((value[1].toInt() and 0xff) shl 8)
                done.countDown()
            }
            @Deprecated("Android 12 calls this one")
            override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                @Suppress("DEPRECATION") onCharacteristicRead(gatt, characteristic, characteristic.value ?: ByteArray(0), status)
            }
        }
        val gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        done.await(10, TimeUnit.SECONDS)
        gatt.close()
        return psm
    }
}
