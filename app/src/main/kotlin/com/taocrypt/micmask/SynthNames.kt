package com.taocrypt.micmask

import java.io.File

/**
 * 实时合成器的「标准名」（App 交给注入进程时用的统一文件名，注入进程不用管是哪个音色）。
 *
 * 2.1.4-alpha.9 起标准名前缀是 micmask：micmask_stream_{qdq,b50_qdq,fp32,d8,compat}.onnx、micmask_stream_index.bin。
 * 以前沿用 atri48_stream_*（和默认音色 ID atri48 同名）。两者现在分开：
 *  - [CANON]：只用于 App ↔ 注入进程之间的名字和注入进程目录里的文件名；
 *  - 默认音色 ID 仍是 atri48（[ModelStore.DEFAULT_VOICE]），手机上默认音色的文件仍叫 atri48_stream_*.onnx，不改名。
 * 注入进程目录里旧版留下的 atri48_stream_* 由 [pruneLegacy] 清掉（App 模型目录不经过这里，不受影响）。
 * 纯 java.io，无 Android 依赖（JVM 单测直接测）。
 */
object SynthNames {
    /** 标准名前缀 */
    const val CANON = "micmask"
    /** 旧标准名前缀（≤ 2.1.4-alpha.8），只用于清理 / 迁移注入进程目录里的旧文件 */
    const val LEGACY = "atri48"
    private const val STREAM = "_stream"

    /** 是不是（新）标准名合成器 / 索引 */
    fun isCanon(name: String) = name.startsWith(CANON + STREAM)

    /** 标准名 → 某音色在手机上的文件名（micmask_stream_qdq.onnx + 音色 abc → abc_stream_qdq.onnx） */
    fun voiceFile(voice: String, canonical: String) =
        if (isCanon(canonical)) voice + canonical.removePrefix(CANON) else canonical

    /** 音色文件名（已拆出音色 ID [voice]）→ 标准名 */
    fun canonOf(file: String, voice: String) = CANON + file.removePrefix(voice)

    /** 新标准名 → 旧标准名（迁移测速配置、找旧文件用）；不是标准名原样返回 */
    fun legacyName(name: String) = if (isCanon(name)) LEGACY + name.removePrefix(CANON) else name

    /** 旧标准名 → 新标准名；不是旧标准名原样返回 */
    fun fromLegacy(name: String) = if (LEGACY_FILE.matches(name)) CANON + name.removePrefix(LEGACY) else name

    /** 注入进程目录里旧标准名的模型文件（含拷贝中途留下的 .part） */
    val LEGACY_FILE = Regex("^" + LEGACY + "_stream(?:(?:_b50)?_(?:qdq|fp32|d8|compat)\\.onnx|_index\\.bin)(?:\\.part)?$")
    /** 缓存目录里属于旧标准名模型的条目：.ortcache/<文件名>.<大小>…ort、.voccache/<去扩展名>__…（含 NEON 拆分、天玑 .mtk / 骁龙 .qnn 编译缓存、.running 标记） */
    private val LEGACY_CACHE = Regex("^" + LEGACY + "_stream(?:_b50)?_(?:qdq|fp32|d8|compat)(?:\\.onnx\\.|__).*")
    private val CACHE_DIRS = listOf(".ortcache", ".voccache")

    /**
     * 收到新标准名 [name]（[size] 字节）、目标目录 [dir] 里还没有它，但同目录有内容相同的旧标准名文件（合成器按内容分目录，
     * 同目录同大小 = 同一个模型）→ 直接改名接着用：省一次 40–80 MB 拷贝，修改时间不变（测速配置迁移要靠它）。返回是否改了名。
     */
    fun adoptLegacy(dir: File, name: String, size: Long): Boolean {
        if (!isCanon(name)) return false
        val dst = File(dir, name)
        if (dst.exists()) return false
        val old = File(dir, legacyName(name))
        return old.isFile && old.length() == size && old.renameTo(dst)
    }

    class Pruned(val files: Int, val bytes: Long, val renamed: Int)

    /**
     * 清理注入进程目录 [root]（含所有 s_* 合成器目录与各自的 .ortcache / .voccache，以及根目录的缓存）里旧标准名 atri48_stream_* 的
     * 文件，一次扫完所有音色：
     *  - s_* 目录里的旧名模型：同目录还没有新名文件 → 改成新名留着（别的音色下次切回来不用重拷、测速配置还能迁移）；已有新名 → 删掉；
     *  - 拷贝中途留下的 .part、根目录平铺的旧名文件 → 删掉；
     *  - 旧名模型的缓存（.ort、NEON 拆分、天玑 / 骁龙编译缓存，名字含旧前缀）→ 一律删掉，用到时按新名重新生成。
     * [inUse] = 正在用的文件绝对路径：这些文件及其缓存不动。幂等：清完再跑没有可做的事（全 0）。
     */
    fun pruneLegacy(root: File, inUse: Set<String>): Pruned {
        var n = 0; var b = 0L; var mv = 0
        fun kill(f: File) {
            val sz = if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else f.length()
            if (if (f.isDirectory) f.deleteRecursively() else f.delete()) { n++; b += sz }
        }
        val dirs = listOf(root) + (root.listFiles()?.filter { it.isDirectory && it.name.startsWith("s_") } ?: emptyList())
        for (d in dirs) {
            val legacy = d.listFiles()?.filter { it.isFile && LEGACY_FILE.matches(it.name) }.orEmpty()
            // 正在用的旧名文件（理论上不会有：新版 App 只送新名）连同它的缓存一起留着
            val keep = legacy.filter { it.absolutePath in inUse }.map { it.name }
            fun kept(entry: String) = keep.any { k -> entry.startsWith("$k.") || entry.startsWith(k.removeSuffix(".onnx") + "__") }
            for (f in legacy) {
                if (f.absolutePath in inUse) continue
                val dst = File(d, fromLegacy(f.name))
                if (d != root && !f.name.endsWith(".part") && !dst.exists() && f.renameTo(dst)) mv++ else kill(f)
            }
            for (c in CACHE_DIRS) File(d, c).listFiles()?.filter { LEGACY_CACHE.matches(it.name) && !kept(it.name) && it.absolutePath !in inUse }?.forEach(::kill)
        }
        return Pruned(n, b, mv)
    }
}
