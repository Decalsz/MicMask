package com.taocrypt.micmask

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * uiround2：快捷设置磁贴（uiround3：名称改为「MicMask」，两种语言一致不翻译；图标改用 MicMask 标志的单色矢量 ic_qs_micmask（由官方标志 SVG 生成），系统按亮暗着色）——点一下开 / 关实时变声，磁贴亮暗随变声状态同步。
 *
 * - 关：直接复用 MainViewModel.toggleLive()（App 进程里没有界面时退回 MicInjector.stopLive + LiveService.stop），停止不需要前台权限。
 * - 开：Android 12+ 不允许后台启动前台服务、Android 14 起麦克风类前台服务还要求在前台时启动，所以统一经 MainActivity：
 *   startActivityAndCollapse 打开 App（带 [EXTRA_TOGGLE]），App 在前台调用与「开始」按钮相同的 toggleLive()；
 *   启动后没有弹出缺模型 / 权限等说明就自动退回原来的应用（MainActivity.runTileToggle）。
 *   未就绪（缺模型、没授权 Shizuku、阻断公告等）时停在 App 里显示原有的提示与弹窗。
 * 状态同步：MainViewModel 在 liveOn 变化时调用 [requestUpdate]；磁贴每次被系统拉起监听（下拉快捷设置）时也会重读。
 */
class LiveTileService : TileService() {

    companion object {
        const val EXTRA_TOGGLE = "tile_toggle_live"

        /** 变声状态变了：请系统尽快让磁贴重读状态（没添加磁贴时系统忽略） */
        fun requestUpdate(ctx: Context) {
            runCatching { requestListeningState(ctx.applicationContext, ComponentName(ctx.applicationContext, LiveTileService::class.java)) }
        }

        private fun liveNow(): Boolean =
            MainViewModel.current?.state?.value?.liveOn == true || com.taocrypt.micmask.inject.MicInjector.liveOn
    }

    override fun onStartListening() {
        super.onStartListening()
        render()
    }

    override fun onClick() {
        super.onClick()
        runCatching { I18n.init(applicationContext) }
        val vm = MainViewModel.current
        if (liveNow()) {
            L.i("快捷设置磁贴：停止实时变声")
            if (vm != null) vm.toggleLive()
            else {
                com.taocrypt.micmask.inject.MicInjector.stopLive(applicationContext)
                LiveService.stop(applicationContext)
            }
            render()
            return
        }
        L.i("快捷设置磁贴：开始实时变声（经 App 前台启动）")
        val i = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_TOGGLE, true)
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 7, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            } else {
                @Suppress("DEPRECATION") startActivityAndCollapse(i)
            }
        }.onFailure { L.w("快捷设置磁贴：打开 App 失败：${it.message}") }
    }

    private fun render() {
        val t = qsTile ?: return
        runCatching { I18n.init(applicationContext) }
        val on = liveNow()
        t.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = "MicMask"
        t.icon = Icon.createWithResource(this, R.drawable.ic_qs_micmask)
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = if (on) tr("变声中") else tr("已关闭")
        t.contentDescription = "MicMask，" + (if (on) tr("变声中") else tr("已关闭"))
        runCatching { t.updateTile() }
    }
}
