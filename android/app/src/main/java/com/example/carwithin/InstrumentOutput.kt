package com.example.carwithin

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF

internal enum class InstrumentModel(val title: String, val profile: StreamProfile?, val byteCatBLE: Boolean = false) {
    NINEBOT_JPEG("九号 4.3 寸", StreamProfile.jpeg43()),
    NINEBOT_FIVE("九号 5 寸", StreamProfile.defaults()),
    NINEBOT_SEVEN("九号 7 寸（实验）", StreamProfile.sevenInch()),
    BROWSER("局域网浏览器", null),
    TAILING("台铃 4.3 寸", StreamProfile.tailing43()),
    ZEEHO("极核 6.2 寸", StreamProfile.zeeho62()),
    ZEEHO_AE5I("极核 AE5i Pro 6.2 寸（实验）", StreamProfile.zeehoAe5i()),
    ZEEHO_SEPLUS("极核 SE+ 5/5.5 寸（实验）", StreamProfile.zeehoSePlus()),
    ZEEHO_AE2("极核 AE2 Pro 5 寸（实验）", StreamProfile.zeehoAe2()),
    ZEEHO_AE4I("极核 AE4i Pro+ 6.2 寸（实验）", StreamProfile.zeehoAe4i()),
    SHOUQU_43("首驱 4.3 寸（实验）", StreamProfile.shouqu43()),
    SHOUQU_FIVE("首驱 5 寸 H.264（实验）", StreamProfile.shouquSq(800,432)),
    SHOUQU_FIVE_JPEG("首驱 5 寸 JPEG（实验）", StreamProfile.shouqu5Jpeg()),
    SHOUQU_62("首驱 6.2 寸（实验）", StreamProfile.shouquSq(1024,512)),
    KOVE_625X("凯越 625X（实验）", StreamProfile.kove625x()),
    KOVE_450RR_MAN_ISLAND_1("凯越 450RR 曼岛一代（亿连仪表）", StreamProfile.kove450RREasyConn()),
    KOVE_450R_2024("凯越 450R 24 款（亿连仪表）", StreamProfile.kove450RREasyConn()),
    KOVE_450RR_MAN_ISLAND_2("凯越 450RR 曼岛Ⅱ H.264（实验）", StreamProfile.kove450RR()),
    KOVE_800X_HARD("凯越 800X 硬汉（实验）", StreamProfile.kove800XHard()),
    MORINI_XCAPE_1200("摩托莫里尼 X-Cape 1200（实验）", StreamProfile.moriniXCape1200()),
    HONDA_NS150LA("新大洲本田 NS150LA（实验）", StreamProfile.easyConn(896,768,30,4000000,StreamProfile.Transport.NS150LA_TCP)),
    HONDA_NS150GX("本田 NS150GX（25 款，实验）", StreamProfile.easyConn(1600,700,30,4000000,StreamProfile.Transport.NS150GX_TCP)),
    HONDA_NS125LA("本田 NS125LA 5 寸 TFT（实验）", StreamProfile.easyConn(800,480,24,4194304,StreamProfile.Transport.NS125LA_TCP)),
    ZONGSHEN_RT150E("赛科龙 RT150E 5 寸（实验）", StreamProfile.easyConn(480,720,24,4194304,StreamProfile.Transport.RT150E_TCP)),
    CFMOTO_5("春风 5 寸（实验）", StreamProfile.easyConn(800, 386, 25, 2500000)),
    CFMOTO_62("春风 6.2 寸（实验）", StreamProfile.easyConn(1024, 516, 30, 4500000)),
    CFMOTO_700MT("春风 700MT-ADV（实验）", StreamProfile.easyConn(1280, 720, 30, 3500000)),
    CFMOTO_800MT("春风 800MT（实验）", StreamProfile.easyConn(1280, 720, 30, 3500000)),
    CFMOTO_675SRR("春风 675SRR（实验）", StreamProfile.easyConn(1280, 720, 30, 3500000)),
    CFMOTO_500SR("春风 500SR（实验）", StreamProfile.easyConn(800, 386, 25, 2500000)),
    BENELLI_TRK("贝纳利 TRK 502/702/702X（实验）", StreamProfile.easyConn(1280, 720, 30, 3500000)),
    VOGE_DS800X("无极 DS800X（实验）", StreamProfile.easyConn(1280, 720, 30, 3500000)),
    VOGE_SR150C("无极 SR150C（实验）", StreamProfile.easyConn(480, 800, 30, 3500000)),
    ZONTES_368E("升仕 368E（实验）", StreamProfile.easyConn(1280, 720, 30, 3500000)),
    ZONTES_368G("升仕 368G（实验）", StreamProfile.easyConn(1280, 720, 30, 3500000)),
    ZONTES_703RR("升仕 703RR（实验）", StreamProfile.easyConn(1280, 720, 30, 3500000)),
    QJ_SRT550("钱江 SRT550（实验）", StreamProfile.easyConn(1280, 720, 30, 3500000)),
    KOVE_450RR_HP("凯越 450RR 高性能版（实验）", StreamProfile.easyConn(800, 480, 30, 3500000)),
    HONDA_NWG150("本田 NWG150 7 寸（实验）", StreamProfile.easyConn(1024, 608, 30, 4000000, StreamProfile.Transport.NS150LA_TCP)),
    ZEEHO_AE3("极核 AE3 / AE3i 5 寸（实验）", StreamProfile.zeehoAe3()),
    KOVE_450R("凯越 450R（曼岛一代）（实验）", StreamProfile.kove450R(), byteCatBLE = false),
    CFMOTO_800MTX("春风 800MT-X（实验）", StreamProfile.easyConn(448, 736, 30, 3500000, StreamProfile.Transport.CFMOTO_800MTX_TCP)),
    ZEEHO_AE6("极核 AE6 系列 6.2 寸（实验）", StreamProfile.zeehoAe4i()),
    QJ_SAISA_450("钱江赛 450／骁 650（实验）", StreamProfile.zeehoSePlus()),
    BENELLI_552X_2024("贝纳利 552X 24 款（实验）", StreamProfile.easyConn(800, 480, 30, 3500000)),
    KOVE_450_RALLY("凯越 450 Rally（实验）", StreamProfile.thinkerRide(1280, 640)),
    KOVE_800X("凯越 800X（实验）", StreamProfile.thinkerRide(600, 1024)),
    ZONTES_150D("升仕 150D（实验）", StreamProfile.easyConn(800, 384, 30, 3500000, StreamProfile.Transport.ZONTES_150D_TCP));

