package com.glassmirror

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import java.util.TimeZone
import java.util.UUID

/** Scans for / connects to the ESP32 and serialises GATT writes. */
@SuppressLint("MissingPermission")
class BleController(private val ctx: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private val adapter: BluetoothAdapter? = ctx.getSystemService(BluetoothManager::class.java)?.adapter

    private var gatt: BluetoothGatt? = null
    private var device: BluetoothDevice? = null
    private var scanCb: ScanCallback? = null
    private val chars = HashMap<UUID, BluetoothGattCharacteristic>()
    private val queue = ArrayDeque<Pair<UUID, ByteArray>>()
    private val lock = Any()
    private var busy = false
    private var mtu = 23

    @Volatile private var ready = false
    @Volatile private var wanted = false

    // ------------------------------------------------------------ connect / disconnect
    fun start() {
        val a = adapter
        if (a == null || !a.isEnabled) {
            Hub.conn.value = ConnState.Idle("Bluetooth is off")
            return
        }
        wanted = true
        Prefs.setAutoConnect(true)
        if (gatt != null || scanCb != null) return
        val addr = Prefs.lastAddress()
        if (addr != null) {
            device = a.getRemoteDevice(addr)
            connect(false)
        } else {
            scan()
        }
    }

    fun stop() {
        wanted = false
        Prefs.setAutoConnect(false)
        handler.removeCallbacksAndMessages(null)
        stopScan()
        val g = gatt
        if (g != null) {
            g.disconnect()   // callback closes it
        } else {
            Hub.conn.value = ConnState.Idle()
        }
    }

    private fun scan() {
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            Hub.conn.value = ConnState.Idle("Bluetooth is off")
            return
        }
        stopScan()
        Hub.conn.value = ConnState.Scanning
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                stopScan()
                device = result.device
                connect(false)
            }

            override fun onScanFailed(errorCode: Int) {
                scanCb = null
                Hub.conn.value = ConnState.Idle("Scan failed ($errorCode)")
            }
        }
        scanCb = cb
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(Proto.SERVICE)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(listOf(filter), settings, cb)
        handler.postDelayed({
            if (scanCb != null) {
                stopScan()
                Hub.conn.value = ConnState.Idle("Not found. Is the ESP32 powered?")
            }
        }, 15000)
    }

    private fun stopScan() {
        val cb = scanCb ?: return
        scanCb = null
        try {
            adapter?.bluetoothLeScanner?.stopScan(cb)
        } catch (_: Exception) {
        }
    }

    private fun connect(auto: Boolean) {
        val d = device ?: return
        Hub.conn.value = if (auto) ConnState.Reconnecting else ConnState.Connecting
        gatt?.close()
        gatt = d.connectGatt(ctx, auto, callback, BluetoothDevice.TRANSPORT_LE)
    }

    // ------------------------------------------------------------ GATT callbacks
    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                g.requestMtu(247)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                synchronized(lock) {
                    busy = false
                    queue.clear()
                    chars.clear()
                }
                val wasReady = ready
                ready = false
                g.close()
                if (gatt === g) gatt = null
                if (!wanted) {
                    if (Hub.conn.value !is ConnState.Idle) Hub.conn.value = ConnState.Idle()
                    return
                }
                if (wasReady) {
                    Hub.conn.value = ConnState.Reconnecting
                    handler.postDelayed({ if (wanted && gatt == null) connect(true) }, 600)
                } else {
                    handler.post { scan() }
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, newMtu: Int, status: Int) {
            mtu = newMtu
            g.discoverServices()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val svc = g.getService(Proto.SERVICE)
            if (svc == null) {
                Hub.conn.value = ConnState.Idle("That device is not a Glass Mirror")
                wanted = false
                g.disconnect()
                return
            }
            synchronized(lock) {
                for (u in listOf(Proto.TEXT, Proto.ART, Proto.TIME, Proto.WEATHER, Proto.SETTINGS)) {
                    svc.getCharacteristic(u)?.let { chars[u] = it }
                }
            }
            ready = true
            Prefs.saveAddress(g.device.address)
            g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
            Hub.conn.value = ConnState.Connected(g.device.name ?: "GlassMirror")
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            synchronized(lock) { busy = false }
            pump()
        }
    }

    // ------------------------------------------------------------ write queue
    private fun enqueue(items: List<Pair<UUID, ByteArray>>) {
        synchronized(lock) { items.forEach { queue.addLast(it) } }
        pump()
    }

    private fun pump() {
        var item: Pair<UUID, ByteArray>? = null
        var g: BluetoothGatt? = null
        var ch: BluetoothGattCharacteristic? = null
        synchronized(lock) {
            if (busy || !ready) return
            g = gatt
            if (g == null) return
            item = queue.removeFirstOrNull()
            val it = item ?: return
            ch = chars[it.first]
            busy = true
        }
        val gg = g ?: return
        val cc = ch
        val data = item?.second
        if (cc == null || data == null || !write(gg, cc, data)) {
            synchronized(lock) { busy = false }
            pump()
        }
    }

    private fun write(g: BluetoothGatt, ch: BluetoothGattCharacteristic, data: ByteArray): Boolean {
        return if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(ch, data, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run {
                ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                ch.value = data
                g.writeCharacteristic(ch)
            }
        }
    }

    // ------------------------------------------------------------ public sends
    fun sendSettings(s: DeviceSettings) = enqueue(listOf(Proto.SETTINGS to s.toBytes()))

    fun sendTime() {
        val now = System.currentTimeMillis()
        val epoch = now / 1000
        val tz = TimeZone.getDefault().getOffset(now) / 60000
        val b = byteArrayOf(
            epoch.toByte(), (epoch shr 8).toByte(), (epoch shr 16).toByte(), (epoch shr 24).toByte(),
            tz.toByte(), (tz shr 8).toByte(),
        )
        enqueue(listOf(Proto.TIME to b))
    }

    fun sendWeather(text: String) = enqueue(listOf(Proto.WEATHER to ascii(text).take(20).toByteArray()))

    fun sendText(title: String, artist: String) {
        var t = ascii(title)
        if (t.isBlank() && title.isNotBlank()) t = "(non-Latin title)"
        if (t.isBlank()) t = "No media"
        val a = ascii(artist)
        val room = (mtu - 3).coerceAtLeast(20)
        val payload = "${t.take(80)}|${a.take(60)}".take(room).toByteArray(Charsets.US_ASCII)
        enqueue(listOf(Proto.TEXT to payload))
    }

    /** bits == null clears the artwork on the OLED. */
    fun sendArt(bits: ByteArray?) {
        if (bits == null) {
            enqueue(listOf(Proto.ART to byteArrayOf(0xFF.toByte(), 0xFF.toByte())))
            return
        }
        val max = (mtu - 5).coerceIn(16, 240)
        val chunks = ArrayList<Pair<UUID, ByteArray>>()
        var off = 0
        while (off < bits.size) {
            val n = minOf(max, bits.size - off)
            val p = ByteArray(n + 2)
            p[0] = (off shr 8).toByte()
            p[1] = off.toByte()
            System.arraycopy(bits, off, p, 2, n)
            chunks.add(Proto.ART to p)
            off += n
        }
        enqueue(chunks)
    }

    private fun ascii(s: String): String = asciiFold(s)
}
