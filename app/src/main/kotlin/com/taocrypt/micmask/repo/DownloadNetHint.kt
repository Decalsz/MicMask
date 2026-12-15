package com.taocrypt.micmask.repo

/**
 * 下载慢 / 中断时弹一次网络说明（dl-net-hint）。模型、音色、TTS、FCPE、声纹、NPU 组件下载入口调 [begin]，
 * 读数据时调 [bytes]，分片重试调 [retry]，失败时调 [failed]；同一次下载（两次 begin 之间）最多弹一次。
 * 全部 runCatching：JVM 单测里调到也不会因 Android 存根崩。
 */
object DownloadNetHint {
    /** 弹窗开关（V2App 根部渲染）；反馈分流选「下载慢 / 中断」也用它 */
    val show = androidx.compose.runtime.mutableStateOf(false)

    private class Session { val det = SlowDownloadDetector(); @Volatile var shown = false }
    @Volatile private var cur: Session? = null
    private fun session(): Session = cur ?: Session().also { cur = it }

    /** 新的一次下载开始；[t] = 本次下载的入口（决定弹窗去腾讯频道搜哪个 tag），见 TOPIC_* */
    fun begin(t: Int = TOPIC_GENERIC) { cur = Session(); pendTopic = t }

    /**
     * round6：弹窗按下载入口给去腾讯频道「素材分享」的搜索 tag（用户 12-15 14:55 定）：
     * AI 变声基础模型 / 文件变声（同一套基础模型）→ #基础模型；文字转语音（GPT-SoVITS）→ #GPT-SoVITS；MeanVC2 → #MeanVC2；音效包 → #音效包；
     * 区分不了入口（反馈分流、FCPE、声纹模型、NPU 组件等）→ [TOPIC_GENERIC] 列出对应关系。
     */
    const val TOPIC_GENERIC = 0
    const val TOPIC_MV2 = 1
    const val TOPIC_SFX = 2
    const val TOPIC_MODEL = 3
    const val TOPIC_FILE = 4
    const val TOPIC_TTS = 5
    val topic = androidx.compose.runtime.mutableStateOf(TOPIC_GENERIC)
    @Volatile private var pendTopic = TOPIC_GENERIC

    fun bytes(n: Long) = runCatching {
        val s = session()
        if (s.det.add(System.currentTimeMillis(), n)) fire(s, "连续 ${DownloadNetRules.SLOW_WINDOW_MS / 1000} 秒平均 < ${DownloadNetRules.SLOW_MIN_BPS / 1024} KB/s")
    }

    fun retry(e: Throwable) = runCatching { if (DownloadNetRules.isNetwork(e)) fire(session(), "网络中断重试 ${e.javaClass.simpleName}") }

    /** 下载失败：是网络问题就弹（本次下载还没弹过的话）并返回 true，调用方在错误文案后加一句 */
    fun failed(e: Throwable?): Boolean = runCatching {
        if (!DownloadNetRules.isNetwork(e)) false else { fire(session(), "下载失败 ${e?.javaClass?.simpleName}"); true }
    }.getOrDefault(false)

    /** round6（第 9 项）：文件变声句级模型 / TTS 模型下载失败但不是网络问题（如仓库里没有、校验失败）：弹「模型下载失败」并按入口 [t] 给去腾讯频道的说明 */
    val failMsg = androidx.compose.runtime.mutableStateOf("")
    fun modelFail(msg: String, t: Int = TOPIC_GENERIC) = runCatching {
        runCatching { com.taocrypt.micmask.L.i("下载网络提示：模型下载失败（非网络），提示去腾讯频道：$msg") }
        cur?.shown = true
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            importKind.value = 0; noRepo.value = false; noOfficial.value = false; proceed = null; topic.value = t
            failMsg.value = msg; show.value = true
        }
    }

    /** 直接打开说明（反馈分流） */
    fun open() { show.value = true; importKind.value = 0; noRepo.value = false; noOfficial.value = false; topic.value = TOPIC_GENERIC; proceed = null; failMsg.value = "" }

    /** round5：MeanVC2 下载失败时弹窗里加「手动导入」：0 = 不显示，[IMPORT_MV2] 实时套装，[IMPORT_MV2_SPEAKER] 说话人编码器 */
    const val IMPORT_MV2 = 1
    const val IMPORT_MV2_SPEAKER = 2
    val importKind = androidx.compose.runtime.mutableStateOf(0)

    /** round5：「还没有启用模型仓库」模式（下载入口在没有启用仓库时拦下，不启动下载） */
    val noRepo = androidx.compose.runtime.mutableStateOf(false)

    /** 没有启用仓库：弹「还没有启用模型仓库」（[kind] 非 0 时带「手动导入」；第 3 条搜索提示按 [kind] 选 #MeanVC2 / #基础模型） */
    fun noRepo(kind: Int, t: Int = TOPIC_GENERIC) = runCatching {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            importKind.value = kind; noOfficial.value = false; proceed = null
            topic.value = if (kind != 0) TOPIC_MV2 else t; failMsg.value = ""; noRepo.value = true; show.value = true
        }
    }

    /** round6：「已启用的仓库里没有官方仓库」模式（同样不下载，[proceed] = 用户点「仍然下载」后继续本次下载） */
    val noOfficial = androidx.compose.runtime.mutableStateOf(false)
    @Volatile var proceed: (() -> Unit)? = null

    /** 已启用的仓库都不是官方仓库：弹提示（[kind] 非 0 时带「手动导入」），[onProceed] = 「仍然下载」 */
    fun noOfficial(kind: Int, t: Int = TOPIC_GENERIC, onProceed: () -> Unit) = runCatching {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            importKind.value = kind; noRepo.value = false; proceed = onProceed
            topic.value = if (kind != 0) TOPIC_MV2 else t; failMsg.value = ""; noOfficial.value = true; show.value = true
        }
    }

    /** MeanVC2 实时套装 / 说话人编码器在线下载失败（超时、连不上、所有仓库都失败…）：不管这次弹没弹过都弹，并带「手动导入」入口 */
    fun failedWithImport(kind: Int) = runCatching {
        runCatching { com.taocrypt.micmask.L.i("下载网络提示：MeanVC2 下载失败，提示手动导入（$kind）") }
        cur?.shown = true
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            importKind.value = kind; noRepo.value = false; noOfficial.value = false; proceed = null; topic.value = TOPIC_MV2; failMsg.value = ""; show.value = true
        }
    }

    private fun fire(s: Session, why: String) {
        if (s.shown) return
        s.shown = true
        runCatching { com.taocrypt.micmask.L.i("下载网络提示：$why") }
        val t = pendTopic
        runCatching { android.os.Handler(android.os.Looper.getMainLooper()).post {
            importKind.value = 0; noRepo.value = false; noOfficial.value = false; proceed = null; topic.value = t; failMsg.value = ""; show.value = true
        } }
    }
}
