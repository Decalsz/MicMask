package com.taocrypt.micmask.inject

/**
 * 应用分身 uid 的纯规则（不碰 Android API、不调 tr()，JVM 单测 CloneUidsTest）。
 *
 * 安卓多用户：uid = userId × 100000 + appId，同一个包在主空间和分身用户（MIUI 双开 user 999、
 * AOSP 14 克隆档案、ColorOS / vivo 分身用户等）里 appId 相同、uid 不同。
 * 「指定 App」模式下 AudioMixingRule 按 uid 精确匹配，所以要把分身用户下的 uid 一并加进规则。
 * 虚拟空间类双开（平行空间等，宿主进程里跑）不是系统用户，不在这里处理。
 */
object CloneUids {
    /** AOSP UserHandle.PER_USER_RANGE */
    const val PER_USER_RANGE = 100000
    /** AOSP Process.FIRST_APPLICATION_UID / LAST_APPLICATION_UID */
    const val FIRST_APP_ID = 10000
    const val LAST_APP_ID = 19999
    /** 一次变声中「录音时才发现的分身 uid」最多补几个（防止异常情况下反复重新接管） */
    const val MAX_RUNTIME_ADDS = 8

    fun appId(uid: Int): Int = uid % PER_USER_RANGE
    fun userId(uid: Int): Int = uid / PER_USER_RANGE
    fun uidOf(userId: Int, appId: Int): Int = userId * PER_USER_RANGE + appId % PER_USER_RANGE

    /** 普通第三方应用的 appId（系统 uid、隔离进程 uid 99000+ 等都不算） */
    fun isAppUid(uid: Int): Boolean = uid >= 0 && appId(uid) in FIRST_APP_ID..LAST_APP_ID

    /**
     * 解析 `pm list users` / `cmd user list` 的输出，取出用户 id。
     * 例：「Users:\n\tUserInfo{0:机主:c13} running\n\tUserInfo{999:XSpace:801010} running」→ [0, 999]
     */
    fun parsePmUsers(text: String): List<Int> =
        Regex("""UserInfo\{(\d+):""").findAll(text).mapNotNull { it.groupValues[1].toIntOrNull() }.distinct().toList()

    /**
     * 合并：保持 [base] 原顺序，再按出现顺序追加 [extra] 里没有的 uid。
     */
    fun merge(base: IntArray, extra: Collection<Int>): IntArray {
        val out = LinkedHashSet<Int>()
        base.forEach { out += it }
        extra.forEach { out += it }
        return out.toIntArray()
    }

    /**
     * 录音会话里出现的 uid [u] 是不是某个目标的分身（appId 相同、uid 还不在规则里）。
     * [targetAppIds] = 目标包名对应的 appId；[excluded] = 自己（注入进程 / MicMask App / 录音身份）的 uid。
     */
    fun isNewClone(u: Int, targetUids: IntArray, targetAppIds: Set<Int>, excluded: Set<Int>): Boolean =
        isAppUid(u) && u !in targetUids && u !in excluded && appId(u) in targetAppIds

    /** 日志：「com.tencent.mm → uid 10234,99910234」 */
    fun line(pkg: String, uids: Collection<Int>): String = "$pkg → uid ${uids.joinToString(",")}"
}
