package com.quarkbox.app.data

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class VideoChapter(
    val title: String = "",
    val startSec: Double = 0.0,
    val endSec: Double = 0.0
)

data class ResolvedSkipPlan(
    val introStartSec: Double = 0.0,
    val introEndSec: Double = 0.0,
    val introSource: String = "none", // "custom" | "chapter" | "default" | "none"
    val outroStartSec: Double = 0.0,
    val outroDurationSec: Double = 0.0,
    val outroSource: String = "none", // "custom" | "chapter" | "default" | "none"
    val allowAutoSkipIntro: Boolean = false,
    val allowAutoSkipOutro: Boolean = false
)

object SkipIntroHelper {
    private val INTRO_TITLE_REGEX = Regex(
        """(?:^|\b)(op\d*|opening|intro|title\s*sequence|theme\s*song|prologue)(?:\b|$)|(?:片头曲|片头|序幕)""",
        RegexOption.IGNORE_CASE
    )

    private val OUTRO_TITLE_REGEX = Regex(
        """(?:^|\b)(ed\d*|ending|outro|credits|end\s*credits|closing|preview|next\s*episode)(?:\b|$)|(?:片尾曲|片尾|鸣谢|演职员|下集预告)""",
        RegexOption.IGNORE_CASE
    )

    fun resolvePlan(
        durationSec: Double,
        isSeries: Boolean,
        customRule: MediaSkipRule?,
        chapters: List<VideoChapter>,
        defaultIntroSec: Int,
        defaultOutroSec: Int
    ): ResolvedSkipPlan {
        if (durationSec.isNaN() || durationSec <= 0.0) return ResolvedSkipPlan()

        val defIntro = defaultIntroSec.coerceIn(0, 300)
        val defOutro = defaultOutroSec.coerceIn(0, 300)

        var introStart = 0.0
        var introEnd = 0.0
        var introSource = "none"

        when {
            customRule != null && customRule.introSec == 0 -> {
                introSource = "none"
            }
            customRule != null && customRule.introSec > 0 -> {
                val end = min(600.0, customRule.introSec.toDouble())
                if (end >= 10.0 && durationSec >= end + 120.0) {
                    introStart = 0.0
                    introEnd = end
                    introSource = "custom"
                }
            }
            else -> {
                val introCh = findIntroChapter(chapters, durationSec, isSeries)
                if (introCh != null) {
                    val end = introCh.endSec
                    if (end >= 10.0 && end > introCh.startSec + 5.0 && durationSec >= end + 120.0) {
                        introStart = introCh.startSec
                        introEnd = end
                        introSource = "chapter"
                    }
                } else if (defIntro > 0) {
                    val end = defIntro.toDouble()
                    if (end >= 10.0 && durationSec >= end + 120.0) {
                        introStart = 0.0
                        introEnd = end
                        introSource = "default"
                    }
                }
            }
        }

        var outroStart = 0.0
        var outroDur = 0.0
        var outroSource = "none"

        when {
            customRule != null && customRule.outroSec == 0 -> {
                outroSource = "none"
            }
            customRule != null && customRule.outroSec > 0 -> {
                val d = min(600.0, customRule.outroSec.toDouble())
                val st = durationSec - d
                if (isValidOutro(durationSec, st, d, introEnd)) {
                    outroStart = st
                    outroDur = d
                    outroSource = "custom"
                }
            }
            else -> {
                val outroCh = findOutroChapter(chapters, durationSec)
                if (outroCh != null) {
                    val st = outroCh.startSec
                    val d = durationSec - st
                    if (isValidOutro(durationSec, st, d, introEnd)) {
                        outroStart = st
                        outroDur = d
                        outroSource = "chapter"
                    }
                } else if (defOutro > 0) {
                    val d = defOutro.toDouble()
                    val st = durationSec - d
                    if (isValidOutro(durationSec, st, d, introEnd)) {
                        outroStart = st
                        outroDur = d
                        outroSource = "default"
                    }
                }
            }
        }

        // Movie safety guard: never auto-skip movies using a blind global duration
        val allowAutoIntro = isSeries || introSource == "custom" || introSource == "chapter"
        val allowAutoOutro = isSeries || outroSource == "custom" || outroSource == "chapter"

        return ResolvedSkipPlan(
            introStartSec = introStart,
            introEndSec = introEnd,
            introSource = introSource,
            outroStartSec = outroStart,
            outroDurationSec = outroDur,
            outroSource = outroSource,
            allowAutoSkipIntro = allowAutoIntro,
            allowAutoSkipOutro = allowAutoOutro
        )
    }

