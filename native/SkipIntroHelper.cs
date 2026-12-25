using System;
using System.Collections.Generic;
using System.Globalization;
using System.Text.RegularExpressions;
using System.Web.Script.Serialization;

namespace QuarkBoxNative
{
    public class VideoChapter
    {
        public string Title = "";
        public double StartSec;
        public double EndSec;
    }

    public class ResolvedSkipPlan
    {
        public double IntroStartSec;
        public double IntroEndSec;
        public string IntroSource = "none"; // "custom" | "chapter" | "default" | "none"
        public double OutroStartSec;
        public double OutroDurationSec;
        public string OutroSource = "none"; // "custom" | "chapter" | "default" | "none"
        public bool AllowAutoSkipIntro;
        public bool AllowAutoSkipOutro;
    }

    public static class SkipIntroHelper
    {
        private static readonly Regex IntroTitleRegex = new Regex(
            @"(?:^|\b)(op\d*|opening|intro|title\s*sequence|theme\s*song|prologue)(?:\b|$)|(?:片头曲|片头|序幕)",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);

        private static readonly Regex OutroTitleRegex = new Regex(
            @"(?:^|\b)(ed\d*|ending|outro|credits|end\s*credits|closing|preview|next\s*episode)(?:\b|$)|(?:片尾曲|片尾|鸣谢|演职员|下集预告)",
            RegexOptions.IgnoreCase | RegexOptions.Compiled);

        public static List<VideoChapter> ParseMpvChaptersJson(string rawJson, double durationSec)
        {
            var result = new List<VideoChapter>();
            if (string.IsNullOrWhiteSpace(rawJson)) return result;
            try
            {
                var js = new JavaScriptSerializer();
                var arr = js.DeserializeObject(rawJson) as object[];
                if (arr == null || arr.Length == 0) return result;
                for (int i = 0; i < arr.Length; i++)
                {
                    var d = arr[i] as Dictionary<string, object>;
                    if (d == null) continue;
                    double start = JsonHelper.Double(d, "time", -1);
                    if (start < 0 || double.IsNaN(start)) continue;
                    result.Add(new VideoChapter
                    {
                        Title = (JsonHelper.Str(d, "title", "") ?? "").Trim(),
                        StartSec = start,
                        EndSec = 0
                    });
                }
                result.Sort(delegate(VideoChapter a, VideoChapter b) { return a.StartSec.CompareTo(b.StartSec); });
                for (int i = 0; i < result.Count; i++)
                {
                    double nextStart = (i + 1 < result.Count) ? result[i + 1].StartSec : durationSec;
                    if (nextStart > result[i].StartSec) result[i].EndSec = nextStart;
                    else result[i].EndSec = result[i].StartSec;
                }
            }
            catch { }
            return result;
        }

        public static ResolvedSkipPlan ResolvePlan(
            double durationSec,
            bool isSeries,
            MediaSkipRule customRule,
            List<VideoChapter> chapters,
            int defaultIntroSec,
            int defaultOutroSec)
        {
            var plan = new ResolvedSkipPlan();
            if (double.IsNaN(durationSec) || durationSec <= 0) return plan;

            if (defaultIntroSec < 0) defaultIntroSec = 0;
            if (defaultIntroSec > 300) defaultIntroSec = 300;
            if (defaultOutroSec < 0) defaultOutroSec = 0;
            if (defaultOutroSec > 300) defaultOutroSec = 300;

            // --- INTRO RESOLUTION ---
            if (customRule != null && customRule.IntroSec == 0)
            {
                // Explicitly disabled for this media
                plan.IntroSource = "none";
                plan.IntroStartSec = 0;
                plan.IntroEndSec = 0;
            }
            else if (customRule != null && customRule.IntroSec > 0)
            {
                double end = Math.Min(600, customRule.IntroSec);
                if (end >= 10 && durationSec >= end + 120)
                {
                    plan.IntroStartSec = 0;
                    plan.IntroEndSec = end;
                    plan.IntroSource = "custom";
                }
            }
            else
            {
                // Try embedded chapters first
                VideoChapter introCh = FindIntroChapter(chapters, durationSec, isSeries);
                if (introCh != null)
                {
                    double end = introCh.EndSec;
                    if (end >= 10 && end > introCh.StartSec + 5 && durationSec >= end + 120)
                    {
                        plan.IntroStartSec = introCh.StartSec;
                        plan.IntroEndSec = end;
                        plan.IntroSource = "chapter";
                    }
                }
                else if (defaultIntroSec > 0)
                {
                    double end = defaultIntroSec;
                    if (end >= 10 && durationSec >= end + 120)
                    {
                        plan.IntroStartSec = 0;
                        plan.IntroEndSec = end;
                        plan.IntroSource = "default";
                    }
                }
            }

            // --- OUTRO RESOLUTION ---
            if (customRule != null && customRule.OutroSec == 0)
            {
                // Explicitly disabled for this media
                plan.OutroSource = "none";
                plan.OutroStartSec = 0;
                plan.OutroDurationSec = 0;
            }
            else if (customRule != null && customRule.OutroSec > 0)
            {
                double outDur = Math.Min(600, customRule.OutroSec);
                double outStart = durationSec - outDur;
                if (IsValidOutro(durationSec, outStart, outDur, plan.IntroEndSec))
                {
                    plan.OutroStartSec = outStart;
                    plan.OutroDurationSec = outDur;
                    plan.OutroSource = "custom";
                }
            }
            else
            {
                VideoChapter outroCh = FindOutroChapter(chapters, durationSec);
                if (outroCh != null)
                {
                    double outStart = outroCh.StartSec;
                    double outDur = durationSec - outStart;
                    if (IsValidOutro(durationSec, outStart, outDur, plan.IntroEndSec))
                    {
                        plan.OutroStartSec = outStart;
                        plan.OutroDurationSec = outDur;
                        plan.OutroSource = "chapter";
                    }
                }
                else if (defaultOutroSec > 0)
                {
                    double outDur = defaultOutroSec;
                    double outStart = durationSec - outDur;
                    if (IsValidOutro(durationSec, outStart, outDur, plan.IntroEndSec))
                    {
                        plan.OutroStartSec = outStart;
                        plan.OutroDurationSec = outDur;
                        plan.OutroSource = "default";
                    }
                }
            }

            // Movie safety guard: never auto-skip movies using a blind global duration
            plan.AllowAutoSkipIntro = isSeries || plan.IntroSource == "custom" || plan.IntroSource == "chapter";
            plan.AllowAutoSkipOutro = isSeries || plan.OutroSource == "custom" || plan.OutroSource == "chapter";
            return plan;
        }

