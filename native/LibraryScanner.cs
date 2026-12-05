using System;
using System.Collections.Generic;
using System.Threading;
using System.Threading.Tasks;

namespace QuarkBoxNative
{
    public class LibraryScanner
    {
        private readonly AppStore _store;
        private readonly QuarkClient _quark;
        private readonly Netdisk115Client _net115;
        private readonly MetadataService _meta;
        private CancellationTokenSource _cts;

        public ScanProgressState State { get; private set; }
        public event Action<ScanProgressState> ProgressChanged;
        public event Action LibraryUpdated;

        public LibraryScanner(AppStore store, QuarkClient quark, MetadataService meta, Netdisk115Client net115 = null)
        {
            _store = store;
            _quark = quark;
            _net115 = net115;
            _meta = meta;
            State = new ScanProgressState();
        }

        public bool IsRunning { get { return State.Running; } }

        public void Cancel()
        {
            if (_cts != null)
            {
                try { _cts.Cancel(); } catch { }
            }
        }

        private void Emit()
        {
            var h = ProgressChanged;
            if (h != null) h(State);
        }

        public async Task StartScanAsync(List<ScanRoot> roots = null)
        {
            if (State.Running) return;
            _cts = new CancellationTokenSource();
            var ct = _cts.Token;

            List<ScanRoot> useRoots;
            if (roots != null && roots.Count > 0)
                useRoots = roots;
            else if (_store.Config.ScanRoots.Count > 0)
                useRoots = _store.Config.ScanRoots;
            else
            {
                useRoots = new List<ScanRoot>();
                if (_quark != null && _quark.HasCookie())
                    useRoots.Add(new ScanRoot { Provider = "quark", Fid = "0", Name = "夸克全部文件", Path = "/" });
                if (_net115 != null && _net115.HasCookie())
                    useRoots.Add(new ScanRoot { Provider = "115", Fid = "0", Name = "115 全部文件", Path = "/" });
                if (useRoots.Count == 0)
                    useRoots.Add(new ScanRoot { Provider = "quark", Fid = "0", Name = "全部文件", Path = "/" });
            }

            State = new ScanProgressState { Running = true, Phase = "scanning", Message = "正在连接网盘…" };
            Emit();

            try
            {
                var videos = new List<QuarkFileEntry>();
                var subs = new List<QuarkFileEntry>();
                var visited = new HashSet<string>();

                foreach (var root in useRoots)
                {
                    ct.ThrowIfCancellationRequested();
                    string prov = string.IsNullOrEmpty(root.Provider) ? "quark" : root.Provider;
                    if (prov == "115" && (_net115 == null || !_net115.HasCookie())) continue;
                    if (prov != "115" && (_quark == null || !_quark.HasCookie())) continue;
                    await WalkDirAsync(prov, root.Fid, root.Path == "/" ? "" : root.Path.TrimEnd('/'), visited, videos, subs, ct).ConfigureAwait(false);
                }

                State.Phase = "parsing";
                State.Message = "正在进行影视意图识别与智能归类…";
                Emit();

                string rootName = useRoots.Count == 1 ? useRoots[0].Name : "多个目录";
                var grpRes = MediaParser.GroupMediaWithIntent(videos, subs, rootName, true);
                var grouped = grpRes.Items;
                int noiseCount = grpRes.FilteredNoiseCount;

                // Self-healing metadata preservation + 100% permanent protection for ManualLocked items!
                var oldByKey = new Dictionary<string, MediaItem>(StringComparer.OrdinalIgnoreCase);
                var oldLockedByFid = new Dictionary<string, MediaItem>(StringComparer.OrdinalIgnoreCase);
                foreach (var old in _store.Library)
                {
                    if (!string.IsNullOrEmpty(old.Key)) oldByKey[old.Key] = old;
                    if (old.ManualLocked && old.Files != null)
                    {
                        foreach (var of in old.Files)
                            if (!string.IsNullOrEmpty(of.Fid)) oldLockedByFid[of.Fid] = old;
                    }
                }
                foreach (var item in grouped)
                {
                    MediaItem prev = null;
                    if (item.Files != null)
                    {
                        foreach (var nf in item.Files)
                        {
                            if (!string.IsNullOrEmpty(nf.Fid) && oldLockedByFid.TryGetValue(nf.Fid, out prev))
                                break;
                        }
                    }
                    if (prev == null) oldByKey.TryGetValue(item.Key, out prev);

                    if (prev != null && prev.ManualLocked)
                    {
                        item.ManualLocked = true;
                        if (!string.IsNullOrWhiteSpace(prev.Title)) item.Title = prev.Title;
                        if (prev.Year.HasValue) item.Year = prev.Year;
                        if (!string.IsNullOrWhiteSpace(prev.Kind)) item.Kind = prev.Kind;
                        item.Meta = prev.Meta;
                        item.Cover = prev.Cover;
                        item.CoverRemote = prev.CoverRemote;
                    }
                    else if (prev != null && prev.Meta != null &&
                        MetadataService.IsMetaConsistentWithLocal(item, prev.Meta))
                    {
                        item.Meta = prev.Meta;
                        item.Cover = prev.Cover;
                        item.CoverRemote = prev.CoverRemote;
                        var seasons = new HashSet<int>();
                        foreach (var f in item.Files) if (f.Season.HasValue) seasons.Add(f.Season.Value);
                        string dispTitle = (item.Kind == "tv" && seasons.Count >= 2)
                            ? MetadataService.StripSeasonSuffix(prev.Meta.Title)
                            : prev.Meta.Title;
                        if (!string.IsNullOrWhiteSpace(dispTitle)) item.Title = dispTitle;
                        if (prev.Meta.Year.HasValue) item.Year = prev.Meta.Year;
                    }
                }

                _store.Library.Clear();
                _store.Library.AddRange(grouped);
                _store.Config.LastScanAt = JsonHelper.NowMs();
                _store.SaveLibrary();
                _store.SaveConfig();

                State.ItemsTotal = grouped.Count;
                var lu = LibraryUpdated;
                if (lu != null) lu();

                if (_store.Config.AutoMatch)
                {
                    var needMeta = grouped.FindAll(delegate(MediaItem x)
                    {
                        if (x.ManualLocked) return false;
                        return x.Meta == null || !MetadataService.IsMetaConsistentWithLocal(x, x.Meta) || string.IsNullOrEmpty(_store.ResolveCoverLocalPath(x));
                    });
                    if (needMeta.Count > 0)
                    {
                        State.Phase = "metadata";
                        State.MetadataTotal = needMeta.Count;
                        State.MetadataDone = 0;
                        Emit();

                        for (int i = 0; i < needMeta.Count; i++)
                        {
                            ct.ThrowIfCancellationRequested();
                            var it = needMeta[i];
                            if (it.Meta != null && !MetadataService.IsMetaConsistentWithLocal(it, it.Meta))
                            {
                                it.Title = !string.IsNullOrWhiteSpace(it.RawTitle) ? it.RawTitle : it.Title;
                                it.Meta = null;
                                it.Cover = "";
                                it.CoverRemote = "";
                            }
                            State.Message = "正在精准匹配海报 (" + (i + 1) + "/" + needMeta.Count + ")：" + it.Title;
                            Emit();
                            try
                            {
                                await _meta.MatchAndApplyAsync(it, ct).ConfigureAwait(false);
                            }
                            catch { }
                            State.MetadataDone = i + 1;
                            Emit();
                            _store.SaveLibrary();
                            var lu2 = LibraryUpdated;
                            if (lu2 != null) lu2();
                        }
                    }
                }

                // Post-metadata cross-folder & multi-season & sibling-mask deduplication
                var deduped = MergeDuplicateItemsByMeta(grouped);
                if (deduped.Count != grouped.Count)
                {
                    _store.Library.Clear();
                    _store.Library.AddRange(deduped);
                    _store.SaveLibrary();
                    var lu3 = LibraryUpdated;
                    if (lu3 != null) lu3();
                }

                State.Running = false;
                State.Phase = "done";
                State.Message = noiseCount > 0
                    ? ("已智能归类 " + deduped.Count + " 部影视（自动过滤 " + noiseCount + " 个花絮/非影视/碎片）")
                    : ("已智能归类 " + deduped.Count + " 部影视作品");
                Emit();
            }
            catch (OperationCanceledException)
            {
                State.Running = false;
                State.Phase = "cancelled";
                State.Message = "已取消扫描";
                Emit();
            }
            catch (Exception ex)
            {
                _store.Log("Scan error: " + ex);
                State.Running = false;
                State.Phase = "error";
                State.Error = ex.Message;
                State.Message = "扫描失败：" + ex.Message;
                Emit();
            }
        }

