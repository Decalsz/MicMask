package com.taocrypt.micmask.inject

/**
 * 「指定 App」/ 进程内供音白名单的条目格式（round5：按用户分别勾选分身；纯逻辑，不碰 Android API、不调 tr()，JVM 单测 TargetSpecTest）。
 *
 * 配置仍是逗号分隔的字符串（prefs qqInjectTarget）/ 字符串集合（prefs zyg_targets），每个条目二选一：
 *  - `包名@userId`：只对该用户下的这个应用生效（新界面勾选写这种）。主空间写 `包名@0`（App 自己所在的用户）。
 *  - `包名`：旧配置（round5 之前）。含义保持不变 = 主空间 + 所有分身（注入端按 appId 自动补分身）。
 *    界面上它显示为该应用的每个用户项都已勾选；用户第一次改动这个应用的任一项时，才换成「当时列出的所有用户」的显式条目（惰性迁移）。
 *
 * 模块 targets.txt（进程内供音）：每个包先写一行裸包名（旧模块只认这个，等于不分用户），再写 `包名@userId` 行；
 * 新模块见到某包有 `@` 行就只在这些用户里加载，否则按裸包名（所有用户）。逻辑与 loader.cpp listed() 一致，见 [moduleHit]。
 */
object TargetSpec {
    data class Entry(val pkg: String, val user: Int?)

    private val PKG = Regex("[A-Za-z0-9_.]{3,220}")

    fun validPkg(p: String): Boolean = PKG.matches(p) && p.contains('.')

    fun parseToken(t: String): Entry? {
        val s = t.trim()
        if (s.isEmpty()) return null
        val at = s.indexOf('@')
        if (at < 0) return Entry(s, null)
        val u = s.substring(at + 1).toIntOrNull() ?: return null
        if (u < 0) return null
        return Entry(s.substring(0, at), u)
    }

    fun tokens(text: String): List<String> = text.split(',', ' ', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    fun parse(text: String): List<Entry> = tokens(text).mapNotNull { parseToken(it) }.distinct()

    fun token(pkg: String, user: Int): String = "$pkg@$user"

    fun pkgOf(token: String): String = token.trim().substringBefore('@')

    fun pkgs(tokens: Collection<String>): Set<String> = tokens.mapNotNull { parseToken(it)?.pkg }.toCollection(LinkedHashSet())

    /** 这一项（[pkg] 在用户 [user]）是否勾选：有旧的裸包名，或有对应的显式条目 */
    fun isOn(sel: Set<String>, pkg: String, user: Int): Boolean = pkg in sel || token(pkg, user) in sel

    /**
     * 勾 / 取消一项。旧的裸包名先展开成 [usersOfPkg]（界面当时列出的该包所有用户）的显式条目再改，
     * 这样一次改动只影响这一项，其余用户保持原来的「已勾选」。
     */
    fun toggle(sel: Set<String>, pkg: String, user: Int, usersOfPkg: Collection<Int>): Set<String> {
        val out = LinkedHashSet(sel)
        if (pkg in out) {
            out -= pkg
            (usersOfPkg + user).distinct().forEach { out += token(pkg, it) }
        }
        val t = token(pkg, user)
        if (t in out) out -= t else out += t
        return out
    }

    /** 包名 → 允许的用户（null = 不限，即旧配置的裸包名） */
    fun userFilter(sel: Collection<String>): Map<String, Set<Int>?> {
        val m = LinkedHashMap<String, Set<Int>?>()
        for (e in sel.mapNotNull { parseToken(it) }) {
            if (e.user == null) { m[e.pkg] = null; continue }
            if (m.containsKey(e.pkg) && m[e.pkg] == null) continue
            m[e.pkg] = (m[e.pkg] ?: emptySet()) + e.user
        }
        return m
    }

    /** 存回配置：去重、按包名再按用户排序 */
    fun format(sel: Collection<String>): String = sel.mapNotNull { parseToken(it) }.distinct()
        .sortedWith(compareBy<Entry>({ it.pkg }, { it.user ?: -1 })).joinToString(",") { if (it.user == null) it.pkg else token(it.pkg, it.user) }

    /** 进程内供音 targets.txt 内容（只含合法包名；每包一行裸包名兼容旧模块，再加 @ 行） */
    fun zygText(sel: Collection<String>): String {
        val f = userFilter(sel).filterKeys { validPkg(it) }
        if (f.isEmpty()) return ""
        val lines = ArrayList<String>()
        for (p in f.keys.sorted()) {
            lines += p
            f[p]?.sorted()?.forEach { lines += token(p, it) }
        }
        return lines.joinToString("\n", postfix = "\n")
    }

    /** 新模块 loader 的判定（与 loader.cpp listed() 一致）：某包有 @ 行就只认 base@userId，否则认裸包名 */
    fun moduleHit(text: String, base: String, userId: Int): Boolean {
        var bare = false; var per = false; var hit = false
        for (t in tokens(text)) {
            if (t == base) bare = true
            else if (t.startsWith("$base@")) { per = true; if (t.substring(base.length + 1).toIntOrNull() == userId) hit = true }
        }
        return if (per) hit else bare
    }

    /** 旧模块 loader 的判定（只认裸包名）：用于日志说明「旧模块不分用户」 */
    fun oldModuleHit(text: String, base: String): Boolean = tokens(text).any { it == base }
}