    val isInstrument get() = profile != null
    val isShouqu get() = this == SHOUQU_43 || this == SHOUQU_FIVE || this == SHOUQU_FIVE_JPEG || this == SHOUQU_62
    val usesNamedAp get() = isShouqu || name.startsWith("CFMOTO_") || name.startsWith("HONDA_") || this == ZONGSHEN_RT150E
    val usesThinkerRide get() = profile?.transport() == StreamProfile.Transport.THINKERRIDE_TCP
    val usesEasyConnBle get() = profile?.easyConnBle() == true
    val usesKoveBle get() = this == KOVE_450RR_MAN_ISLAND_2
    val usesBleProvisioning get() = usesEasyConnBle || usesKoveBle
    val supportsAp get() = apGateway != null || usesNamedAp || usesThinkerRide
    val apGateway get() = when (profile?.transport()) {
        StreamProfile.Transport.YUNMO_TCP -> "192.168.4.1"
        StreamProfile.Transport.KOVE_800X_EY_TCP,
        StreamProfile.Transport.ZONTES_150D_TCP -> "192.168.13.1"
        else -> null
    }

    val supportsVehicleBle get() = this == NINEBOT_JPEG || this == NINEBOT_FIVE || this == NINEBOT_SEVEN

    fun matches(name: String?) = when (this) {
        NINEBOT_FIVE -> DeviceCatalog.ninebotFiveCandidate(name)
        NINEBOT_SEVEN -> name?.matches(Regex("DIRECT-[A-Za-z0-9]{8}")) == true
        TAILING -> DeviceCatalog.tailingCandidate(name)
        ZEEHO, ZEEHO_AE5I, ZEEHO_AE4I, ZEEHO_AE3, ZEEHO_AE6, ZEEHO_SEPLUS, ZEEHO_AE2, QJ_SAISA_450 ->
            DeviceCatalog.zeehoCandidate(name)
        SHOUQU_FIVE -> DeviceCatalog.shouquCandidate(name) ||
            name?.matches(Regex("(?i)(?:DIRECT-)?SQ_[0-9A-F]{4,16}")) == true
        SHOUQU_43, SHOUQU_FIVE_JPEG, SHOUQU_62 -> DeviceCatalog.shouquCandidate(name)
        KOVE_625X, KOVE_450R, KOVE_450_RALLY, KOVE_800X, KOVE_800X_HARD, MORINI_XCAPE_1200 -> !name.isNullOrBlank()
        KOVE_450RR_MAN_ISLAND_2 -> false
        HONDA_NS150LA, HONDA_NS150GX -> name?.startsWith("DIRECT-go-SDH-", ignoreCase = true) == true
        HONDA_NS125LA -> name?.startsWith("DIRECT-LA-", ignoreCase = true) == true
        HONDA_NWG150 -> name?.matches(Regex("(?i)(?:DIRECT-go-)?NWG150-[A-Za-z0-9]{6}")) == true
        ZONGSHEN_RT150E -> name?.startsWith("ZS_", ignoreCase = true) == true
        CFMOTO_5, CFMOTO_62, CFMOTO_700MT, CFMOTO_800MT, CFMOTO_800MTX, CFMOTO_675SRR, CFMOTO_500SR ->
            name?.matches(Regex("(?i)(?:DIRECT-)?CFMOTO[-_][A-Za-z0-9-]+")) == true
        BENELLI_TRK, BENELLI_552X_2024, VOGE_DS800X, VOGE_SR150C, ZONTES_150D, ZONTES_368E, ZONTES_368G, ZONTES_703RR, QJ_SRT550, KOVE_450RR_HP, KOVE_450RR_MAN_ISLAND_1, KOVE_450R_2024 -> false
        BROWSER -> false
        else -> DeviceCatalog.ninebotCandidate(name)
    }