        public static List<MediaItem> MergeDuplicateItemsByMeta(List<MediaItem> items)
        {
            // Pass 1: Sibling obfuscated mask unification (e.g. unmatched `是II相` S1 1986 merges into matched `是，首相` S2 1987!)
            var absorbed = new HashSet<MediaItem>();
            var matchedItems = items.FindAll(delegate(MediaItem x) { return x.Meta != null && !string.IsNullOrEmpty(x.Meta.Title); });
            foreach (var unmatched in items)
            {
                if (unmatched.Meta != null) continue;
                string raw = !string.IsNullOrWhiteSpace(unmatched.RawTitle) ? unmatched.RawTitle : unmatched.Title;
                foreach (var target in matchedItems)
                {
                    if (target.Kind != unmatched.Kind) continue;
                    if (!MetadataService.MatchesWildcardMask(raw, target.Meta.Title)) continue;
                    if (unmatched.Year.HasValue && target.Year.HasValue && Math.Abs(unmatched.Year.Value - target.Year.Value) > 6) continue;
                    if (unmatched.Kind == "tv" && HasSeasonOverlap(target, unmatched)) continue;

                    MergeIntoTarget(target, unmatched);
                    absorbed.Add(unmatched);
                    break;
                }
            }

            // Pass 2: Merge matched items sharing the exact same DoubanId OR multi-season TV sharing the exact same base series title
            var byMetaId = new Dictionary<string, MediaItem>(StringComparer.OrdinalIgnoreCase);
            var byTvSeriesTitle = new Dictionary<string, MediaItem>(StringComparer.OrdinalIgnoreCase);
            var outList = new List<MediaItem>();

            foreach (var it in items)
            {
                if (absorbed.Contains(it)) continue;
                string mid = it.Meta != null ? (it.Meta.DoubanId ?? "") : "";
                if (string.IsNullOrEmpty(mid))
                {
                    outList.Add(it);
                    continue;
                }

                string mk = it.Kind + ":" + mid;
                MediaItem existing;
                if (byMetaId.TryGetValue(mk, out existing))
                {
                    MergeIntoTarget(existing, it);
                    continue;
                }

                // Multi-season TV merge (e.g. `是，首相 第一季` (1441948, S1 1986) + `是，首相 第二季` (5359940, S2 1987))
                if (it.Kind == "tv" && it.Meta != null && !string.IsNullOrEmpty(it.Meta.Title))
                {
                    string baseSeries = MediaParser.NormalizeKey(MetadataService.StripSeasonSuffix(it.Meta.Title));
                    MediaItem tvTarget;
                    if (baseSeries.Length >= 2 && byTvSeriesTitle.TryGetValue(baseSeries, out tvTarget) &&
                        !HasSeasonOverlap(tvTarget, it) &&
                        (!tvTarget.Year.HasValue || !it.Year.HasValue || Math.Abs(tvTarget.Year.Value - it.Year.Value) <= 8))
                    {
                        MergeIntoTarget(tvTarget, it);
                        byMetaId[mk] = tvTarget;
                        continue;
                    }
                    if (baseSeries.Length >= 2 && !byTvSeriesTitle.ContainsKey(baseSeries))
                        byTvSeriesTitle[baseSeries] = it;
                }

                byMetaId[mk] = it;
                outList.Add(it);
            }
            return outList;
        }

