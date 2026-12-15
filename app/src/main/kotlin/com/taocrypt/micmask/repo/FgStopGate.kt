package com.taocrypt.micmask.repo

/**
 * 前台服务「启动后很快就停」的配对规则（round5；纯逻辑，JVM 单测 FgStopGateTest）。
 *
 * 12-15 vivo V2329A 实测：下载 MeanVC2 时没有启用仓库，下载代码立刻抛错，finally 里 stopService 发生在服务 onStartCommand /
 * startForeground 之前，系统按「startForegroundService 之后没调 startForeground」抛 ForegroundServiceDidNotStartInTimeException，
 * 主线程崩溃。任何「start 后很快失败 / 结束」的下载都会这样。
 * 现在：服务没 startForeground 之前不 stopService，只记「待停」；onStartCommand 先 startForeground、再看到「待停」就 stopSelf。
 */
class FgStopGate {
    @Volatile private var fg = false
    @Volatile private var pendingStop = false

    /** 调 startForegroundService 前：新的一轮 */
    @Synchronized fun onStartRequested() { pendingStop = false; fg = false }

    /** 服务 onStartCommand 里 startForeground 成功后调：返回 true = 之前已经要求停，现在 stopSelf */
    @Synchronized fun onForeground(): Boolean { fg = true; return pendingStop }

    /** 要停：返回 true = 服务已 startForeground，可以直接 stopService；false = 先记下，等 onStartCommand 再停 */
    @Synchronized fun onStopRequested(): Boolean { pendingStop = true; return fg }

    /** 服务销毁 */
    @Synchronized fun onDestroyed() { fg = false; pendingStop = false }
}
