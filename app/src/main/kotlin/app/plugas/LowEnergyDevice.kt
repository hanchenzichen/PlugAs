// SPDX-License-Identifier: GPL-3.0-only
package app.plugas

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.ParcelUuid
import app.plugas.core.LowEnergy
import app.plugas.core.NumberedReport
import app.plugas.core.PlugError
import app.plugas.core.PlugException
import app.plugas.ui.SinceApi
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * A keyboard over Bluetooth Low Energy, out of parts that Android gives to every app. The phone calls out
 * that it is there, the other end comes and pairs, and whoever listens first is served until it goes.
 *
 * Tried only against a stand-in for Android's Bluetooth.
 */
@SuppressLint("MissingPermission") // BluetoothLink asks first and catches a refusal.
class LowEnergyDevice(private val app: Context, private val adapter: BluetoothAdapter, private val end: End) {
    interface End {
        fun arrived(host: BluetoothDevice)
        fun left()
        fun lights(bits: Int)

        /** Bluetooth was switched off. */
        fun gone()
        fun log(line: String)
    }

    @Volatile private var server: BluetoothGattServer? = null
    @Volatile private var host: BluetoothDevice? = null
    private val inputs = ConcurrentHashMap<Int, BluetoothGattCharacteristic>()
    private var output: BluetoothGattCharacteristic? = null
    private val values = ConcurrentHashMap<BluetoothGattCharacteristic, ByteArray>()

    /** Which reports each one wants to be told, by address. Only for as long as the device is plugged in. */
    private val wants = ConcurrentHashMap<String, MutableSet<Int>>()

    /** One that was served before. It may rely on us to remember what it wanted. */
    @Volatile private var expected = ""
    @Volatile private var added: CompletableFuture<Boolean>? = null

    /** Android takes the next report only after it has got rid of the last one. */
    private val free = Semaphore(1)
    @Volatile private var named = true

    fun open() {
        val manager = app.getSystemService(BluetoothManager::class.java)
        val s = manager?.openGattServer(app, callback) ?: throw PlugException(PlugError.BLUETOOTH_REFUSED, "low energy: no server")
        server = s
        app.registerReceiver(switched, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        for (service in LowEnergy.services(battery())) {
            val answer = CompletableFuture<Boolean>()
            added = answer
            val ok = s.addService(build(service)) && try {
                answer.get(SECONDS, TimeUnit.SECONDS)
            } catch (_: Exception) {
                false
            }
            if (!ok) throw PlugException(PlugError.BLUETOOTH_REFUSED, "low energy: service %04x refused".format(service.uuid))
        }
        callOut()
    }

    private fun battery() = app.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100

    private fun build(from: LowEnergy.Service): BluetoothGattService {
        val service = BluetoothGattService(uuid(from.uuid), BluetoothGattService.SERVICE_TYPE_PRIMARY)
        for (e in from.entries) {
            var can = BluetoothGattCharacteristic.PROPERTY_READ
            var may = BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED
            if (e.told) can = can or BluetoothGattCharacteristic.PROPERTY_NOTIFY
            if (e.written) {
                can = can or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
                if (!e.inward) can = can or BluetoothGattCharacteristic.PROPERTY_WRITE
                may = may or BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED
            }
            val c = BluetoothGattCharacteristic(uuid(e.uuid), can, may)
            values[c] = e.value
            if (e.told) {
                c.addDescriptor(BluetoothGattDescriptor(uuid(LowEnergy.SUBSCRIPTION), BluetoothGattDescriptor.PERMISSION_READ_ENCRYPTED or BluetoothGattDescriptor.PERMISSION_WRITE_ENCRYPTED))
            }
            if (e.uuid == LowEnergy.REPORT) {
                c.addDescriptor(BluetoothGattDescriptor(uuid(LowEnergy.REPORT_REFERENCE), BluetoothGattDescriptor.PERMISSION_READ_ENCRYPTED))
                if (e.inward) inputs[e.report] = c else output = c
            }
            service.addCharacteristic(c)
        }
        return service
    }

    private fun callOut() {
        val settings = AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY).setConnectable(true).setTimeout(0).build()
        val what = AdvertiseData.Builder().addServiceUuid(ParcelUuid(uuid(LowEnergy.HID))).build()
        val who = AdvertiseData.Builder().setIncludeDeviceName(named).build()
        val a = adapter.bluetoothLeAdvertiser ?: throw PlugException(PlugError.BLUETOOTH_REFUSED, "low energy: can't call out")
        a.startAdvertising(settings, what, who, calling)
    }

    private fun hush() = try {
        adapter.bluetoothLeAdvertiser?.stopAdvertising(calling)
    } catch (e: IllegalStateException) {
        // Bluetooth is off already.
        end.log("low energy: ${e.message}")
    }

    /** The one at [address] was here before. */
    fun expect(address: String) {
        expected = address
    }

    /** False if it was not taken. Waits for the one before. */
    @Suppress("DEPRECATION")
    fun deliver(report: NumberedReport): Boolean {
        val to = host ?: return false
        val s = server ?: return false
        val c = inputs[report.id] ?: return true
        // Not everybody has a use for a gamepad.
        if (report.id !in wants[to.address].orEmpty()) return true
        if (!free.tryAcquire(SEND_MS, TimeUnit.MILLISECONDS)) {
            // Its answer got lost, and the next one may do better.
            free.release()
            return false
        }
        val taken = if (Build.VERSION.SDK_INT >= 33) {
            tell(s, to, c, report.data)
        } else {
            c.value = report.data
            s.notifyCharacteristicChanged(to, c, false)
        }
        if (!taken) free.release()
        return taken
    }

