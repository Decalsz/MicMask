package com.taocrypt.micmask.repo

/** round5：下载入口先看有没有启用的模型仓库；round6：再看已启用的里有没有官方仓库（纯逻辑，单测见 FgStopGateTest.repoGate / RepoGateTest） */
object RepoGate {
    /** 已启用仓库的地址列表里一个有效的都没有 */
    fun none(enabledUrls: List<String>): Boolean = enabledUrls.none { it.isNotBlank() }

    enum class State { NONE, NO_OFFICIAL, OK }

    /**
     * round6：下载前的仓库判定。官方识别与「添加仓库」时的说明 / 风险确认用同一套 [OfficialRepo.isOfficial]（地址含 Taocrypt/MicMask），
     * 不另写地址。没有启用仓库 → [State.NONE]；启用了但都不是官方仓库（基础模型、MeanVC2 等可能缺）→ [State.NO_OFFICIAL]。
     */
    fun check(enabledUrls: List<String>): State {
        val urls = enabledUrls.filter { it.isNotBlank() }
        return when {
            urls.isEmpty() -> State.NONE
            urls.none { OfficialRepo.isOfficial(it) } -> State.NO_OFFICIAL
            else -> State.OK
        }
    }

    /** 本次进程里用户在「没有官方仓库」提示上点过「仍然下载」就不再拦（[acked]）；没有启用仓库总是拦 */
    fun blocks(s: State, acked: Boolean): Boolean = s == State.NONE || (s == State.NO_OFFICIAL && !acked)
}
