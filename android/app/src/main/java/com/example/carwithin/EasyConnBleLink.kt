// SPDX-License-Identifier: AGPL-3.0-only
package com.example.carwithin

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.ArrayDeque
import java.util.Collections
import java.util.UUID

/**
 * BLE provisioning + phone-hosted Wi-Fi Direct Group Owner link for EasyConn / CarbitLink
 * motorcycle dashboards (e.g., KOVE 450RR Man Island 1st gen, KY055D46 / channel 21318).
 */
@SuppressLint("MissingPermission")
internal class EasyConnBleLink(
    private val context: Context,
    private val device: Device,
    private val phoneId: String,
    private val onStatus: (String, Boolean) -> Unit,
    private val onLog: (String) -> Unit,
    private val onRoute: (P2pController.Route) -> Unit,
    private val onFailed: (String) -> Unit,
) : InstrumentBleLink {
    data class Device(val address: String, val name: String)
    data class ScanState(val devices: List<Device> = emptyList(), val status: String = "", val scanning: Boolean = false)

    class Scanner(private val context: Context) {
        private val main = Handler(Looper.getMainLooper())
        private val mutableState = MutableStateFlow(ScanState())
        val state = mutableState.asStateFlow()
        private var scanner: BluetoothLeScanner? = null
        private var callback: ScanCallback? = null
        private var showAll = false
        private var instrumentLabel = "亿连"
        private val timeout = Runnable { stop() }

        fun start(includeAllNamed: Boolean = false, kove: Boolean = false) {
            stop()
            instrumentLabel = if (kove) "凯越" else "亿连"
            val service = ParcelUuid(if (kove) KoveBleLink.SERVICE else EasyConnBleProtocol.ADVERTISED_SERVICE_UUID)
            showAll = includeAllNamed
            mutableState.value = ScanState()
            if (!hasPermissions(context, scan = true)) {
                stop("请允许蓝牙与附近设备权限")
                return
            }
            try {
                val bleScanner = adapter(context)?.bluetoothLeScanner
                if (bleScanner == null) {
                    stop("请开启蓝牙后重新扫描仪表")
                    return
                }
                val candidate = object : ScanCallback() {
                    override fun onScanResult(callbackType: Int, result: ScanResult) {
                        val bleDevice = result.device ?: return
                        val name = (result.scanRecord?.deviceName ?: runCatching { bleDevice.name }.getOrNull()).orEmpty().trim()
                        val advertisesService = result.scanRecord?.serviceUuids?.contains(service) == true
                        val matchesName = if (kove) KoveBleLink.matchesName(name) else {
                            name.startsWith("KY", ignoreCase = true) ||
                                name.contains("CARBIT", ignoreCase = true) ||
                                name.contains("EASYCONN", ignoreCase = true)
                        }
                        if (!advertisesService && !matchesName && !(showAll && name.isNotEmpty())) return
                        val label = if (kove) "凯越" else "EasyConn"
                        val found = Device(bleDevice.address, name.ifEmpty { "$label (${bleDevice.address.takeLast(5)})" })
                        main.post {
                            if (callback !== this) return@post
                            val current = mutableState.value
                            if (current.devices.none { it.address == found.address }) {
                                mutableState.value = current.copy(devices = current.devices + found)
                            }
                        }
                    }

                    override fun onScanFailed(errorCode: Int) {
                        main.post { if (callback === this) stop("仪表蓝牙扫描失败（$errorCode）") }
                    }
                }
                scanner = bleScanner
                callback = candidate
                mutableState.value = ScanState(status = "正在扫描${instrumentLabel}仪表蓝牙…", scanning = true)
                bleScanner.startScan(
                    null,
                    ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                    candidate,
                )
                main.postDelayed(timeout, 15_000)
            } catch (_: SecurityException) {
                stop("请允许蓝牙扫描权限")
            } catch (_: IllegalStateException) {
                stop("请开启蓝牙后重新扫描仪表")
            }
        }

        fun clearResults() {
            stop()
            mutableState.value = ScanState()
        }

        fun stop(status: String? = null) {
            main.removeCallbacks(timeout)
            callback?.let { cb -> runCatching { scanner?.stopScan(cb) } }
            callback = null
            scanner = null
            val current = mutableState.value
            if (status != null || current.scanning) {
                mutableState.value = current.copy(
                    scanning = false,
                    status = status ?: if (current.devices.isEmpty())
                        "未找到${instrumentLabel}仪表蓝牙，请打开仪表「连接设置 → WIFI连接」页面后重试"
                    else "点击下方仪表蓝牙开始配网连接",
                )
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val assembler = EasyConnBleProtocol.FrameAssembler()
    private val writeQueue = ArrayDeque<ByteArray>()
    private var gatt: BluetoothGatt? = null
    private var characteristic: BluetoothGattCharacteristic? = null
    private var writeInFlight = false
    private var closed = false
    private var routeDelivered = false
    private var deliveredRemoteIp: String? = null
    private var buildNetRetries = 0
    private var createGroupRetries = 0
    private var p2pStarted = false
    private var apInfoSent = false
    private var p2pManager: WifiP2pManager? = null
    private var p2pChannel: WifiP2pManager.Channel? = null
    private var receiverRegistered = false
    private var p2pInterface: String? = null
    private var localIp: Inet4Address? = null

    private val connectTimeout = Runnable {
        fail("亿连 BLE 配网超时，请确认仪表停留在「WIFI连接」二维码界面后重试")
    }
    private val writeTimeout = Runnable {
        fail("亿连仪表蓝牙写入超时")
    }
    private val createGroupTask = Runnable {
        if (!closed && !apInfoSent) createGroupInternal()
    }
    private val buildNetRetryTask = Runnable {
        if (!closed && !p2pStarted) {
            enqueueFrame(EasyConnBleProtocol.buildNetRequestFrame())
        }
    }
    private val groupPollTask = object : Runnable {
        override fun run() {
            if (closed || apInfoSent) return
            queryGroupInfo()
            main.postDelayed(this, 400)
        }
    }

    private val p2pReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            if (closed) return
            if (WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION == intent.action) {
                @Suppress("DEPRECATION")
                val networkInfo = intent.getParcelableExtra<NetworkInfo>(WifiP2pManager.EXTRA_NETWORK_INFO)
                if (networkInfo != null && !networkInfo.isConnected) {
                    if (routeDelivered) {
                        fail("P2P 热点已断开")
                    }
                } else {
                    queryGroupInfo()
                }
            }
        }
    }

    override fun start() {
        main.post {
            if (closed) return@post
            if (!hasPermissions(context, scan = false)) {
                fail("请先授予蓝牙及附近 Wi-Fi 设备权限")
                return@post
            }
            val bluetooth = adapter(context)
            if (bluetooth?.isEnabled != true) {
                fail("请开启蓝牙后重试")
                return@post
            }
            onStatus("正在连接仪表蓝牙 ${device.name}…", true)
            onLog("亿连 BLE：开始连接 ${device.name} (${device.address})")
            main.postDelayed(connectTimeout, 40_000)
            try {
                gatt = bluetooth.getRemoteDevice(device.address)
                    .connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
                if (gatt == null) fail("无法发起仪表蓝牙连接")
            } catch (e: RuntimeException) {
                fail("仪表蓝牙连接异常：${e.message}")
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) = onMain(g) {
            if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                if (!routeDelivered) {
                    fail("仪表蓝牙已断开（status=$status）")
                } else {
                    onLog("亿连 BLE：蓝牙通道已断开（status=$status），保持当前 Wi-Fi 投屏")
                }
                return@onMain
            }
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                onStatus("蓝牙已连接，正在发现服务…", true)
                onLog("亿连 BLE：GATT 已连接，发现服务")
                if (!g.discoverServices()) fail("无法发现仪表蓝牙服务")
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = onMain(g) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail("发现仪表蓝牙服务失败（$status）")
                return@onMain
            }
            val targetChar = g.services.firstNotNullOfOrNull { svc ->
                svc.getCharacteristic(EasyConnBleProtocol.CHARACTERISTIC_UUID)
            }
            if (targetChar == null) {
                fail("未找到亿连配网特征值 (0000b362)")
                return@onMain
            }
            val cccd = targetChar.getDescriptor(EasyConnBleProtocol.CCCD_UUID)
            if (cccd == null) {
                fail("亿连配网特征值缺少通知描述符")
                return@onMain
            }
            val notifyValue = when {
                (targetChar.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 ->
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                (targetChar.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0 ->
                    BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                else -> {
                    fail("亿连配网特征值不支持通知")
                    return@onMain
                }
            }
            characteristic = targetChar
            if (!g.setCharacteristicNotification(targetChar, true) || !writeDescriptorCompat(g, cccd, notifyValue)) {
                fail("无法启用仪表蓝牙通知")
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) = onMain(g) {
            if (descriptor.uuid != EasyConnBleProtocol.CCCD_UUID) return@onMain
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail("启用仪表蓝牙通知失败（$status）")
                return@onMain
            }
            onStatus("正在与仪表蓝牙握手…", true)
            onLog("亿连 BLE：通知已启用，发送握手 (0x30)")
            main.postDelayed({
                if (!closed && gatt === g) {
                    enqueueFrame(EasyConnBleProtocol.handshakeFrame(phoneId))
                }
            }, 150)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
            if (ch.uuid == EasyConnBleProtocol.CHARACTERISTIC_UUID) {
                val copy = value.copyOf()
                onMain(g) { handleIncoming(copy) }
            }
        }

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33 && ch.uuid == EasyConnBleProtocol.CHARACTERISTIC_UUID) {
                val copy = ch.value?.copyOf() ?: return
                onMain(g) { handleIncoming(copy) }
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) = onMain(g) {
            if (ch.uuid != EasyConnBleProtocol.CHARACTERISTIC_UUID) return@onMain
            main.removeCallbacks(writeTimeout)
            writeInFlight = false
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail("仪表蓝牙写入失败（$status）")
                return@onMain
            }
            main.postDelayed({ if (!closed) pumpWrites() }, 15)
        }
    }

    private fun handleIncoming(chunk: ByteArray) {
        for (frame in assembler.append(chunk)) {
            when (frame.cmd) {
                EasyConnBleProtocol.CMD_HANDSHAKE_RESP -> {
                    onLog("亿连 BLE：收到握手响应 (0x59, ${frame.payload.size} 字节)，请求建网 (0x50)")
                    onStatus("蓝牙握手成功，正在请求建网…", true)
                    buildNetRetries = 0
                    enqueueFrame(EasyConnBleProtocol.buildNetRequestFrame())
                }
                EasyConnBleProtocol.CMD_BUILD_NET -> {
                    val status = EasyConnBleProtocol.parseBuildNetStatus(frame.payload)
                    if (status == EasyConnBleProtocol.BUILD_STATUS_NOT_READY) {
                        if (++buildNetRetries == 1 || buildNetRetries % 10 == 0) {
                            onLog("亿连 BLE：建网响应 (0x50) status=$status（第 $buildNetRetries 次）")
                        }
                        main.removeCallbacks(buildNetRetryTask)
                        main.postDelayed(buildNetRetryTask, 600)
                    } else if (status == EasyConnBleProtocol.BUILD_STATUS_PHONE_P2P_GO || status == 0) {
                        onLog("亿连 BLE：建网响应 (0x50) status=$status")
                        main.removeCallbacks(buildNetRetryTask)
                        if (!p2pStarted) {
                            p2pStarted = true
                            startP2pGroup()
                        }
                    } else {
                        onLog("亿连 BLE：建网响应 (0x50) status=$status")
                        fail("仪表返回未知建网状态（status=$status）")
                    }
                }
                EasyConnBleProtocol.CMD_CAR_NET_INFO -> {
                    val ip = EasyConnBleProtocol.parseCarIpv4(frame.payload)
                    onLog("亿连 BLE：收到仪表网络信息 (0x53) ip=$ip")
                    if (ip == null) {
                        onLog("亿连 BLE：未能解析仪表 IPv4：${frame.payloadText()}")
                        return
                    }
                    deliverRoute(ip)
                }
                else -> {
                    onLog("亿连 BLE：收到帧 cmd=0x${frame.cmd.toString(16)} len=${frame.payload.size}")
                }
            }
        }
    }

    private fun startP2pGroup() {
        onStatus("正在手机端创建 Wi-Fi Direct 热点…", true)
        val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
        if (manager == null) {
            fail("此设备不支持 Wi-Fi Direct")
            return
        }
        p2pManager = manager
        val channel = manager.initialize(context, Looper.getMainLooper()) {
            if (!closed) fail("P2P 系统通道已关闭")
        }
        if (channel == null) {
            fail("无法初始化 Wi-Fi Direct 通道")
            return
        }
        p2pChannel = channel
        val filter = IntentFilter(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(p2pReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(p2pReceiver, filter)
        }
        receiverRegistered = true
        createGroupRetries = 0

        manager.requestGroupInfo(channel) { existing ->
            if (closed) return@requestGroupInfo
            if (existing != null && canReuseGroup(existing)) {
                onLog("亿连 P2P：复用已有组主 (${existing.networkName})")
                onGroupUpdated(existing)
            } else {
                runCatching { manager.stopPeerDiscovery(channel, null) }
                runCatching { manager.cancelConnect(channel, null) }
                if (existing != null) {
                    onLog("亿连 P2P：清理旧 P2P 组 (${existing.networkName})")
                    manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() { scheduleCreateGroup(500) }
                        override fun onFailure(reason: Int) { scheduleCreateGroup(500) }
                    })
                } else {
                    createGroupInternal()
                }
            }
        }
    }

    private fun canReuseGroup(group: WifiP2pGroup): Boolean {
        if (!group.isGroupOwner) return false
        val ssid = group.networkName.orEmpty()
        val pwd = group.passphrase.orEmpty()
        val iface = group.`interface`.orEmpty()
        if (ssid.isEmpty() || pwd.isEmpty() || iface.isEmpty()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val freq = group.frequency
            if (freq in 1..4999) return false
        }
        return findLocalIpv4(iface) != null
    }

    private fun scheduleCreateGroup(delayMs: Long) {
        if (closed || apInfoSent) return
        main.removeCallbacks(createGroupTask)
        main.postDelayed(createGroupTask, delayMs)
    }

    private fun retryIfBusy(reason: Int, label: String, onGiveUp: () -> Unit) {
        if (closed || apInfoSent) return
        if (reason == WifiP2pManager.BUSY && ++createGroupRetries <= 10) {
            if (createGroupRetries == 1 || createGroupRetries % 3 == 0) {
                onLog("亿连 P2P：${label}返回 BUSY (2)，稍后重试（第 $createGroupRetries 次）")
            }
            p2pManager?.let { mgr ->
                p2pChannel?.let { ch ->
                    runCatching { mgr.stopPeerDiscovery(ch, null) }
                    runCatching { mgr.cancelConnect(ch, null) }
                }
            }
            scheduleCreateGroup(700)
            return
        }
        onGiveUp()
    }

    private fun createGroupInternal() {
        val manager = p2pManager ?: return
        val channel = p2pChannel ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val ssid = "DIRECT-EC-${randomDigits(4)}"
            val pwd = randomPassphrase(12)
            val config = runCatching {
                WifiP2pConfig.Builder()
                    .setNetworkName(ssid)
                    .setPassphrase(pwd)
                    .setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
                    .build()
            }.getOrNull()
            if (config != null) {
                onLog("亿连 P2P：创建 5GHz 组主 $ssid")
                manager.createGroup(channel, config, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        if (!closed) {
                            onLog("亿连 P2P：5GHz 组主创建请求成功，等待接口就绪")
                            main.post(groupPollTask)
                        }
                    }

                    override fun onFailure(reason: Int) {
                        retryIfBusy(reason, "创建 5GHz 组主") {
                            onLog("亿连 P2P：5GHz 组主失败（$reason），回退到默认创建")
                            createDefaultGroup()
                        }
                    }
                })
                return
            }
        }
        createDefaultGroup()
    }

    private fun createDefaultGroup() {
        val manager = p2pManager ?: return
        val channel = p2pChannel ?: return
        manager.createGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                if (!closed) {
                    onLog("亿连 P2P：默认组主创建请求成功，等待接口就绪")
                    main.post(groupPollTask)
                }
            }

            override fun onFailure(reason: Int) {
                retryIfBusy(reason, "创建默认组主") {
                    fail("创建 Wi-Fi Direct 热点失败（$reason），请关闭手机个人热点并打开 Wi-Fi 后重试")
                }
            }
        })
    }

    private fun queryGroupInfo() {
        val manager = p2pManager ?: return
        val channel = p2pChannel ?: return
        if (closed) return
        manager.requestGroupInfo(channel) { group ->
            if (closed || group == null) return@requestGroupInfo
            onGroupUpdated(group)
        }
    }

    private fun onGroupUpdated(group: WifiP2pGroup) {
        if (!group.isGroupOwner) return
        val ssid = group.networkName.orEmpty()
        val pwd = group.passphrase.orEmpty()
        val iface = group.`interface`.orEmpty()
        if (ssid.isEmpty() || pwd.isEmpty() || iface.isEmpty()) return

        val local = findLocalIpv4(iface) ?: return
        p2pInterface = iface
        localIp = local

        if (!apInfoSent) {
            apInfoSent = true
            main.removeCallbacks(groupPollTask)
            onLog("亿连 P2P：热点就绪 ssid=$ssid iface=$iface ip=${local.hostAddress}，通过蓝牙下发 (0x52)")
            onStatus("已建热点 $ssid，等待仪表连入…", true)
            enqueueFrame(EasyConnBleProtocol.apInfoFrame(ssid, pwd))
        }
    }

    private fun deliverRoute(remoteIpStr: String) {
        if (routeDelivered && deliveredRemoteIp == remoteIpStr) return
        val iface = p2pInterface
        val local = localIp ?: iface?.let(::findLocalIpv4)
        if (iface == null || local == null) {
            onLog("亿连 P2P：收到仪表 IP $remoteIpStr，但本地 P2P 接口尚未就绪，稍后重试")
            main.postDelayed({ if (!closed && !routeDelivered) deliverRoute(remoteIpStr) }, 300)
            return
        }
        val remote = parseNumericIpv4(remoteIpStr)
        if (remote == null) {
            fail("仪表返回的 IPv4 无效：$remoteIpStr")
            return
        }
        // Android 16 marks P2P Group Owner interfaces (p2p0) as LOCAL_NETWORK where
        // Network.bindSocket() fails with EPERM for unprivileged apps; kernel rule 20000
        // routes 192.168.49.0/24 directly via p2p0 when bound to localIp (192.168.49.1).
        val target = Target(device.name, device.address)
        val route = P2pController.Route(target, iface, local, remote, null)
        routeDelivered = true
        deliveredRemoteIp = remoteIpStr
        main.removeCallbacks(connectTimeout)
        onLog("亿连链路就绪：$iface ${local.hostAddress} → ${remote.hostAddress}")
        onRoute(route)
    }

    private fun findLocalIpv4(iface: String): Inet4Address? = runCatching {
        val ni = NetworkInterface.getByName(iface) ?: return@runCatching null
        Collections.list(ni.inetAddresses)
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress }
    }.getOrNull()

    private fun findP2pNetwork(iface: String): Network? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        @Suppress("DEPRECATION")
        for (net in cm.allNetworks) {
            val lp = cm.getLinkProperties(net)
            if (lp != null && iface == lp.interfaceName) return net
        }
        return null
    }

    private fun enqueueFrame(frame: ByteArray) {
        if (closed) return
        for (chunk in EasyConnBleProtocol.chunks(frame, 20)) {
            writeQueue.addLast(chunk)
        }
        pumpWrites()
    }

    @Suppress("DEPRECATION")
    private fun pumpWrites() {
        if (closed || writeInFlight) return
        val g = gatt ?: return
        val ch = characteristic ?: return
        val chunk = writeQueue.pollFirst() ?: return
        val writeType = if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        writeInFlight = true
        val ok = try {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(ch, chunk, writeType) == BluetoothStatusCodes.SUCCESS
            } else {
                ch.writeType = writeType
                ch.value = chunk
                g.writeCharacteristic(ch)
            }
        } catch (_: SecurityException) {
            false
        }
        if (!ok) {
            writeInFlight = false
            fail("无法写入仪表蓝牙数据")
            return
        }
        main.postDelayed(writeTimeout, 5_000)
    }

    @Suppress("DEPRECATION")
    private fun writeDescriptorCompat(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, value: ByteArray): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
            } else {
                descriptor.value = value
                g.writeDescriptor(descriptor)
            }
        } catch (_: SecurityException) {
            false
        }
    }

    private fun onMain(g: BluetoothGatt, action: () -> Unit) {
        main.post {
            if (closed || g !== gatt) return@post
            try {
                action()
            } catch (_: SecurityException) {
                fail("仪表蓝牙权限已撤销")
            }
        }
    }

    private fun fail(reason: String) {
        if (closed) return
        onLog("亿连 BLE 结束：$reason")
        cleanup()
        onFailed(reason)
    }

    override fun close() {
        if (Looper.myLooper() == Looper.getMainLooper()) cleanup()
        else main.post(::cleanup)
    }

    private fun cleanup() {
        if (closed) return
        closed = true
        main.removeCallbacksAndMessages(null)
        writeQueue.clear()
        assembler.reset()
        if (receiverRegistered) {
            receiverRegistered = false
            runCatching { context.unregisterReceiver(p2pReceiver) }
        }
        val activeGatt = gatt
        gatt = null
        characteristic = null
        if (activeGatt != null) {
            runCatching { activeGatt.disconnect() }
            runCatching { activeGatt.close() }
        }
        val manager = p2pManager
        val channel = p2pChannel
        p2pManager = null
        p2pChannel = null
        if (manager != null && channel != null) {
            val closeChannel = {
                if (Build.VERSION.SDK_INT >= 27) {
                    runCatching { channel.close() }
                }
            }
            val started = runCatching {
                manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() { closeChannel() }
                    override fun onFailure(reason: Int) { closeChannel() }
                })
            }.isSuccess
            if (!started) closeChannel()
        }
    }

    companion object {
        private val random = SecureRandom()

        fun permissions(scan: Boolean): Array<String> = when {
            Build.VERSION.SDK_INT >= 33 -> if (scan) {
                arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.NEARBY_WIFI_DEVICES)
            } else {
                arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.NEARBY_WIFI_DEVICES)
            }
            Build.VERSION.SDK_INT >= 31 -> if (scan) {
                arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION)
            } else {
                arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION)
            }
            else -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

        fun hasPermissions(context: Context, scan: Boolean): Boolean =
            permissions(scan).all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

        private fun adapter(context: Context): BluetoothAdapter? =
            context.getSystemService(BluetoothManager::class.java)?.adapter

        private fun randomDigits(count: Int): String =
            buildString(count) { repeat(count) { append(random.nextInt(10)) } }

        private fun randomPassphrase(length: Int): String {
            val chars = "abcdefghijkmnpqrstuvwxyz23456789"
            return buildString(length) { repeat(length) { append(chars[random.nextInt(chars.length)]) } }
        }

        private fun parseNumericIpv4(ip: String): Inet4Address? {
            val parts = ip.trim().split('.')
            if (parts.size != 4) return null
            val bytes = ByteArray(4)
            for (i in 0 until 4) {
                val n = parts[i].toIntOrNull() ?: return null
                if (n !in 0..255) return null
                bytes[i] = n.toByte()
            }
            return runCatching { InetAddress.getByAddress(bytes) as? Inet4Address }.getOrNull()
        }
    }
}
