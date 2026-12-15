package com.taocrypt.micmask.ui2

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.repo.DownloadNetHint
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * 去腾讯频道「素材分享」板块的搜索说明，按下载入口 / 正在下的文件给 tag（见 DownloadNetHint.TOPIC_* 与 refine）。
 * round7 新 tag 体系：#RVC基础模型 / #RVC音色模型（AI 变声、文件变声共用；FCPE 归 #RVC基础模型）、#MeanVC2基础模型 / #MeanVC2音色模型、
 * #GPT-SoVITS基础模型 / #GPT-SoVITS音色模型、#音效包；区分不了入口时列出全部对应关系
 */
internal fun qqChannelSearchTip(topic: Int): String = when (topic) {
    DownloadNetHint.TOPIC_MV2 -> tr("去腾讯频道「素材分享」板块，搜 #MeanVC2基础模型 下载「MeanVC2 实时套装」（提取音色还要下载同一 tag 下的「说话人编码器」）；提取好的声纹音色搜 #MeanVC2音色模型。")
    DownloadNetHint.TOPIC_SFX -> tr("去腾讯频道「素材分享」板块，搜 #音效包 获取音效包，回 App 用「导入音效包」导入。")
    DownloadNetHint.TOPIC_MODEL -> tr("去腾讯频道「素材分享」板块：音色搜 #RVC音色模型；还缺基础模型（hubert_dyn8.onnx、rmvpe_q8.onnx）时搜 #RVC基础模型。下载后回 App 导入。")
    DownloadNetHint.TOPIC_FILE -> tr("去腾讯频道「素材分享」板块（文件变声与 AI 变声共用）：基础模型（hubert_dyn8.onnx、rmvpe_q8.onnx）搜 #RVC基础模型，音色模型搜 #RVC音色模型。下载后回 App 导入。")
    DownloadNetHint.TOPIC_TTS -> tr("去腾讯频道「素材分享」板块：文字转语音（GPT-SoVITS）基础模型搜 #GPT-SoVITS基础模型，音色搜 #GPT-SoVITS音色模型。下载后回 App 用「从手机导入」导入。")
    DownloadNetHint.TOPIC_RVC_BASE -> tr("去腾讯频道「素材分享」板块，搜 #RVC基础模型 下载两个基础模型（hubert_dyn8.onnx、rmvpe_q8.onnx，AI 变声与文件变声共用），回 App 导入。")
    DownloadNetHint.TOPIC_RVC_VOICE -> tr("去腾讯频道「素材分享」板块，搜 #RVC音色模型 下载需要的音色模型，回 App 导入。")
    DownloadNetHint.TOPIC_TTS_BASE -> tr("去腾讯频道「素材分享」板块，搜 #GPT-SoVITS基础模型 下载文字转语音（GPT-SoVITS）基础模型，回 App 用「从手机导入」导入。")
    DownloadNetHint.TOPIC_TTS_VOICE -> tr("去腾讯频道「素材分享」板块，搜 #GPT-SoVITS音色模型 下载文字转语音（GPT-SoVITS）音色，回 App 用「从手机导入」导入。")
    DownloadNetHint.TOPIC_FCPE -> tr("去腾讯频道「素材分享」板块，搜 #RVC基础模型 下载 FCPE 音高模型（fcpe_q8.onnx），回 App 导入。")
    else -> tr("去腾讯频道「素材分享」板块按需要的内容搜索：AI 变声 / 文件变声的基础模型（hubert_dyn8.onnx、rmvpe_q8.onnx、FCPE fcpe_q8.onnx）搜 #RVC基础模型，音色搜 #RVC音色模型；MeanVC2 实时套装和说话人编码器搜 #MeanVC2基础模型，声纹音色搜 #MeanVC2音色模型；文字转语音（GPT-SoVITS）基础模型搜 #GPT-SoVITS基础模型，音色搜 #GPT-SoVITS音色模型；音效包搜 #音效包。下载后回 App 导入。")
}