        private static bool HasSeasonOverlap(MediaItem a, MediaItem b)
        {
            var sa = new HashSet<int>();
            foreach (var f in a.Files) if (f.Season.HasValue) sa.Add(f.Season.Value);
            foreach (var f in b.Files) if (f.Season.HasValue && sa.Contains(f.Season.Value)) return true;
            return false;
        }

        private static void MergeIntoTarget(MediaItem target, MediaItem src)
        {
            var seenFids = new HashSet<string>();
            foreach (var f in target.Files) seenFids.Add(f.Fid);
            foreach (var f in src.Files) if (seenFids.Add(f.Fid)) target.Files.Add(f);

            if (src.Meta != null && (target.Meta == null ||
                (src.Meta.Source == "douban" && target.Meta.Source != "douban") ||
                (src.Meta.DetailLoaded && !target.Meta.DetailLoaded)))
            {
                target.Meta = src.Meta;
                if (!string.IsNullOrEmpty(src.Cover)) target.Cover = src.Cover;
                if (!string.IsNullOrEmpty(src.CoverRemote)) target.CoverRemote = src.CoverRemote;
            }

            if (target.Kind == "tv")
            {
                target.Files = MediaParser.DeduplicateTvEpisodes(target.Files);
                target.Files.Sort(delegate(MediaFile a, MediaFile b)
                {
                    int sa = a.Season ?? 1, sb = b.Season ?? 1;
                    if (sa != sb) return sa.CompareTo(sb);
                    int ea = a.Episode ?? 0, eb = b.Episode ?? 0;
                    if (ea != eb) return ea.CompareTo(eb);
                    return string.Compare(a.Name, b.Name, StringComparison.OrdinalIgnoreCase);
                });

                var seasons = new HashSet<int>();
                foreach (var f in target.Files) if (f.Season.HasValue) seasons.Add(f.Season.Value);
                if (seasons.Count >= 2 && target.Meta != null && !string.IsNullOrWhiteSpace(target.Meta.Title))
                {
                    string stripped = MetadataService.StripSeasonSuffix(target.Meta.Title);
                    if (!string.IsNullOrWhiteSpace(stripped)) target.Title = stripped;
                }
                if (src.Year.HasValue && (!target.Year.HasValue || src.Year.Value < target.Year.Value))
                    target.Year = src.Year;
            }
            else
            {
                target.Files.Sort(delegate(MediaFile a, MediaFile b) { return b.Size.CompareTo(a.Size); });
            }

            if (target.Files.Count > 0) target.DefaultFid = target.Files[0].Fid;

            var seenSubs = new HashSet<string>();
            foreach (var s in target.Subtitles) seenSubs.Add(s.Fid);
            foreach (var s in src.Subtitles) if (seenSubs.Add(s.Fid)) target.Subtitles.Add(s);
            if (string.IsNullOrEmpty(target.DefaultSubtitle) && target.Subtitles.Count > 0)
                target.DefaultSubtitle = target.Subtitles[0].Fid;
        }

