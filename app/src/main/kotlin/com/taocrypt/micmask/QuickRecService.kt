package com.taocrypt.micmask

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs

/**
 * 快捷录音（feat/meanvc2 P3）：可拖动的系统悬浮窗（开始 / 停止 / 计时 / 完成 / 关闭），录完把 WAV 交回调用方。
 * 可复用：提取音色模型、音效包「添加音效」、本地音频「导入」都用它，[QuickRec.target] 区分调用方，结果经 [QuickRec.result] 交给 MainViewModel。
 *
 * 录音源：
 *  - 麦克风：App 进程 AudioRecord（MIC），48 kHz 单声道 16 bit；
 *  - 其他 App 正在播放的声音（Android 10+）：MediaProjection + AudioPlaybackCaptureConfiguration（媒体 / 游戏 / 未知用途），
 *    需要用户同意「屏幕录制」授权（只取声音，不录画面）。对禁止捕获的 App（allowAudioPlaybackCapture=false、通话等）录到的是全 0，
 *    悬浮窗会提示，录完全是静音时不交回。Android 9 及以下只有麦克风。
 * 前台服务类型：麦克风 = microphone，系统声音 = mediaProjection（Android 14 起拿 MediaProjection 前必须已是该类型的前台服务）。
 * 悬浮窗权限沿用 [FloatingPlayService.canDraw]（OverlayPerm 三路判断）。
 */
class QuickRecService : Service() {
    companion object {
        private const val EXTRA_SRC = "src"
        private const val EXTRA_TARGET = "target"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        private const val ACTION_CLOSE = "com.taocrypt.micmask.action.QUICKREC_CLOSE"
        private const val CH_ID = "micmask_quickrec"
        private const val CH_NAME = "快捷录音"
        private const val NOTI_ID = 0xA772
        const val SR = 48000
        /** 最长 5 分钟 */
        const val MAX_MS = 5 * 60_000L
        /** 最短 1 秒才能完成 */
        const val MIN_MS = 1000L

        @Volatile var running = false; private set

        /** 启动悬浮窗。[src] 0 麦克风 / 1 其他 App 的声音（需 [code]/[data] = 屏幕录制授权结果） */
        fun start(ctx: Context, target: String, src: Int, code: Int = 0, data: Intent? = null) {
            val i = Intent(ctx, QuickRecService::class.java).putExtra(EXTRA_TARGET, target).putExtra(EXTRA_SRC, src)
            if (data != null) i.putExtra(EXTRA_CODE, code).putExtra(EXTRA_DATA, data)
            runCatching { ctx.startForegroundService(i) }.onFailure { L.w("快捷录音：启动失败 ${it.message}"); Toast.makeText(ctx, tr("快捷录音启动失败：{0}", it.message ?: ""), Toast.LENGTH_LONG).show() }
        }
    }

    private val h = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var root: View? = null
    private var timeTv: TextView? = null
    private var hintTv: TextView? = null
    private var recBtn: TextView? = null
    private var doneBtn: TextView? = null

