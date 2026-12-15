package com.taocrypt.micmask

/** 文件大小显示（P3）：≥ 1 MB 显示「x.x MB」，小于 1 MB 显示「x KB」（至少 1 KB），0 显示「0 KB」。纯逻辑，不调 tr() */
object SizeFmt {
    fun of(bytes: Long): String = when {
        bytes <= 0L -> "0 KB"
        bytes < 1024L * 1024 -> "${maxOf(1L, (bytes + 512) / 1024)} KB"
        else -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1048576.0)
    }
}