        private async Task WalkDirAsync(
            string provider,
            string fid,
            string prefix,
            HashSet<string> visited,
            List<QuarkFileEntry> videos,
            List<QuarkFileEntry> subs,
            CancellationToken ct)
        {
            if (!visited.Add(provider + ":" + fid)) return;
            ct.ThrowIfCancellationRequested();

            List<QuarkFileEntry> entries;
            try
            {
                entries = provider == "115"
                    ? await _net115.ListDirAsync(fid, ct).ConfigureAwait(false)
                    : await _quark.ListDirAsync(fid, ct).ConfigureAwait(false);
            }
            catch (QuarkAuthException)
            {
                throw;
            }
            catch (Netdisk115AuthException)
            {
                throw;
            }
            catch
            {
                return;
            }

            foreach (var e in entries)
            {
                ct.ThrowIfCancellationRequested();
                e.Provider = provider;
                e.Path = prefix + "/" + e.Name;
                if (e.IsDir)
                {
                    State.Message = "正在扫描 (" + (provider == "115" ? "115" : "夸克") + ")：" + e.Name;
                    Emit();
                    await WalkDirAsync(provider, e.Fid, e.Path, visited, videos, subs, ct).ConfigureAwait(false);
                }
                else if (MediaParser.IsVideo(e.Name))
                {
                    videos.Add(e);
                    State.FilesFound = videos.Count;
                    if (videos.Count % 5 == 0) Emit();
                }
                else if (MediaParser.IsSubtitle(e.Name))
                {
                    subs.Add(e);
                }
            }
        }

        public async Task<Tuple<int, int>> EnrichMissingAsync(CancellationToken ct = default(CancellationToken))
        {
            if (State.Running) return Tuple.Create(0, 0);
            var missing = _store.Library.FindAll(delegate(MediaItem x)
            {
                if (x.ManualLocked) return false;
                return x.Meta == null || !MetadataService.IsMetaConsistentWithLocal(x, x.Meta) || string.IsNullOrEmpty(_store.ResolveCoverLocalPath(x));
            });
            if (missing.Count == 0) return Tuple.Create(0, 0);

            State = new ScanProgressState
            {
                Running = true,
                Phase = "metadata",
                MetadataTotal = missing.Count,
                MetadataDone = 0,
                Message = "正在智能校验与补全海报…"
            };
            Emit();

            int matched = 0;
            try
            {
                for (int i = 0; i < missing.Count; i++)
                {
                    ct.ThrowIfCancellationRequested();
                    var it = missing[i];
                    if (it.Meta != null && !MetadataService.IsMetaConsistentWithLocal(it, it.Meta))
                    {
                        it.Title = !string.IsNullOrWhiteSpace(it.RawTitle) ? it.RawTitle : it.Title;
                        it.Meta = null;
                        it.Cover = "";
                        it.CoverRemote = "";
                    }
                    State.Message = "正在匹配海报 (" + (i + 1) + "/" + missing.Count + ")：" + it.Title;
                    Emit();
                    try
                    {
                        if (await _meta.MatchAndApplyAsync(it, ct).ConfigureAwait(false))
                        {
                            matched++;
                            _store.SaveLibrary();
                            var lu = LibraryUpdated;
                            if (lu != null) lu();
                        }
                    }
                    catch { }
                    State.MetadataDone = i + 1;
                    Emit();
                }
                var deduped = MergeDuplicateItemsByMeta(_store.Library);
                if (deduped.Count != _store.Library.Count)
                {
                    _store.Library.Clear();
                    _store.Library.AddRange(deduped);
                    _store.SaveLibrary();
                    var lu2 = LibraryUpdated;
                    if (lu2 != null) lu2();
                }
            }
            finally
            {
                State.Running = false;
                State.Phase = "done";
                State.Message = matched > 0 ? ("已匹配 " + matched + " 张影视海报") : "海报检查完成";
                Emit();
            }
            return Tuple.Create(matched, missing.Count);
        }
    }
}