    private var target = ""
    private var src = 0
    private var projection: MediaProjection? = null
    @Volatile private var recording = false
    @Volatile private var recMs = 0L
    @Volatile private var peak = 0
    @Volatile private var silentMs = 0L
    private var th: Thread? = null
    private var out: File? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() { super.onCreate(); L.init(applicationContext); I18n.init(applicationContext); running = true }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CLOSE) { close(false); return START_NOT_STICKY }
        if (root != null) { Toast.makeText(this, tr("快捷录音悬浮窗已经开着"), Toast.LENGTH_SHORT).show(); return START_NOT_STICKY }
        target = intent?.getStringExtra(EXTRA_TARGET) ?: ""
        src = intent?.getIntExtra(EXTRA_SRC, 0) ?: 0
        if (src == 1 && Build.VERSION.SDK_INT < 29) src = 0
        try { startFg() } catch (t: Throwable) {
            L.e("快捷录音：前台服务启动失败", t); Toast.makeText(this, tr("快捷录音启动失败：{0}", t.message ?: ""), Toast.LENGTH_LONG).show(); stopSelf(); return START_NOT_STICKY
        }
        if (src == 1) {
            val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
            @Suppress("DEPRECATION") val data: Intent? = intent?.getParcelableExtra(EXTRA_DATA)
            projection = runCatching {
                (getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).getMediaProjection(code, data!!)
            }.onFailure { L.e("快捷录音：拿不到 MediaProjection", it) }.getOrNull()
            if (projection == null) { Toast.makeText(this, tr("没有拿到录制授权，无法录其他 App 的声音"), Toast.LENGTH_LONG).show(); close(false); return START_NOT_STICKY }
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { L.i("快捷录音：MediaProjection 已被系统停止"); h.post { if (recording) stopRec() } }
            }, h)
        }
        if (!FloatingPlayService.canDraw(this, "快捷录音")) {
            Toast.makeText(this, tr("请先授予「显示在其他应用上层」权限"), Toast.LENGTH_LONG).show(); close(false); return START_NOT_STICKY
        }
        addWindow()
        L.i("快捷录音：悬浮窗已显示（调用方 $target，录音源 ${if (src == 1) "其他 App 的声音" else "麦克风"}）")
        return START_NOT_STICKY
    }

    private fun startFg() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CH_ID, tr(CH_NAME), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val close = PendingIntent.getService(this, 2, Intent(this, QuickRecService::class.java).setAction(ACTION_CLOSE), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, CH_ID).setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(tr("快捷录音悬浮窗已开启"))
            .setContentText(if (src == 1) tr("录其他 App 正在播放的声音，录完点「完成」回到 MicMask") else tr("录麦克风，录完点「完成」回到 MicMask"))
            .addAction(Notification.Action.Builder(null, tr("关闭"), close).build())
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) {
            // 录系统声音也要 RECORD_AUDIO，一并声明 microphone
            val type = if (src == 1) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(NOTI_ID, n, type)
        } else startForeground(NOTI_ID, n)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun btn(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t; textSize = 14f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(12), dp(6), dp(12), dp(6))
        background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(0xFF3A4656.toInt()) }
        setOnClickListener { onClick() }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addWindow() {
        val w = getSystemService(Context.WINDOW_SERVICE) as WindowManager; wm = w
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(10))
            background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(0xEE1B2430.toInt()); setStroke(dp(1), 0xFF5CE1E6.toInt()) }
            elevation = 8f
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply { text = if (src == 1) tr("录其他 App 的声音") else tr("录麦克风"); textSize = 12f; setTextColor(0xFF9FB3C8.toInt()) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(TextView(this).apply { text = "✕"; textSize = 15f; setTextColor(0xFF9FB3C8.toInt()); setPadding(dp(10), dp(2), dp(2), dp(2)); setOnClickListener { close(false) } })
        box.addView(head)
        timeTv = TextView(this).apply { text = "00:00"; textSize = 22f; setTextColor(0xFF5CE1E6.toInt()); typeface = Typeface.MONOSPACE; gravity = Gravity.CENTER }
        box.addView(timeTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        hintTv = TextView(this).apply { text = tr("点「开始」录音"); textSize = 11f; setTextColor(0xFF9FB3C8.toInt()); gravity = Gravity.CENTER; maxWidth = dp(200) }
        box.addView(hintTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) }
        recBtn = btn(tr("开始")) { if (recording) stopRec() else startRec() }
        doneBtn = btn(tr("完成")) { finish() }.apply { alpha = 0.4f; isEnabled = false }
        row.addView(recBtn); row.addView(View(this), LinearLayout.LayoutParams(dp(8), 1)); row.addView(doneBtn)
        box.addView(row)
        val p = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            val sp = Prefs.main(applicationContext); x = sp.getInt("qrec_x", dp(24)); y = sp.getInt("qrec_y", dp(200))
        }
        // 拖动：按住空白处或计时区拖；按钮自己处理点击
        val drag = object : View.OnTouchListener {
            var dx = 0f; var dy = 0f; var sx = 0; var sy = 0
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = p.x; sy = p.y; return true }
                    MotionEvent.ACTION_MOVE -> { p.x = sx + (e.rawX - dx).toInt(); p.y = sy + (e.rawY - dy).toInt(); runCatching { w.updateViewLayout(box, p) }; return true }
                    MotionEvent.ACTION_UP -> { Prefs.main(applicationContext).edit().putInt("qrec_x", p.x).putInt("qrec_y", p.y).apply(); return true }
                }
                return false
            }
        }
        box.setOnTouchListener(drag); timeTv?.setOnTouchListener(drag); hintTv?.setOnTouchListener(drag)
        runCatching { w.addView(box, p) }.onFailure {
            L.e("快捷录音：悬浮窗添加失败", it); Toast.makeText(this, tr("悬浮窗添加失败：{0}", it.message), Toast.LENGTH_LONG).show(); close(false); return
        }
        root = box
    }

    @SuppressLint("MissingPermission")
    private fun buildRecord(): AudioRecord {
        val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SR).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
        val min = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(SR / 5)
        val b = AudioRecord.Builder().setAudioFormat(fmt).setBufferSizeInBytes(min * 2)
        val pj = projection
        if (src == 1 && pj != null && Build.VERSION.SDK_INT >= 29) {
            b.setAudioPlaybackCaptureConfig(AudioPlaybackCaptureConfiguration.Builder(pj)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME).addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build())
        } else b.setAudioSource(MediaRecorder.AudioSource.MIC)
        return b.build()
    }

    private fun startRec() {
        if (recording) return
        val rec = runCatching { buildRecord() }.getOrElse { L.e("快捷录音：AudioRecord 创建失败", it); hintTv?.text = tr("录音启动失败：{0}", it.message ?: ""); return }
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); hintTv?.text = tr("录音启动失败：麦克风可能被占用"); return }
        val dir = File(cacheDir, "quickrec").apply { mkdirs(); listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 86_400_000L) it.delete() } }
        val f = File(dir, tr("快捷录音") + " " + java.text.SimpleDateFormat("MMdd-HHmmss", java.util.Locale.ROOT).format(java.util.Date()) + ".wav")
        out = f; recMs = 0; peak = 0; silentMs = 0; recording = true
        recBtn?.text = tr("停止"); doneBtn?.isEnabled = false; doneBtn?.alpha = 0.4f
        hintTv?.text = if (src == 1) tr("正在录其他 App 的声音…") else tr("正在录麦克风…")
        th = Thread({
            var bytes = 0L
            try {
                RandomAccessFile(f, "rw").use { raf ->
                    raf.setLength(0); raf.write(ByteArray(44))
                    val buf = ShortArray(SR / 50); val bb = ByteArray(buf.size * 2)
                    rec.startRecording()
                    while (recording && recMs < MAX_MS) {
                        val n = rec.read(buf, 0, buf.size)
                        if (n <= 0) { if (n < 0) { L.w("快捷录音：read=$n"); break }; continue }
                        var pk = 0
                        for (i in 0 until n) { val s = buf[i].toInt(); val a = abs(s); if (a > pk) pk = a; bb[2 * i] = (s and 0xff).toByte(); bb[2 * i + 1] = ((s shr 8) and 0xff).toByte() }
                        raf.write(bb, 0, n * 2); bytes += n * 2
                        if (pk > peak) peak = pk
                        silentMs = if (pk < 4) silentMs + n * 1000L / SR else 0
                        recMs = bytes / 2 * 1000 / SR
                    }
                    wavHeader(raf, bytes)
                }
            } catch (t: Throwable) { L.e("快捷录音：录音线程异常", t) }
            finally { runCatching { rec.stop() }; rec.release() }
            if (recMs >= MAX_MS) h.post { if (recording) stopRec() }
        }, "quickrec").apply { start() }
        tick()
        L.i("快捷录音：开始录音 → ${f.name}")
    }

    /** 回填 44 字节 WAV 头（PCM 16 bit 单声道 [SR]） */
    private fun wavHeader(raf: RandomAccessFile, pcm: Long) {
        val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt((36 + pcm).toInt()); b.put("WAVEfmt ".toByteArray()); b.putInt(16)
        b.putShort(1); b.putShort(1); b.putInt(SR); b.putInt(SR * 2); b.putShort(2); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(pcm.toInt())
        raf.seek(0); raf.write(b.array())
    }

    private fun tick() {
        if (!recording) return
        val s = recMs / 1000
        timeTv?.text = "%02d:%02d".format(java.util.Locale.ROOT, s / 60, s % 60)
        if (src == 1 && silentMs >= 3000) hintTv?.text = tr("一直是静音：正在播放的 App 可能禁止录制它的声音（部分音乐、视频、通话 App），换个 App 或改用麦克风")
        else if (src == 1) hintTv?.text = tr("正在录其他 App 的声音…")
        h.postDelayed({ tick() }, 200)
    }

    private fun stopRec() {
        if (!recording) return
        recording = false
        runCatching { th?.join(1500) }; th = null
        recBtn?.text = tr("重录")
        val ok = recMs >= MIN_MS
        doneBtn?.isEnabled = ok; doneBtn?.alpha = if (ok) 1f else 0.4f
        val s = recMs / 1000
        timeTv?.text = "%02d:%02d".format(java.util.Locale.ROOT, s / 60, s % 60)
        hintTv?.text = when {
            !ok -> tr("太短了，至少录 1 秒")
            peak < 4 -> tr("录到的全是静音：正在播放的 App 可能禁止录制它的声音，重录或改用麦克风")
            else -> tr("已录 {0} 秒，点「完成」回到 MicMask", s)
        }
        L.i("快捷录音：停止 ${recMs}ms 峰值 $peak")
    }

    private fun finish() {
        if (recording) stopRec()
        val f = out
        if (f == null || !f.isFile || recMs < MIN_MS) return
        if (peak < 4) { Toast.makeText(this, tr("录到的全是静音，没有交回：正在播放的 App 可能禁止录制它的声音"), Toast.LENGTH_LONG).show(); return }
        QuickRec.result.value = QuickRec.Result(target, f, src, recMs)
        L.i("快捷录音：完成，交回 $target（${f.name} ${recMs}ms）")
        // 回到调用方：把 MicMask 拉回前台（有悬浮窗权限，后台启动 Activity 不受限）
        runCatching { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
            .onFailure { L.w("快捷录音：回到 MicMask 失败 ${it.message}") }
        close(true)
    }

    private fun close(delivered: Boolean) {
        recording = false
        runCatching { th?.join(1500) }; th = null
        if (!delivered) out?.delete()
        root?.let { r -> runCatching { wm?.removeView(r) } }; root = null
        runCatching { projection?.stop() }; projection = null
        h.removeCallbacksAndMessages(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { running = false; if (root != null) close(false); super.onDestroy() }
}

/** 快捷录音的调用方约定与结果（App 进程内单例） */
object QuickRec {
    const val TARGET_MV2 = "mv2"
    const val TARGET_SFX = "sfx"
    const val TARGET_LOCAL = "local"
    class Result(val target: String, val file: File, val src: Int, val ms: Long)
    val result = MutableStateFlow<Result?>(null)
    /** 录屏授权意图（只用于拿 MediaProjection 录声音） */
    fun captureIntent(ctx: Context): Intent = (ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).createScreenCaptureIntent()
    val playbackSupported get() = Build.VERSION.SDK_INT >= 29
}
