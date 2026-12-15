package com.taocrypt.micmask.repo

/** round5：下载入口先看有没有启用的模型仓库（纯逻辑，单测见 FgStopGateTest.repoGate） */
object RepoGate {
    /** 已启用仓库的地址列表里一个有效的都没有 */
    fun none(enabledUrls: List<String>): Boolean = enabledUrls.none { it.isNotBlank() }
}
