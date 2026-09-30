package com.scheduleplan.ui.screens.focus

import com.scheduleplan.domain.focus.physiology.FocusPhysiologySnapshot
import com.scheduleplan.domain.focus.physiology.FocusPhysiologyState
import com.scheduleplan.domain.focus.physiology.HrvWindowQuality
import com.scheduleplan.domain.focus.physiology.PhysiologicalLoadTrend
import com.scheduleplan.domain.focus.physiology.PhysiologyTrendReason
import kotlin.math.roundToInt

data class PhysiologyLoadPresentation(
    val score: Int?,
    val status: String,
    val detail: String
)

fun physiologyLoadPresentation(
    snapshot: FocusPhysiologySnapshot
): PhysiologyLoadPresentation {
    val evaluation = snapshot.latestTrendEvaluation
    val score = evaluation?.currentLoadScore?.roundToInt()?.coerceIn(0, 100)
    if (score != null) {
        val trend = trendLabel(evaluation.trend)
        val status = when (snapshot.state) {
            FocusPhysiologyState.RECONNECTING,
            FocusPhysiologyState.UNAVAILABLE -> "采集已中断 · 最近一次$trend"
            FocusPhysiologyState.NOT_CONFIGURED -> "采集已停止 · 最近一次$trend"
            else -> trend
        }
        return PhysiologyLoadPresentation(
            score = score,
            status = status,
            detail = "相对本次会话基线，用于观察当前压力状态，不是医学结论"
        )
    }

    val status = when {
        evaluation?.reasons?.contains(PhysiologyTrendReason.HIGH_HEART_RATE) == true ->
            "当前窗口不参与负荷评估"
        snapshot.latestWindow?.quality == HrvWindowQuality.INSUFFICIENT ->
            "当前窗口数据质量不足"
        snapshot.state == FocusPhysiologyState.STREAMING_BPM_ONLY ->
            "暂无可计算的原生 RR"
        snapshot.state == FocusPhysiologyState.WARMING_UP_RR ||
            evaluation?.trend == PhysiologicalLoadTrend.WARMING_UP ||
            evaluation?.reasons?.contains(
                PhysiologyTrendReason.NOT_ENOUGH_BASELINE_WINDOWS
            ) == true -> "基线建立中"
        snapshot.state == FocusPhysiologyState.CONNECTING -> "等待生理数据"
        snapshot.state == FocusPhysiologyState.RECONNECTING ||
            snapshot.state == FocusPhysiologyState.UNAVAILABLE -> "采集已中断，暂无可用负荷结果"
        snapshot.state == FocusPhysiologyState.NOT_CONFIGURED -> "本次未启用生理采集"
        else -> "暂无可用负荷结果"
    }
    return PhysiologyLoadPresentation(
        score = null,
        status = status,
        detail = "数据不足时不以 0 分代替"
    )
}

private fun trendLabel(trend: PhysiologicalLoadTrend): String = when (trend) {
    PhysiologicalLoadTrend.BASELINE_RANGE -> "接近基线"
    PhysiologicalLoadTrend.ELEVATED_SINGLE_WINDOW -> "短时升高"
    PhysiologicalLoadTrend.SUSTAINED_ELEVATION -> "持续升高"
    PhysiologicalLoadTrend.WARMING_UP -> "基线建立中"
    PhysiologicalLoadTrend.INDETERMINATE -> "暂不可判定"
}
