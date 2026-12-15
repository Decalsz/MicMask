package com.taocrypt.micmask

/**
 * 音效包分组改名 / 移动的纯规则（round5；不碰 Android API、不调 tr()，JVM 单测 SfxGroupsTest）。
 * 分组 = files/sounds/<分组名>/ 目录；「效果包」是预设音效分组（界面显示「预设音效」），「本地」是本地音频。
 */
object SfxGroups {
    const val FX = "效果包"
    const val FX_SHOWN = "预设音效"
    const val LOCAL = "本地"

    /** 与 SoundBoard.safe 相同：去掉文件名非法字符、首尾空白，最长 40 字；空 → 默认名 */
    fun safe(n: String, empty: String = "素材"): String =
        n.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), "_").trim().take(40).ifEmpty { empty }

    /** 校验结果：ok 时 [name] 是规范化后的分组目录名 */
    sealed class Check {
        data class Ok(val name: String) : Check()
        object Empty : Check()
        object Reserved : Check()
        object Same : Check()
        data class Exists(val name: String) : Check()
    }

    /**
     * 新分组名（改名目标 / 移动到的新分组）。[current] = 改名时的原分组（移动时为 null）。
     * 空名（含全是空白 / 非法字符被去掉后为空）→ Empty；「本地」「效果包」「预设音效」→ Reserved（显示名「预设音效」只对应已有的预设分组）；
     * 与原分组相同 → Same；与已有其他分组重名（忽略大小写）→ Exists。
     */
    fun checkNew(input: String, existing: Collection<String>, current: String? = null): Check {
        val raw = input.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), "_").trim()
        if (raw.isEmpty() || raw.all { it == '_' || it == '.' }) return Check.Empty
        val n = safe(raw)
        if (n == LOCAL || n == FX || n == FX_SHOWN) return Check.Reserved
        if (current != null && n == current) return Check.Same
        existing.firstOrNull { it != current && it.equals(n, ignoreCase = true) }?.let { return Check.Exists(it) }
        return Check.Ok(n)
    }

    /** 移动到已有分组：界面上「预设音效」对应目录「效果包」 */
    fun dirOf(shown: String): String = if (shown == FX_SHOWN) FX else shown

    /** 目标分组里同名时自动加「 (2)」「 (3)」… */
    fun uniqueName(name: String, taken: (String) -> Boolean): String {
        if (!taken(name)) return name
        var k = 2
        while (taken("$name ($k)")) k++
        return "$name ($k)"
    }

    /** 素材 id = "分组/名字"：分组改名后把 id 换成新分组（其他 id 不变） */
    fun renameId(id: String, from: String, to: String): String = if (id.startsWith("$from/")) to + id.substring(from.length) else id

    /** packsOff（不在悬浮窗显示的分组）随分组改名迁移；关了的分组改名后仍关着 */
    fun renameOff(off: Set<String>, from: String, to: String): Set<String> = if (from in off) off - from + to else off
}