    @SinceApi(33)
    private fun tell(s: BluetoothGattServer, to: BluetoothDevice, c: BluetoothGattCharacteristic, data: ByteArray) =
        s.notifyCharacteristicChanged(to, c, false, data) == BluetoothStatusCodes.SUCCESS

    fun close() {
        val s = server ?: return
        server = null
        app.unregisterReceiver(switched)
        hush()
        host?.let { s.cancelConnection(it) }
        host = null
        s.clearServices()
        s.close()
    }

    private val switched = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val now = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            if (server != null && (now == BluetoothAdapter.STATE_TURNING_OFF || now == BluetoothAdapter.STATE_OFF)) end.gone()
        }
    }

    private val calling = object : AdvertiseCallback() {
        override fun onStartFailure(code: Int) {
            end.log("low energy: calling out failed, $code")
            // A long name doesn't fit into the few bytes there are.
            if (code == ADVERTISE_FAILED_DATA_TOO_LARGE && named) {
                named = false
                callOut()
            }
        }
    }

    /** Android lets nobody get this far without encryption, so [d] is paired. */
    private fun paired(d: BluetoothDevice) {
        if (host != null || server == null) return
        val known = d.address == expected
        val w = wants.getOrPut(d.address) { ConcurrentHashMap.newKeySet<Int>().apply { if (known) addAll(inputs.keys) } }
        if (w.none { it != BATTERY }) return
        host = d
        free.drainPermits()
        free.release()
        hush()
        end.arrived(d)
    }

    private val callback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            added?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        /** Every device that the phone is connected to shows up here, watches and headphones too. Only ours count. */
        override fun onConnectionStateChange(d: BluetoothDevice, status: Int, state: Int) {
            if (state != BluetoothProfile.STATE_DISCONNECTED || d != host) return
            host = null
            free.drainPermits()
            free.release()
            // It keeps its pairing, so next time what it wanted still holds.
            expected = d.address
            end.left()
            if (server != null) callOut()
        }

        override fun onNotificationSent(d: BluetoothDevice, status: Int) {
            if (free.availablePermits() == 0) free.release()
        }

        private fun answer(d: BluetoothDevice, id: Int, offset: Int, value: ByteArray?) {
            val part = value?.let { LowEnergy.from(it, offset) }
            server?.sendResponse(d, id, if (part != null) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_INVALID_OFFSET, offset, part)
        }

        override fun onCharacteristicReadRequest(d: BluetoothDevice, id: Int, offset: Int, c: BluetoothGattCharacteristic) {
            paired(d)
            answer(d, id, offset, values[c])
        }

        override fun onDescriptorReadRequest(d: BluetoothDevice, id: Int, offset: Int, x: BluetoothGattDescriptor) {
            paired(d)
            answer(d, id, offset, if (x.uuid == uuid(LowEnergy.SUBSCRIPTION)) {
                byteArrayOf(if (number(x.characteristic) in wants[d.address].orEmpty()) 1 else 0, 0)
            } else {
                byteArrayOf(number(x.characteristic).toByte(), if (x.characteristic === output) 2 else 1)
            })
        }

        /** What is in the battery is no report, and has a number of its own here. */
        private fun number(c: BluetoothGattCharacteristic) = if (c === output) output?.let { KEYBOARD } ?: 0 else inputs.entries.firstOrNull { it.value === c }?.key ?: BATTERY

        override fun onDescriptorWriteRequest(d: BluetoothDevice, id: Int, x: BluetoothGattDescriptor, prepared: Boolean, response: Boolean, offset: Int, value: ByteArray?) {
            val fine = !prepared && offset == 0 && value?.size == 2 && x.uuid == uuid(LowEnergy.SUBSCRIPTION)
            if (fine) {
                val w = wants.getOrPut(d.address) { ConcurrentHashMap.newKeySet() }
                val n = number(x.characteristic)
                if (value!![0].toInt() and 1 != 0) w.add(n) else w.remove(n)
            }
            if (response) server?.sendResponse(d, id, if (fine) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset, null)
            if (fine && wants[d.address].orEmpty().any { it != BATTERY }) paired(d)
        }

        override fun onCharacteristicWriteRequest(d: BluetoothDevice, id: Int, c: BluetoothGattCharacteristic, prepared: Boolean, response: Boolean, offset: Int, value: ByteArray?) {
            paired(d)
            val fine = !prepared && offset == 0 && value != null && value.size in 1..8
            if (response) server?.sendResponse(d, id, if (fine) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset, null)
            if (fine && c === output && d == host) end.lights(value!![0].toInt())
        }

        /** Long writes were refused piece by piece, so there is nothing to finish. */
        override fun onExecuteWrite(d: BluetoothDevice, id: Int, execute: Boolean) {
            server?.sendResponse(d, id, BluetoothGatt.GATT_SUCCESS, 0, null)
        }
    }

    companion object {
        private const val SECONDS = 4L
        private const val SEND_MS = 500L
        private const val KEYBOARD = 1
        private const val BATTERY = -1

        fun uuid(short: Int): UUID = UUID.fromString("%08x-0000-1000-8000-00805f9b34fb".format(short))

        /** Whether this phone can call out at all. Bluetooth has to be on for that. */
        fun possible(adapter: BluetoothAdapter): Boolean = adapter.isMultipleAdvertisementSupported && adapter.bluetoothLeAdvertiser != null
    }
}