/** dl-net-hint：下载慢 / 中断的网络说明（同一次下载只弹一次；反馈分流选「下载慢 / 中断」也打开它）。App 内不写备用仓库地址 */
@Composable
internal fun DownloadNetHintDialog(openRepo: () -> Unit, manualImport: ((Int) -> Unit)? = null) {
    var show by DownloadNetHint.show
    if (!show) return
    val ctx = LocalContext.current
    val kind = DownloadNetHint.importKind.value
    val topic = DownloadNetHint.topic.value
    // round5：MeanVC2 实时套装 / 说话人编码器下载失败时用 MeanVC2 版（第 3 条不同）；round6：去掉「下载慢或中断？」里的「手动导入」按钮
    val mv2 = kind != 0 && manualImport != null
    val sfx = topic == DownloadNetHint.TOPIC_SFX
    // round5：没有启用模型仓库 / round6：启用的仓库里没有官方仓库 → 不下载，提示去设置或腾讯频道（MeanVC2 / 编码器另给「手动导入」）
    val noRepo = DownloadNetHint.noRepo.value
    val noOff = DownloadNetHint.noOfficial.value
    if (noRepo || noOff) {
        WindowDialog(show = true, title = if (noRepo) tr("还没有启用模型仓库") else tr("没有启用官方模型仓库"), onDismissRequest = { show = false }) {
            if (noRepo) Text(tr("在线下载要先在「设置 › 模型仓库」添加并启用官方仓库，地址可在 QQ 群或腾讯频道获取。"), fontSize = 14.sp)
            else Text(tr("已启用的模型仓库都不是官方仓库。第三方仓库由第三方维护，MicMask 无法审核其内容，里面可能没有基础模型等文件，下载可能失败或用不了。建议在「设置 › 模型仓库」添加并启用官方仓库，地址可在 QQ 群或腾讯频道获取。"), fontSize = 14.sp)
            Text(tr("也可以：") + qqChannelSearchTip(topic), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            if (mv2) Text(tr("也可以把从别处下载的 MeanVC2 模型文件或 zip 用「手动导入」导入。"), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            TextButton(tr("打开模型仓库设置"), onClick = { show = false; openRepo() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
            TextButton(tr("去腾讯频道"), onClick = { openQqChannel(ctx) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            if (mv2) TextButton(tr("手动导入"), onClick = { show = false; manualImport?.invoke(kind) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            if (noOff) TextButton(tr("仍然下载"), onClick = { show = false; val p = DownloadNetHint.proceed; DownloadNetHint.proceed = null; p?.invoke() },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            TextButton(tr("知道了"), onClick = { show = false }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                colors = ButtonDefaults.textButtonColorsPrimary())
        }
        return
    }
    // round6（第 9 项）：文件变声 / TTS 模型下载失败（非网络）→ 说明 + 去腾讯频道下载基础模型
    val fail = DownloadNetHint.failMsg.value
    if (fail.isNotEmpty()) {
        WindowDialog(show = true, title = tr("模型下载失败"), onDismissRequest = { show = false }) {
            Text(fail, fontSize = 14.sp)
            Text(tr("可以检查「设置 › 模型仓库」里是否启用了官方仓库；也可以：") + qqChannelSearchTip(topic), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            TextButton(tr("打开模型仓库设置"), onClick = { show = false; openRepo() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
            TextButton(tr("去腾讯频道"), onClick = { openQqChannel(ctx) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            TextButton(tr("知道了"), onClick = { show = false }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                colors = ButtonDefaults.textButtonColorsPrimary())
        }
        return
    }
    WindowDialog(show = true, title = tr("下载慢或中断？"), onDismissRequest = { show = false }) {
        Text(tr("这通常是网络问题，与 App 无关。可以试试："), fontSize = 14.sp)
        listOf(
            if (sfx) tr("1. 换用备用仓库：在模型仓库设置里添加或切换，地址可在 QQ 群或腾讯频道获取（音效包素材也来自模型仓库）")
            else tr("1. 换用备用仓库：在模型仓库设置里添加或切换，地址可在 QQ 群或腾讯频道获取"),
            tr("2. 换个网络，比如改用移动数据（很多用户反馈会变快）"),
            "3. " + qqChannelSearchTip(topic),
        ).forEach { Text(it, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
        TextButton(tr("打开模型仓库设置"), onClick = { show = false; openRepo() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        TextButton(tr("去腾讯频道"), onClick = { openQqChannel(ctx) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        TextButton(tr("知道了"), onClick = { show = false }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            colors = ButtonDefaults.textButtonColorsPrimary())
    }
}