        private static bool IsValidOutro(double durationSec, double outStart, double outDur, double introEndSec)
        {
            if (outDur < 10) return false;
            if (outStart < 60) return false;
            if (durationSec < outDur + 180) return false;
            if (introEndSec > 0 && outStart <= introEndSec + 60) return false;
            return true;
        }

        private static VideoChapter FindIntroChapter(List<VideoChapter> chapters, double durationSec, bool isSeries)
        {
            if (chapters == null || chapters.Count == 0) return null;
            double maxStart = Math.Min(300.0, durationSec * 0.25);

            // Pass 1: explicit chapter title match
            for (int i = 0; i < chapters.Count; i++)
            {
                var ch = chapters[i];
                if (ch == null || ch.StartSec > maxStart) continue;
                double chLen = ch.EndSec - ch.StartSec;
                if (chLen < 20 || chLen > 240) continue;
                if (!string.IsNullOrEmpty(ch.Title) && IntroTitleRegex.IsMatch(ch.Title))
                    return ch;
            }

            // Pass 2: anime/series duration heuristic (unnamed chapter 0 or 1 lasting 75-105s)
            if (isSeries && chapters.Count >= 3 && durationSec >= 900 && durationSec <= 5400)
            {
                int limit = Math.Min(2, chapters.Count);
                for (int i = 0; i < limit; i++)
                {
                    var ch = chapters[i];
                    if (ch == null || ch.StartSec > 240) continue;
                    double chLen = ch.EndSec - ch.StartSec;
                    if (chLen >= 75 && chLen <= 105)
                        return ch;
                }
            }
            return null;
        }

        private static VideoChapter FindOutroChapter(List<VideoChapter> chapters, double durationSec)
        {
            if (chapters == null || chapters.Count == 0) return null;
            double minStart = durationSec * 0.72;
            for (int i = chapters.Count - 1; i >= 0; i--)
            {
                var ch = chapters[i];
                if (ch == null || ch.StartSec < minStart) continue;
                double remaining = durationSec - ch.StartSec;
                if (remaining < 15 || remaining > 300) continue;
                if (!string.IsNullOrEmpty(ch.Title) && OutroTitleRegex.IsMatch(ch.Title))
                    return ch;
            }
            return null;
        }

        public static bool ShouldAutoSkipIntro(
            bool autoSkipEnabled,
            ResolvedSkipPlan plan,
            bool introHandled,
            bool startedPastIntro,
            double posSec,
            double durationSec)
        {
            if (!autoSkipEnabled || plan == null || !plan.AllowAutoSkipIntro) return false;
            if (introHandled || startedPastIntro) return false;
            if (durationSec <= 0 || plan.IntroEndSec <= 0) return false;
            return posSec >= plan.IntroStartSec && posSec <= plan.IntroEndSec - 3.0;
        }

        public static bool ShouldShowIntroPrompt(
            bool promptEnabled,
            bool autoSkipEnabled,
            ResolvedSkipPlan plan,
            bool introHandled,
            bool startedPastIntro,
            double posSec,
            double durationSec)
        {
            if (!promptEnabled || plan == null) return false;
            if (autoSkipEnabled && plan.AllowAutoSkipIntro) return false;
            if (introHandled || startedPastIntro) return false;
            if (durationSec <= 0 || plan.IntroEndSec <= 0) return false;
            double lower = Math.Max(0.0, plan.IntroStartSec - 1.0);
            return posSec >= lower && posSec <= plan.IntroEndSec - 3.0;
        }

        public static bool ShouldTriggerOutro(
            bool autoSkipEnabled,
            bool promptEnabled,
            bool hasNextEpisode,
            ResolvedSkipPlan plan,
            bool outroHandled,
            double posSec,
            double durationSec)
        {
            if (!hasNextEpisode || plan == null || outroHandled) return false;
            if (durationSec <= 0 || plan.OutroStartSec <= 0) return false;
            bool allow = (autoSkipEnabled && plan.AllowAutoSkipOutro) || promptEnabled;
            if (!allow) return false;
            return posSec >= plan.OutroStartSec && posSec < durationSec - 3.0;
        }

        public static string SourceLabel(string source)
        {
            if (source == "custom") return "本片自定义";
            if (source == "chapter") return "章节识别";
            if (source == "default") return "默认";
            return "已关闭";
        }

        public static string FormatDuration(double seconds)
        {
            int total = Math.Max(0, (int)Math.Round(seconds));
            int h = total / 3600;
            int m = (total % 3600) / 60;
            int s = total % 60;
            if (h > 0) return string.Format(CultureInfo.InvariantCulture, "{0}:{1:00}:{2:00}", h, m, s);
            return string.Format(CultureInfo.InvariantCulture, "{0:00}:{1:00}", m, s);
        }
    }
}