    fun matchesP2p(name: String?, showAll: Boolean): Boolean =
        isInstrument && !usesKoveBle && !name.isNullOrBlank() && (showAll || matches(name))
}

/** The decoder owns its input bitmap. Copy once only for an active instrument output. */
internal class VideoPreview {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var bitmap: Bitmap? = null
    private var serial = 0L
    private var frameObserver: Runnable? = null
    private val browserEncoder = Any()
    private val browserBuffer = java.io.ByteArrayOutputStream()
    private var browserBitmap: Bitmap? = null
    private var previewGeneration = 0L
    private var browserJpeg: Pair<Long, ByteArray>? = null
    private var batteryCard: BatteryCardFrame? = null

    @Synchronized
    fun setBatteryCard(text: BatteryCardFrame) {
        if (batteryCard == text) return
        batteryCard = text
        serial++
        frameObserver?.run()
    }

    @Synchronized
    fun update(frame: Bitmap) {
        val previous = bitmap
        val target = if (previous?.width == frame.width && previous.height == frame.height) {
            previous
        } else {
            previous?.recycle()
            Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888).also { bitmap = it }
        }
        Canvas(target).drawBitmap(frame, 0f, 0f, paint)
        serial++
        frameObserver?.run()
    }

    @Synchronized
    fun clear() {
        bitmap?.recycle()
        bitmap = null
        serial++
        previewGeneration++
        browserJpeg = null
    }

    fun browserFrame(): Pair<Long, ByteArray>? = synchronized(browserEncoder) {
        val (snapshot, frameSerial, generation) = synchronized(this) {
            val frame = bitmap ?: return null
            browserJpeg?.takeIf { it.first == serial }?.let { return it }
            val scale = minOf(1f, 960f / maxOf(frame.width, frame.height))
            val width = (frame.width * scale).toInt().coerceAtLeast(1)
            val height = (frame.height * scale).toInt().coerceAtLeast(1)
            val target = browserBitmap?.takeIf { it.width == width && it.height == height }
                ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                    browserBitmap?.recycle()
                    browserBitmap = it
                }
            Canvas(target).drawBitmap(frame, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), paint)
            Triple(target, serial, previewGeneration)
        }
        browserBuffer.reset()
        if (!snapshot.compress(Bitmap.CompressFormat.JPEG, 70, browserBuffer)) return null
        val jpeg = browserBuffer.toByteArray()
        synchronized(this) {
            if (generation != previewGeneration) null
            else (frameSerial to jpeg).also { browserJpeg = it }
        }
    }

    fun source(profile: StreamProfile, displayArea: OutputDisplayArea): MirrorSession.FrameSource = object : MirrorSession.FrameSource {
        private var drawn = -1L
        private var fresh = false
        private var updates = 0L
        private val area = RectF()
        private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun draw(canvas: Canvas, paint: Paint, frame: Int): Boolean = synchronized(this@VideoPreview) {
            val picture = bitmap ?: return@synchronized false
            if (drawn != serial) {
                val displayArea = displayArea.bounded(canvas.width, canvas.height)
                val usableWidth = canvas.width - displayArea.left - displayArea.right
                val usableHeight = canvas.height - displayArea.top - displayArea.bottom
                val bounds = profile.rect(picture.width, picture.height, usableWidth, usableHeight)
                area.set(displayArea.left + bounds[0], displayArea.top + bounds[1],
                    displayArea.left + bounds[2], displayArea.top + bounds[3])
                canvas.drawColor(Color.BLACK)
                canvas.save()
                canvas.clipRect(displayArea.left, displayArea.top, canvas.width - displayArea.right, canvas.height - displayArea.bottom)
                canvas.drawBitmap(picture, null, area, this@VideoPreview.paint)
                batteryCard?.let {
                    drawBatteryCard(canvas, cardPaint, it, displayArea.left.toFloat(), displayArea.top.toFloat(),
                        usableWidth.toFloat(), usableHeight.toFloat())
                }
                canvas.restore()
                drawn = serial
                fresh = true
                updates++
            }
            true
        }

        override fun hasFreshFrame(): Boolean = synchronized(this@VideoPreview) {
            bitmap != null && (drawn != serial || fresh)
        }
        override fun freshFrame() = fresh
        override fun observeFrames(listener: Runnable?): Boolean = synchronized(this@VideoPreview) {
            frameObserver = listener
            true
        }
        override fun freshFrames() = updates
        override fun submitted() { fresh = false }
    }
}

