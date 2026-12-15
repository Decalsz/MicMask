package com.taocrypt.micmask.inject

/**
 * 注入进程模型目录（/data/local/tmp/micmask-models）自检的纯规则（round5；不碰 Android API、不调 tr()，JVM 单测 ModelDirDiagTest）。
 *
 * 12-10 vivo V2307A：注入进程建不了这个目录，mkdirs() 返回值没人看，之后传模型时 open("….part") 报 ENOENT，
 * 界面显示「传模型失败：ERROR|ErrnoException: open failed: ENOENT」，用户以为是导入的模型坏了。
 * 现在：启动时 lstat 看清路径是什么（不存在 / 目录 / 软链接（目标是否存在）/ 普通文件），失效软链接和普通文件删掉重建；
 * 建不了时记下真实 errno 回报 App（错误文字以 [TAG] 开头），App 换成人话。
 */
object ModelDirDiag {
    /** 注入端回报的错误前缀（App 据此识别） */
    const val TAG = "MODELDIR|"

    enum class Kind { MISSING, DIR, LINK_OK, LINK_DANGLING, FILE, OTHER, UNKNOWN }

    /** 该怎么处理这条路径 */
    enum class Action { OK, MKDIR, REMOVE_AND_MKDIR, FAIL }

    fun action(k: Kind, writable: Boolean): Action = when (k) {
        Kind.DIR, Kind.LINK_OK -> if (writable) Action.OK else Action.FAIL
        Kind.MISSING -> Action.MKDIR
        Kind.LINK_DANGLING, Kind.FILE -> Action.REMOVE_AND_MKDIR
        Kind.OTHER, Kind.UNKNOWN -> Action.FAIL
    }

    fun kindName(k: Kind): String = when (k) {
        Kind.MISSING -> "不存在"
        Kind.DIR -> "目录"
        Kind.LINK_OK -> "软链接（目标存在）"
        Kind.LINK_DANGLING -> "失效软链接（目标不存在）"
        Kind.FILE -> "普通文件"
        Kind.OTHER -> "其他类型"
        Kind.UNKNOWN -> "读不到（lstat 失败）"
    }

    /** 日志 / 回报用的一行：路径、类型、父目录、errno、uid */
    fun detail(path: String, k: Kind, parent: Kind, errno: String?, uid: Int, link: String? = null): String =
        "$path：${kindName(k)}" + (link?.let { " → $it" } ?: "") + "；上级 /data/local/tmp：${kindName(parent)}" +
            (errno?.let { "；错误 $it" } ?: "") + "；进程 uid $uid"

    /** App 端：这条错误是不是模型目录建不了（新注入端带 [TAG]；旧注入端只有 ENOENT + 路径） */
    fun isModelDirError(err: String?): Boolean {
        val e = err ?: return false
        return e.contains(TAG) || (e.contains("ENOENT") && (e.contains("micmask-models") || e.contains("open failed")))
    }

    /** 从错误文字里取出给用户看的详情（去掉 ERROR| / 异常类名前缀） */
    fun extract(err: String): String {
        val i = err.indexOf(TAG)
        return if (i >= 0) err.substring(i + TAG.length).trim() else err.removePrefix("ERROR|").trim()
    }
}