    private fun isValidOutro(durationSec: Double, outStart: Double, outDur: Double, introEndSec: Double): Boolean {
        if (outDur < 10.0) return false
        if (outStart < 60.0) return false
        if (durationSec < outDur + 180.0) return false
        if (introEndSec > 0.0 && outStart <= introEndSec + 60.0) return false
        return true
    }

    private fun findIntroChapter(chapters: List<VideoChapter>, durationSec: Double, isSeries: Boolean): VideoChapter? {
        if (chapters.isEmpty()) return null
        val maxStart = min(300.0, durationSec * 0.25)

        for (ch in chapters) {
            if (ch.startSec > maxStart) continue
            val chLen = ch.endSec - ch.startSec
            if (chLen < 20.0 || chLen > 240.0) continue
            if (ch.title.isNotBlank() && INTRO_TITLE_REGEX.containsMatchIn(ch.title)) {
                return ch
            }
        }

        if (isSeries && chapters.size >= 3 && durationSec in 900.0..5400.0) {
            val limit = min(2, chapters.size)
            for (i in 0 until limit) {
                val ch = chapters[i]
                if (ch.startSec > 240.0) continue
                val chLen = ch.endSec - ch.startSec
                if (chLen in 75.0..105.0) return ch
            }
        }
        return null
    }

    private fun findOutroChapter(chapters: List<VideoChapter>, durationSec: Double): VideoChapter? {
        if (chapters.isEmpty()) return null
        val minStart = durationSec * 0.72
        for (i in chapters.indices.reversed()) {
            val ch = chapters[i]
            if (ch.startSec < minStart) continue
            val remaining = durationSec - ch.startSec
            if (remaining < 15.0 || remaining > 300.0) continue
            if (ch.title.isNotBlank() && OUTRO_TITLE_REGEX.containsMatchIn(ch.title)) {
                return ch
            }
        }
        return null
    }

    fun shouldAutoSkipIntro(
        autoSkipEnabled: Boolean,
        plan: ResolvedSkipPlan?,
        introHandled: Boolean,
        startedPastIntro: Boolean,
        posSec: Double,
        durationSec: Double
    ): Boolean {
        if (!autoSkipEnabled || plan == null || !plan.allowAutoSkipIntro) return false
        if (introHandled || startedPastIntro) return false
        if (durationSec <= 0.0 || plan.introEndSec <= 0.0) return false
        return posSec >= plan.introStartSec && posSec <= plan.introEndSec - 3.0
    }

    fun shouldShowIntroPrompt(
        promptEnabled: Boolean,
        autoSkipEnabled: Boolean,
        plan: ResolvedSkipPlan?,
        introHandled: Boolean,
        startedPastIntro: Boolean,
        posSec: Double,
        durationSec: Double
    ): Boolean {
        if (!promptEnabled || plan == null) return false
        if (autoSkipEnabled && plan.allowAutoSkipIntro) return false
        if (introHandled || startedPastIntro) return false
        if (durationSec <= 0.0 || plan.introEndSec <= 0.0) return false
        val lower = max(0.0, plan.introStartSec - 1.0)
        return posSec >= lower && posSec <= plan.introEndSec - 3.0
    }

    fun shouldTriggerOutro(
        autoSkipEnabled: Boolean,
        promptEnabled: Boolean,
        hasNextEpisode: Boolean,
        plan: ResolvedSkipPlan?,
        outroHandled: Boolean,
        posSec: Double,
        durationSec: Double
    ): Boolean {
        if (!hasNextEpisode || plan == null || outroHandled) return false
        if (durationSec <= 0.0 || plan.outroStartSec <= 0.0) return false
        val allow = (autoSkipEnabled && plan.allowAutoSkipOutro) || promptEnabled
        if (!allow) return false
        return posSec >= plan.outroStartSec && posSec < durationSec - 3.0
    }

    fun sourceLabel(source: String): String = when (source) {
        "custom" -> "本片自定义"
        "chapter" -> "章节识别"
        "default" -> "默认"
        else -> "已关闭"
    }

    fun formatDurationSec(seconds: Double): String {
        val total = max(0, seconds.roundToInt())
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s)
        else String.format("%02d:%02d", m, s)
    }
}