internal class InstrumentOutput(
    context: Context,
    route: P2pController.Route,
    profile: StreamProfile,
    preview: VideoPreview?,
    displayArea: OutputDisplayArea,
    thinkerRideBle: ThinkerRideBle? = null,
    onStatus: (String) -> Unit,
    onLog: (String) -> Unit,
    onFinished: (String?) -> Unit,
    onTransportLost: (String) -> Unit,
) {
    private val session = MirrorSession(context, route, null, false, profile, preview?.source(profile, displayArea), object : MirrorSession.Listener {
        override fun log(message: String) {
            if (!message.startsWith("FPS：") && !message.startsWith("手机耗时") &&
                !message.startsWith("新来源帧") && !message.startsWith("封包/发送") &&
                !message.startsWith("节奏：") && !message.startsWith("RTCP #") &&
                !message.startsWith("KCP待确认")) onLog(message)
        }
        override fun stats(message: String) = onStatus(message)
        override fun finished() = onFinished(null)
        override fun finished(reason: String?) = onFinished(reason)
        override fun transportLost(reason: String) = onTransportLost(reason)
    }, thinkerRideBle)

    fun run() = session.run()
    fun stop() = session.stop()

    companion object {
        const val WIDTH = 848
        const val HEIGHT = 480
        const val FPS = 20
    }
}
