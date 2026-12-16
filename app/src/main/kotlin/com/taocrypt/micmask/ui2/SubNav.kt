package com.taocrypt.micmask.ui2

/**
 * uiround3：二级页返回栈的纯逻辑（V2App 用 rememberSaveable 存一份 List<String>，栈顶 = 当前二级页，空 = 主页）。
 * - [push]：打开页面压栈；已是栈顶不变；栈里已有该页（如 关于 → 日志 → … 再回到关于的入口）则退回到那一层，不产生循环。
 * - [pop]：弹出栈顶，回到打开它的页面；栈空 = 主页。
 * 左上角返回按钮与系统返回（手势 / 返回键）都走 pop，返回目标一致。
 */
object SubNav {
    /** 防御性上限：正常操作最多两三层 */
    const val MAX_DEPTH = 16

    fun push(stack: List<String>, page: String): List<String> {
        if (stack.lastOrNull() == page) return stack
        val i = stack.indexOf(page)
        if (i >= 0) return stack.subList(0, i + 1).toList()
        val next = stack + page
        return if (next.size > MAX_DEPTH) next.takeLast(MAX_DEPTH) else next
    }

    fun pop(stack: List<String>): List<String> = if (stack.isEmpty()) stack else stack.dropLast(1)
}
