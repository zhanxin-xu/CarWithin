// SPDX-License-Identifier: AGPL-3.0-only
package com.example.carwithin

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.UUID

internal interface InstrumentBleLink : AutoCloseable {
    fun start()
}

/** Ported from MotoDeck 0.1.0-preview.6 (AGPL-3.0-only).
 * Erya BLE bootstrap for the Kove TCP projection session. All state lives on the main looper. */
@SuppressLint("MissingPermission")
internal class KoveBleLink(
    private val context: Context,
    private val device: EasyConnBleLink.Device,
    private val onStatus: (String) -> Unit,
    private val onLog: (String) -> Unit,
    private val onRoute: (P2pController.Route) -> Unit,
    private val onFailed: (String) -> Unit,
) : InstrumentBleLink {
    private val main = Handler(Looper.getMainLooper())
    private val timeout = Runnable { fail("曼岛二代连接超时，请确认仪表停留在互联页") }
    private var gatt: BluetoothGatt? = null
    private var readResult: ((String?) -> Unit)? = null
    private var writeComplete: (() -> Unit)? = null
    private var pending: UUID? = null
    private var p2p: WifiP2pManager.Channel? = null
    private var creatingGroup = false
    private var hotspotRequested = false
    private var hotspot: WifiManager.LocalOnlyHotspotReservation? = null
    private var closed = false
    private var provisioning = false
    private var streamingRoute = false
    private var modeReads = 0

    override fun start() {
        main.post {
            if (closed || gatt != null) return@post
            if (!BluetoothAdapter.checkBluetoothAddress(device.address)) {
                fail("仪表蓝牙地址无效，请重新扫描")
                return@post
            }
            guarded("打开蓝牙连接") {
                val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
                if (adapter?.isEnabled != true) {
                    fail("请开启手机蓝牙")
                    return@guarded
                }
                onStatus("正在连接仪表蓝牙…")
                main.postDelayed(timeout, 65_000)
                gatt = adapter.getRemoteDevice(device.address)
                    .connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
                if (gatt == null) fail("无法发起仪表蓝牙连接")
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(link: BluetoothGatt, status: Int, state: Int) =
            dispatch(link) {
                if (status != BluetoothGatt.GATT_SUCCESS || state == BluetoothProfile.STATE_DISCONNECTED) {
                    if (!streamingRoute) fail("仪表蓝牙断开（$status）")
                } else if (state == BluetoothProfile.STATE_CONNECTED) {
                    if (!link.requestMtu(185)) discover(link)
                }
            }

        override fun onMtuChanged(link: BluetoothGatt, mtu: Int, status: Int) =
            dispatch(link) { discover(link) }

        override fun onServicesDiscovered(link: BluetoothGatt, status: Int) = dispatch(link) {
            if (status != BluetoothGatt.GATT_SUCCESS || link.getService(SERVICE) == null) {
                fail("仪表没有提供曼岛二代 AAA0 服务（$status）")
                return@dispatch
            }
            val control = characteristic(MODE)
            if (control == null) {
                fail("仪表缺少 AAA4 配网控制特征")
                return@dispatch
            }
            onStatus("正在读取仪表蓝牙配网模式…")
            read(IDENTITY) { identity ->
                // The identification reply can carry an activation key. It is not needed for TCP
                // link setup and must not be copied into logs.
                onLog("曼岛二代 BLE：AAA5 设备标识${if (identity.isNullOrEmpty()) "未返回" else "已读取"}")
                val identityCharacteristic = characteristic(IDENTITY)
                if (identityCharacteristic != null && canWrite(identityCharacteristic)) {
                    write(IDENTITY, byteArrayOf(0), required = false, completed = ::readMode)
                } else {
                    readMode()
                }
            }
        }

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicRead(
            link: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int,
        ) {
            if (Build.VERSION.SDK_INT < 33) {
                onCharacteristicRead(link, characteristic, characteristic.value?.copyOf() ?: byteArrayOf(), status)
            }
        }

        override fun onCharacteristicRead(
            link: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int,
        ) = dispatch(link) {
            if (pending != characteristic.uuid || readResult == null) return@dispatch
            val completed = readResult
            pending = null
            readResult = null
            completed?.invoke(value.decodeToString().trim { it <= ' ' }.takeIf { status == BluetoothGatt.GATT_SUCCESS })
        }

        override fun onCharacteristicWrite(
            link: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int,
        ) = dispatch(link) {
            if (pending != characteristic.uuid || writeComplete == null) return@dispatch
            val completed = writeComplete
            pending = null
            writeComplete = null
            if (status != BluetoothGatt.GATT_SUCCESS && characteristic.uuid != IDENTITY) {
                fail("写入仪表蓝牙特征失败（$status）")
            } else {
                completed?.invoke()
            }
        }
    }

    private fun discover(link: BluetoothGatt) {
        if (!link.discoverServices()) fail("无法发现仪表蓝牙服务")
    }

    private fun dispatch(link: BluetoothGatt, operation: () -> Unit) {
        main.post { if (!closed && gatt === link) guarded("处理蓝牙配网回复", operation) }
    }

    private fun characteristic(id: UUID) = gatt?.getService(SERVICE)?.getCharacteristic(id)

    private fun read(id: UUID, completed: (String?) -> Unit) {
        val link = gatt
        val ch = characteristic(id)
        if (link == null || ch == null || ch.properties and BluetoothGattCharacteristic.PROPERTY_READ == 0) {
            completed(null)
            return
        }
        pending = id
        readResult = completed
        if (!link.readCharacteristic(ch)) {
            pending = null
            readResult = null
            completed(null)
        }
    }

    @Suppress("DEPRECATION")
    private fun write(id: UUID, value: ByteArray, required: Boolean = true, completed: () -> Unit) {
        val link = gatt
        val ch = characteristic(id)
        if (link != null && ch != null && canWrite(ch)) {
            val type = if (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0)
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            pending = id
            writeComplete = completed
            val accepted = if (Build.VERSION.SDK_INT >= 33) {
                link.writeCharacteristic(ch, value, type) == BluetoothStatusCodes.SUCCESS
            } else {
                ch.writeType = type
                ch.value = value
                link.writeCharacteristic(ch)
            }
            if (accepted) return
            pending = null
            writeComplete = null
        }
        if (required) fail("仪表拒绝接收蓝牙配网参数") else completed()
    }

    private fun readMode() {
        read(MODE) { mode ->
            onLog("曼岛二代 BLE：AAA4 模式 ${mode?.toIntOrNull()?.toString() ?: "未返回"}")
            when (mode) {
                "-3" -> fail("仪表当前只提供蓝牙模式，请在仪表上选择 WIFI 连接后重试")
                "-4" -> startGroup()
                "-1" -> startHotspot()
                else -> if (++modeReads < 4) later(600, ::readMode) else startGroup()
            }
        }
    }

    private fun startGroup() {
        onStatus("正在建立手机 Wi-Fi 直连组…")
        val manager = context.getSystemService(WifiP2pManager::class.java)
        val channel = manager?.initialize(context, main.looper) {
            if (!closed && p2p != null) {
                p2p = null
                creatingGroup = false
                if (provisioning) fail("Wi-Fi 直连已断开")
                else guarded("切换到本地热点", ::startHotspot)
            }
        }
        if (manager == null || channel == null) {
            startHotspot()
            return
        }
        p2p = channel
        manager.requestGroupInfo(channel) { existing ->
            if (closed || p2p !== channel) return@requestGroupInfo
            if (existing != null) {
                fail("手机已有 Wi-Fi 直连组，请先断开该连接再试")
                return@requestGroupInfo
            }
            guarded("建立 Wi-Fi 直连组") { createGroup(manager, channel, 0) }
        }
    }

    private fun createGroup(manager: WifiP2pManager, channel: WifiP2pManager.Channel, retries: Int) {
        creatingGroup = true
        val listener = object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                if (!closed && p2p === channel) awaitGroup(manager, channel, 0)
            }

            override fun onFailure(reason: Int) {
                if (closed || p2p !== channel) return
                creatingGroup = false
                if (reason == WifiP2pManager.BUSY && retries < 3) {
                    later(700) { createGroup(manager, channel, retries + 1) }
                } else {
                    onLog("曼岛二代 Wi-Fi 直连建组失败（$reason），尝试本地热点")
                    releaseGroup()
                    guarded("切换到本地热点", ::startHotspot)
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val config = WifiP2pConfig.Builder()
                .setNetworkName("DIRECT-CW-${UUID.randomUUID().toString().take(6)}")
                .setPassphrase(UUID.randomUUID().toString().replace("-", "").take(12))
                .setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
                .build()
            manager.createGroup(channel, config, listener)
        } else {
            manager.createGroup(channel, listener)
        }
    }

    private fun awaitGroup(manager: WifiP2pManager, channel: WifiP2pManager.Channel, attempts: Int) {
        manager.requestGroupInfo(channel) { group ->
            if (closed || p2p !== channel) return@requestGroupInfo
            val ssid = group?.networkName
            val passphrase = group?.passphrase
            val iface = group?.`interface`
            val local = if (iface == null) null else localAddresses(iface).firstOrNull()
            if (group?.isGroupOwner == true && !ssid.isNullOrEmpty() && !passphrase.isNullOrEmpty() && local != null) {
                guarded("发送 Wi-Fi 直连参数") { provision(ssid, passphrase) { listOf(local) } }
            } else if (attempts < 16) {
                later(500) { awaitGroup(manager, channel, attempts + 1) }
            } else {
                releaseGroup {
                    if (!closed) guarded("切换到本地热点", ::startHotspot)
                }
            }
        }
    }

    private fun startHotspot() {
        if (closed || hotspotRequested) return
        hotspotRequested = true
        onStatus("正在开启手机本地热点…")
        val before = localAddresses().toSet()
        val wifi = context.getSystemService(WifiManager::class.java)
        if (wifi == null) {
            fail("手机无法建立本地热点")
            return
        }
        wifi.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
            @Suppress("DEPRECATION")
            override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation) {
                if (closed) {
                    reservation.close()
                    return
                }
                hotspot = reservation
                val (ssid, password) = if (Build.VERSION.SDK_INT >= 30) {
                    reservation.softApConfiguration.let { it.ssid to it.passphrase }
                } else {
                    reservation.wifiConfiguration.let {
                        it?.SSID?.removeSurrounding("\"") to it?.preSharedKey?.removeSurrounding("\"")
                    }
                }
                if (ssid.isNullOrEmpty() || password.isNullOrEmpty()) {
                    fail("手机没有提供可用于仪表配网的热点参数")
                    return
                }
                guarded("发送本地热点参数") {
                    provision(ssid, password) { localAddresses().filterNot { it in before } }
                }
            }

            override fun onFailed(reason: Int) = fail("无法开启本地热点（$reason）")
            override fun onStopped() = fail("手机本地热点已关闭")
        }, main)
    }

    private fun provision(ssid: String, password: String, addresses: () -> List<LocalAddress>) {
        if (provisioning) return
        provisioning = true
        onStatus("正在通过蓝牙发送配网参数…")
        write(SSID, ssid.encodeToByteArray()) {
            write(PASSWORD, password.encodeToByteArray()) {
                write(MODE, "1".encodeToByteArray()) {
                    onStatus("等待仪表加入手机网络…")
                    later(700) { awaitAddress(addresses) }
                }
            }
        }
    }

    private fun awaitAddress(addresses: () -> List<LocalAddress>) {
        read(IP) { reply ->
            val remote = reply?.let(::parseIpv4)
            val local = if (remote == null || remote.isAnyLocalAddress || remote.isLoopbackAddress ||
                remote.isMulticastAddress) null else addresses().singleOrNull { it.reaches(remote) }
            if (local != null && remote != null) {
                streamingRoute = true
                main.removeCallbacks(timeout)
                onLog("曼岛二代配网成功：${local.iface} → ${remote.hostAddress}")
                onRoute(P2pController.Route(Target(device.name, device.address), local.iface, local.address, remote, null))
            } else {
                later(800) { awaitAddress(addresses) }
            }
        }
    }

    private fun later(delay: Long, action: () -> Unit) {
        main.postDelayed({ if (!closed) guarded("继续仪表配网", action) }, delay)
    }

    private fun guarded(operation: String, action: () -> Unit) {
        try {
            action()
        } catch (e: RuntimeException) {
            fail("$operation 失败（${e.javaClass.simpleName}）")
        }
    }

    private fun fail(message: String) {
        if (closed) return
        release()
        onFailed(message)
    }

    override fun close() {
        if (Looper.myLooper() == main.looper) release() else main.post(::release)
    }

    private fun closeChannel(channel: WifiP2pManager.Channel) {
        if (Build.VERSION.SDK_INT >= 27) runCatching { channel.close() }
    }

    private fun releaseGroup(after: () -> Unit = {}) {
        val channel = p2p ?: return after()
        p2p = null
        val manager = context.getSystemService(WifiP2pManager::class.java)
        if (creatingGroup && manager != null) {
            creatingGroup = false
            val done = object : WifiP2pManager.ActionListener {
                override fun onSuccess() { closeChannel(channel); after() }
                override fun onFailure(reason: Int) { closeChannel(channel); after() }
            }
            if (runCatching { manager.removeGroup(channel, done) }.isSuccess) return
        }
        creatingGroup = false
        closeChannel(channel)
        after()
    }

    private fun release() {
        if (closed) return
        closed = true
        main.removeCallbacksAndMessages(null)
        gatt?.let { link ->
            runCatching { link.disconnect() }
            runCatching { link.close() }
        }
        gatt = null
        readResult = null
        writeComplete = null
        runCatching { hotspot?.close() }
        hotspot = null
        releaseGroup()
    }

    private data class LocalAddress(val iface: String, val address: Inet4Address, val prefix: Int) {
        fun reaches(remote: Inet4Address): Boolean {
            if (address == remote || prefix !in 1..31) return false
            val mask = -1 shl (32 - prefix)
            fun Inet4Address.bits() = this.address.fold(0) { acc, part -> (acc shl 8) or (part.toInt() and 255) }
            return (address.bits() and mask) == (remote.bits() and mask)
        }
    }

    companion object {
        val SERVICE = uuid("aaa0")
        private val IP = uuid("aaa1")
        private val SSID = uuid("aaa2")
        private val PASSWORD = uuid("aaa3")
        private val MODE = uuid("aaa4")
        private val IDENTITY = uuid("aaa5")

        fun matchesName(name: String) =
            name.startsWith("KY_", ignoreCase = true) || name.startsWith("iTE", ignoreCase = true)

        private fun parseIpv4(reply: String): Inet4Address? {
            val octets = reply.filter { it in '0'..'9' || it == '.' }.split('.')
            if (octets.size != 4) return null
            val bytes = ByteArray(4)
            for ((index, octet) in octets.withIndex()) {
                val value = octet.toIntOrNull()?.takeIf { it in 0..255 } ?: return null
                bytes[index] = value.toByte()
            }
            return InetAddress.getByAddress(bytes) as? Inet4Address
        }

        private fun uuid(id: String) = UUID.fromString("0000$id-0000-1000-8000-00805f9b34fb")

        private fun canWrite(ch: BluetoothGattCharacteristic) = ch.properties and (
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
        ) != 0

        private fun localAddresses(iface: String? = null): List<LocalAddress> = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().flatMap { nic ->
                if (nic.isLoopback || !nic.isUp || (iface != null && nic.name != iface)) emptyList()
                else nic.interfaceAddresses.mapNotNull { entry ->
                    (entry.address as? Inet4Address)?.let { LocalAddress(nic.name, it, entry.networkPrefixLength.toInt()) }
                }
            }
        }.getOrDefault(emptyList())
    }
}
