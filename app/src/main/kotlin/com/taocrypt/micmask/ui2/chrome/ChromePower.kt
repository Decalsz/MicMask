// MicMask：系统省电模式感知 + 系统「动画时长缩放」读取（外观「省电模式时关闭模糊」、OS3 动态背景、展开 / 收起动画共用）。
// 思路参考 katiusu/NetPilot（Apache-2.0）的 core/PowerSaveWatcher.kt：进程内只注册一次 ACTION_POWER_SAVE_MODE_CHANGED，
// 各处读同一份状态。本文件为 MicMask 自写（改为 StateFlow，Compose 可直接订阅），GPL-3.0。
package com.taocrypt.micmask.ui2.chrome

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 系统省电模式（PowerManager.isPowerSaveMode）。读不到时按「没开」处理：宁可多一点功耗，也不误降画质 */
object PowerSave {
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on
    @Volatile private var registered = false

    /** 幂等：第一次调用时读一次当前值并注册广播 */
    fun install(ctx: Context) {
        val app = ctx.applicationContext
        _on.value = read(app)
        if (registered) return
        registered = true
        runCatching {
            ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
                override fun onReceive(c: Context?, i: Intent?) {
                    if (i?.action != PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) return
                    val v = read(app)
                    if (v != _on.value) {
                        _on.value = v
                        runCatching { com.taocrypt.micmask.L.i(if (v) "系统省电模式：开（按外观设置关闭模糊 / 动态背景动画）" else "系统省电模式：关") }
                    }
                }
            }, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        }.onFailure { runCatching { com.taocrypt.micmask.L.w("注册省电模式监听失败：${it.message ?: it.javaClass.simpleName}") } }
    }

    private fun read(ctx: Context): Boolean = runCatching {
        (ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode ?: false
    }.getOrDefault(false)
}

/** 当前是否处于系统省电模式（随系统切换实时更新） */
@Composable
fun rememberPowerSave(): Boolean {
    val ctx = LocalContext.current
    remember { PowerSave.install(ctx) }
    val on by PowerSave.on.collectAsState()
    return on
}

/** 系统开发者选项「动画程序时长缩放」，「移除动画」= 0 */
fun animatorScale(ctx: Context): Float = runCatching {
    Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
}.getOrDefault(1f)

/** 系统是否关闭了动画（时长缩放为 0）。Compose 动画本身也跟随这个缩放，这里用来直接跳过展开 / 收起的过渡与动态背景 */
@Composable
fun rememberAnimationsOff(): Boolean {
    val ctx = LocalContext.current
    return remember(ctx) { animatorScale(ctx) == 0f }
}
