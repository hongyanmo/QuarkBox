using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using System.Web.Script.Serialization;

namespace QuarkBoxNative
{
    public class MetadataService
    {
        private readonly AppStore _store;
        private readonly HttpClient _http;
        private readonly JavaScriptSerializer _json;
        private long _doubanBlockedUntil;
        private long _lastDoubanAt;
        private long _lastWmdbAt;

        private static readonly HashSet<string> LegitTrailingAcronyms = new HashSet<string>(StringComparer.Ordinal)
        {
            "FA", "TV", "HD", "4K", "2K", "3D", "SP", "OVA", "OAD", "OST", "EX", "DX", "GT", "GX", "II", "III", "IV", "VI", "AI", "VR", "AR", "VIP"
        };

        public MetadataService(AppStore store)
        {
            _store = store;
            _json = new JavaScriptSerializer { MaxJsonLength = 16 * 1024 * 1024 };
            var h = new HttpClientHandler
            {
                AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate
            };
            _http = new HttpClient(h) { Timeout = TimeSpan.FromSeconds(18) };
        }

        /* ==================== Obfuscated Wildcard Mask Engine ==================== */

        public static bool TryExtractMaskedCjk(string rawTitle, out string demaskedQuery, out Regex anchoredRegex, out int anchorCount)
        {
            demaskedQuery = "";
            anchoredRegex = null;
            anchorCount = 0;
            string s = StripSeasonSuffix(rawTitle ?? "").Trim();
            if (!MediaParser.HasCjk(s)) return false;

            // Detect uppercase anti-censorship mask letters mixed into CJK title (e.g. 是A首A, 是II相, 大BB朝1566, 奥G赛)
            var tokens = Regex.Matches(s, @"[\u4e00-\u9fa5\d]+|[A-Z]{1,3}");
            if (tokens.Count < 2) return false;

            var sbQuery = new StringBuilder();
            var sbRegex = new StringBuilder("^");
            int maskCount = 0;
            int cjkChars = 0;

            for (int i = 0; i < tokens.Count; i++)
            {
                string tok = tokens[i].Value;
                bool isUpperLetters = tok.All(delegate(char ch) { return ch >= 'A' && ch <= 'Z'; });
                bool isTrailing = (i == tokens.Count - 1);
                bool prevIsCjk = i > 0 && MediaParser.HasCjk(tokens[i - 1].Value);
                bool nextIsCjk = i + 1 < tokens.Count && MediaParser.HasCjk(tokens[i + 1].Value);

                if (isUpperLetters && (prevIsCjk || nextIsCjk) && !(isTrailing && LegitTrailingAcronyms.Contains(tok)))
                {
                    maskCount++;
                    int maxSpan = Math.Min(4, tok.Length + 2);
                    sbRegex.Append(".{0,").Append(maxSpan).Append("}");
                }
                else
                {
                    string normTok = MediaParser.NormalizeKey(tok);
                    sbQuery.Append(tok);
                    sbRegex.Append(Regex.Escape(normTok));
                    foreach (char ch in tok)
                    {
                        if (ch >= '\u4E00' && ch <= '\u9FFF') cjkChars++;
                    }
                    anchorCount += normTok.Length;
                }
            }

            if (maskCount == 0 || cjkChars < 2 || anchorCount < 2) return false;
            sbRegex.Append("$");
            demaskedQuery = sbQuery.ToString().Trim();
            anchoredRegex = new Regex(sbRegex.ToString(), RegexOptions.IgnoreCase);
            return demaskedQuery.Length >= 2;
        }

        public static bool MatchesWildcardMask(string maskedLocalTitle, string candTitle)
        {
            string dq;
            Regex re;
            int anchorCount;
            if (!TryExtractMaskedCjk(maskedLocalTitle, out dq, out re, out anchorCount)) return false;
            string normCand = MediaParser.NormalizeKey(StripSeasonSuffix(candTitle ?? ""));
            if (normCand.Length < anchorCount + 1) return false;
            return re.IsMatch(normCand);
        }

        public static List<string> BuildQueryVariants(string rawTitle, string altTitle = "")
        {
            var list = new List<string>();
            var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            Action<string> add = delegate(string q)
            {
                string t = (q ?? "").Trim(' ', '-', '_', '.', ':', '：', '/', '|');
                t = Regex.Replace(t, @"\s{2,}", " ");
                if (t.Length >= 2 && seen.Add(t)) list.Add(t);
            };

            string baseQ = (rawTitle ?? "").Trim();
            string clean = Regex.Replace(baseQ, @"\[[^\]]*\]|【[^】]*】|「[^」]*」|『[^』]*』|\([^)]*\)|（[^）]*）", " ");
            clean = Regex.Replace(clean, @"(限定版|加长版|导演剪辑版|未删减版?|重映版|修复版|珍藏版|国英双语|国粤双语|中英双字|特效字幕)", " ", RegexOptions.IgnoreCase);
            clean = MediaParser.CollapseSpacedCjk(Regex.Replace(clean, @"\s{2,}", " ").Trim());

            // If masked CJK title (e.g. 是A首A -> 是首), search de-masked variant FIRST!
            string demasked;
            Regex maskRe;
            int ac;
            if (TryExtractMaskedCjk(clean, out demasked, out maskRe, out ac))
            {
                add(demasked);
            }

            add(clean);

            Match cnMatch = Regex.Match(clean, @"^([\u4e00-\u9fa5][\u4e00-\u9fa5\d：:·\-\s]{1,32})\s+[A-Za-z]");
            if (cnMatch.Success) add(cnMatch.Groups[1].Value);

            int colonIdx = clean.IndexOfAny(new[] { ':', '：' });
            if (colonIdx > 1)
            {
                add(clean.Substring(0, colonIdx));
                add(clean.Replace(":", " ").Replace("：", " "));
            }

            if (!string.IsNullOrWhiteSpace(altTitle)) add(altTitle);

            Match enMatch = Regex.Match(clean, @"([A-Za-z][A-Za-z0-9\s:'\-]{3,})");
            if (enMatch.Success)
            {
                string en = enMatch.Groups[1].Value.Trim();
                add(en);
                // Franchise-prefix fallback for 3+ word English movie sequels (e.g. "Resident Evil Retribution" -> "Resident Evil")
                // so Maoyan's strict subtitle search still recalls the franchise; strict confidence gate still validates the full title!
                var enWords = Regex.Matches(en, @"[A-Za-z0-9]+");
                if (enWords.Count >= 3)
                {
                    string prefix2 = enWords[0].Value + " " + enWords[1].Value;
                    if (prefix2.Length >= 5) add(prefix2);
                }
            }

            add(baseQ);
            return list;
        }

        /// <summary>
        /// Searches Douban Rexxar + Maoyan + WMDB and fuses results, cross-enriching Douban
        /// search results with original English titles (`enm`) from Maoyan so pure English
        /// filenames like `Blade Runner` / `The Odyssey` verify cleanly against Douban's
        /// Chinese titles (`银翼杀手` / `奥德赛`).
        /// </summary>
        public async Task<List<MetaSearchResult>> SearchAsync(string query, CancellationToken ct = default(CancellationToken), string altTitle = "")
        {
            var variants = BuildQueryVariants(query, altTitle);
            var collected = new List<MetaSearchResult>();
            var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

            Action<List<MetaSearchResult>> absorb = delegate(List<MetaSearchResult> items)
            {
                foreach (var r in items)
                {
                    string k = r.Source + ":" + r.Id + ":" + MediaParser.NormalizeKey(r.Title);
                    if (seen.Add(k)) collected.Add(r);
                }
            };

            foreach (var q in variants)
            {
                ct.ThrowIfCancellationRequested();
                bool needCrossLangEnrich = !MediaParser.HasCjk(q) || !string.IsNullOrWhiteSpace(altTitle);

                // Tier 1: Douban Rexxar
                List<MetaSearchResult> douban = new List<MetaSearchResult>();
                if (JsonHelper.NowMs() > _doubanBlockedUntil)
                {
                    try { douban = await SearchDoubanAsync(q, ct).ConfigureAwait(false); } catch { }
                    absorb(douban);
                }

                // Tier 2: Maoyan (always fuse when cross-language or when Douban returned empty / weak lexical match)
                bool hasStrongDirectHit = collected.Any(delegate(MetaSearchResult r)
                {
                    return TitleSimilarity(query, altTitle, r.Title, r.OriginalTitle) >= 0.78;
                });

                if (douban.Count == 0 || needCrossLangEnrich || !hasStrongDirectHit)
                {
                    try
                    {
                        var maoyan = await SearchMaoyanAsync(q, ct).ConfigureAwait(false);
                        absorb(maoyan);
                    }
                    catch { }
                }

                CrossEnrichOriginalTitles(collected);

                if (collected.Any(delegate(MetaSearchResult r)
                {
                    return TitleSimilarity(query, altTitle, r.Title, r.OriginalTitle) >= 0.78;
                }))
                {
                    return collected;
                }

                // Tier 3: WMDB fallback only if both Douban & Maoyan produced no results for this query
                if (collected.Count == 0)
                {
                    try
                    {
                        var wmdb = await SearchWmdbAsync(q, ct).ConfigureAwait(false);
                        absorb(wmdb);
                    }
                    catch { }
                    CrossEnrichOriginalTitles(collected);
                }
            }
            return collected;
        }

        private static void CrossEnrichOriginalTitles(List<MetaSearchResult> list)
        {
            // Map (normTitle, year) and (normTitle) -> originalTitle from Maoyan/WMDB/Suggest
            var origByTitleYear = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            var origByTitle = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);

            foreach (var r in list)
            {
                if (string.IsNullOrWhiteSpace(r.OriginalTitle)) continue;
                string nt = MediaParser.NormalizeKey(StripSeasonSuffix(r.Title));
                if (nt.Length == 0) continue;
                if (r.Year.HasValue)
                {
                    string ty = nt + ":" + r.Year.Value;
                    if (!origByTitleYear.ContainsKey(ty)) origByTitleYear[ty] = r.OriginalTitle;
                }
                if (!origByTitle.ContainsKey(nt)) origByTitle[nt] = r.OriginalTitle;
            }

            foreach (var r in list)
            {
                if (!string.IsNullOrWhiteSpace(r.OriginalTitle)) continue;
                string nt = MediaParser.NormalizeKey(StripSeasonSuffix(r.Title));
                if (nt.Length == 0) continue;
                string found;
                if (r.Year.HasValue && origByTitleYear.TryGetValue(nt + ":" + r.Year.Value, out found))
                {
                    r.OriginalTitle = found;
                }
                else if (origByTitle.TryGetValue(nt, out found))
                {
                    r.OriginalTitle = found;
                }
            }
        }

        private async Task WaitDoubanSlotAsync(CancellationToken ct)
        {
            long wait = _lastDoubanAt + 780 - JsonHelper.NowMs();
            if (wait > 0) await Task.Delay((int)wait, ct).ConfigureAwait(false);
            _lastDoubanAt = JsonHelper.NowMs();
        }

        private static string UpgradeDoubanPosterUrl(string url)
        {
            if (string.IsNullOrEmpty(url)) return "";
            return Regex.Replace(url, @"/h/\d+/", "/h/800/");
        }

        private async Task<List<MetaSearchResult>> SearchDoubanAsync(string query, CancellationToken ct)
        {
            var outList = new List<MetaSearchResult>();
            string url = "https://m.douban.com/rexxar/api/v2/search?q=" + Uri.EscapeDataString(query) + "&count=12";

            for (int attempt = 0; attempt < 2; attempt++)
            {
                await WaitDoubanSlotAsync(ct).ConfigureAwait(false);
                using (var req = new HttpRequestMessage(HttpMethod.Get, url))
                {
                    req.Headers.TryAddWithoutValidation("User-Agent", QuarkClient.WEB_UA);
                    req.Headers.TryAddWithoutValidation("Referer", "https://m.douban.com/search/");
                    req.Headers.TryAddWithoutValidation("Accept", "application/json");
                    using (var res = await _http.SendAsync(req, ct).ConfigureAwait(false))
                    {
                        int code = (int)res.StatusCode;
                        if (code == 403 || code == 429)
                        {
                            if (attempt == 0)
                            {
                                await Task.Delay(1600, ct).ConfigureAwait(false);
                                continue;
                            }
                            _doubanBlockedUntil = JsonHelper.NowMs() + 20 * 1000;
                            return outList;
                        }
                        if (!res.IsSuccessStatusCode) return outList;

                        string txt = await res.Content.ReadAsStringAsync().ConfigureAwait(false);
                        var json = _json.DeserializeObject(txt) as Dictionary<string, object>;
                        var subj = JsonHelper.Dict(json, "subjects");
                        foreach (var o in JsonHelper.List(subj, "items"))
                        {
                            var it = o as Dictionary<string, object>;
                            if (it == null) continue;
                            string tt = JsonHelper.Str(it, "target_type");
                            if (tt != "movie" && tt != "tv") continue;
                            var target = JsonHelper.Dict(it, "target");
                            if (target == null) continue;
                            var rating = JsonHelper.Dict(target, "rating");
                            string rawCover = JsonHelper.Str(target, "cover_url");
                            var r = new MetaSearchResult
                            {
                                Id = JsonHelper.Str(target, "id"),
                                Title = JsonHelper.Str(target, "title"),
                                Year = JsonHelper.NullableInt(target, "year"),
                                Img = UpgradeDoubanPosterUrl(rawCover),
                                IsTv = tt == "tv",
                                Rating = JsonHelper.Double(rating, "value"),
                                RatingCount = JsonHelper.Int(rating, "count"),
                                EpisodesCount = JsonHelper.Int(target, "episodes_count"),
                                Source = "douban"
                            };
                            ParseCardSubtitle(JsonHelper.Str(target, "card_subtitle"), r);
                            outList.Add(r);
                        }
                        return outList;
                    }
                }
            }
            return outList;
        }

        private async Task EnrichDoubanDetailAsync(MetaSearchResult r, CancellationToken ct)
        {
            if (r == null || r.Source != "douban" || string.IsNullOrEmpty(r.Id)) return;
            if (JsonHelper.NowMs() <= _doubanBlockedUntil) return;
            try
            {
                await WaitDoubanSlotAsync(ct).ConfigureAwait(false);
                string endpoint = r.IsTv ? "tv" : "movie";
                string url = "https://m.douban.com/rexxar/api/v2/" + endpoint + "/" + Uri.EscapeDataString(r.Id);
                using (var req = new HttpRequestMessage(HttpMethod.Get, url))
                {
                    req.Headers.TryAddWithoutValidation("User-Agent", QuarkClient.WEB_UA);
                    req.Headers.TryAddWithoutValidation("Referer", "https://m.douban.com/movie/subject/" + r.Id + "/");
                    req.Headers.TryAddWithoutValidation("Accept", "application/json");
                    using (var res = await _http.SendAsync(req, ct).ConfigureAwait(false))
                    {
                        if (!res.IsSuccessStatusCode) return;
                        string txt = await res.Content.ReadAsStringAsync().ConfigureAwait(false);
                        var d = _json.DeserializeObject(txt) as Dictionary<string, object>;
                        if (d == null) return;

                        string intro = JsonHelper.Str(d, "intro").Trim();
                        if (!string.IsNullOrEmpty(intro)) r.Intro = intro;

                        string orig = JsonHelper.Str(d, "original_title").Trim();
                        if (!string.IsNullOrEmpty(orig)) r.OriginalTitle = orig;

                        var pic = JsonHelper.Dict(d, "pic");
                        string largePic = JsonHelper.Str(pic, "large");
                        if (!string.IsNullOrEmpty(largePic)) r.Img = largePic;

                        var genres = JsonHelper.StrList(d, "genres");
                        if (genres.Count > 0) r.Genres = genres;
                        var countries = JsonHelper.StrList(d, "countries");
                        if (countries.Count > 0) r.Countries = countries;
                        var durs = JsonHelper.StrList(d, "durations");
                        if (durs.Count > 0) r.Durations = durs;

                        int eps = JsonHelper.Int(d, "episodes_count");
                        if (eps > 0) r.EpisodesCount = eps;

                        var dirs = ExtractDoubanPeople(JsonHelper.List(d, "directors"), 5);
                        if (dirs.Count > 0) r.Directors = dirs;
                        var acts = ExtractDoubanPeople(JsonHelper.List(d, "actors"), 12);
                        if (acts.Count > 0) r.Actors = acts;
                    }
                }
            }
            catch { }
        }

        private static List<string> ExtractDoubanPeople(List<object> arr, int max)
        {
            var outList = new List<string>();
            foreach (var o in arr)
            {
                var d = o as Dictionary<string, object>;
                if (d == null) continue;
                string name = JsonHelper.Str(d, "name").Trim();
                if (name.Length > 0 && outList.Count < max) outList.Add(name);
            }
            return outList;
        }

        private async Task<List<MetaSearchResult>> SearchMaoyanAsync(string query, CancellationToken ct)
        {
            var outList = new List<MetaSearchResult>();
            string url = "https://m.maoyan.com/ajax/search?kw=" + Uri.EscapeDataString(query) + "&cityId=1&stype=-1";
            using (var req = new HttpRequestMessage(HttpMethod.Get, url))
            {
                req.Headers.TryAddWithoutValidation("User-Agent", QuarkClient.WEB_UA);
                req.Headers.TryAddWithoutValidation("Referer", "https://m.maoyan.com/");
                req.Headers.TryAddWithoutValidation("Accept", "application/json");
                using (var res = await _http.SendAsync(req, ct).ConfigureAwait(false))
                {
                    if (!res.IsSuccessStatusCode) return outList;
                    string txt = await res.Content.ReadAsStringAsync().ConfigureAwait(false);
                    var json = _json.DeserializeObject(txt) as Dictionary<string, object>;
                    var movies = JsonHelper.Dict(json, "movies");
                    foreach (var o in JsonHelper.List(movies, "list"))
                    {
                        var m = o as Dictionary<string, object>;
                        if (m == null) continue;
                        string nm = JsonHelper.Str(m, "nm").Trim();
                        if (string.IsNullOrEmpty(nm)) continue;

                        string img = JsonHelper.Str(m, "img").Replace("/w.h/", "/464.644/");
                        int? yr = null;
                        string rt = JsonHelper.Str(m, "rt", JsonHelper.Str(m, "pubDesc"));
                        Match ym = Regex.Match(rt, @"(19|20)\d{2}");
                        if (ym.Success) yr = int.Parse(ym.Value);

                        int dur = JsonHelper.Int(m, "dur");
                        string pubDesc = JsonHelper.Str(m, "pubDesc");
                        bool isTv = pubDesc.Contains("开播") || JsonHelper.Int(m, "type") == 2 || Regex.IsMatch(nm, @"第[一二三四五六七八九十\d]+季");

                        var r = new MetaSearchResult
                        {
                            Id = "my_" + JsonHelper.Str(m, "id"),
                            Title = nm,
                            OriginalTitle = JsonHelper.Str(m, "enm"),
                            Year = yr,
                            Img = img,
                            IsTv = isTv,
                            Rating = JsonHelper.Double(m, "sc"),
                            Source = "maoyan"
                        };
                        if (dur > 0) r.Durations.Add(dur + "分钟");
                        foreach (var g in JsonHelper.Str(m, "cat").Split(new[] { ',', '，', '/' }, StringSplitOptions.RemoveEmptyEntries))
                            r.Genres.Add(g.Trim());
                        foreach (var c in JsonHelper.Str(m, "fra").Split(new[] { ',', '，', '/' }, StringSplitOptions.RemoveEmptyEntries))
                            r.Countries.Add(c.Trim());
                        foreach (var d in JsonHelper.Str(m, "dir").Split(new[] { ',', '，', '/' }, StringSplitOptions.RemoveEmptyEntries))
                            if (r.Directors.Count < 5) r.Directors.Add(d.Trim());
                        foreach (var a in JsonHelper.Str(m, "star").Split(new[] { ',', '，', '/' }, StringSplitOptions.RemoveEmptyEntries))
                            if (r.Actors.Count < 10) r.Actors.Add(a.Trim());
                        outList.Add(r);
                    }
                }
            }
            return outList;
        }

        private static void ParseCardSubtitle(string card, MetaSearchResult r)
        {
            if (string.IsNullOrWhiteSpace(card)) return;
            var parts = card.Split(new[] { " / " }, StringSplitOptions.None);
            if (parts.Length > 0)
                foreach (var x in parts[0].Split(new[] { ' ' }, StringSplitOptions.RemoveEmptyEntries)) r.Countries.Add(x);
            if (parts.Length > 1)
                foreach (var x in parts[1].Split(new[] { ' ' }, StringSplitOptions.RemoveEmptyEntries)) r.Genres.Add(x);
            if (parts.Length > 2)
                foreach (var x in parts[2].Split(new[] { ' ' }, StringSplitOptions.RemoveEmptyEntries)) r.Directors.Add(x);
            if (parts.Length > 3)
                foreach (var x in parts[3].Split(new[] { ' ' }, StringSplitOptions.RemoveEmptyEntries)) r.Actors.Add(x);
        }

        private async Task<List<MetaSearchResult>> SearchWmdbAsync(string query, CancellationToken ct)
        {
            long wait = _lastWmdbAt + 3500 - JsonHelper.NowMs();
            if (wait > 0) await Task.Delay((int)wait, ct).ConfigureAwait(false);
            _lastWmdbAt = JsonHelper.NowMs();

            var outList = new List<MetaSearchResult>();
            string url = "https://api.wmdb.tv/api/v1/movie/search?q=" + Uri.EscapeDataString(query) + "&limit=8";
            using (var req = new HttpRequestMessage(HttpMethod.Get, url))
            {
                req.Headers.TryAddWithoutValidation("User-Agent", QuarkClient.WEB_UA);
                req.Headers.TryAddWithoutValidation("Referer", "https://wmdb.tv/");
                using (var res = await _http.SendAsync(req, ct).ConfigureAwait(false))
                {
                    if (!res.IsSuccessStatusCode) return outList;
                    string txt = await res.Content.ReadAsStringAsync().ConfigureAwait(false);
                    object parsed = _json.DeserializeObject(txt);
                    var itemsArr = new List<object>();
                    if (parsed is object[]) itemsArr.AddRange((object[])parsed);
                    else if (parsed is Dictionary<string, object>)
                        itemsArr.AddRange(JsonHelper.List(parsed as Dictionary<string, object>, "data"));

                    foreach (var o in itemsArr)
                    {
                        var it = o as Dictionary<string, object>;
                        if (it == null) continue;
                        var dataList = JsonHelper.List(it, "data");
                        var data = dataList.Count > 0 ? dataList[0] as Dictionary<string, object> : null;
                        if (data == null) continue;

                        int? yr = null;
                        var ym = Regex.Match(JsonHelper.Str(it, "year"), @"(19|20)\d{2}");
                        if (ym.Success) yr = int.Parse(ym.Value);

                        int dur = JsonHelper.Int(it, "duration");
                        var r = new MetaSearchResult
                        {
                            Id = JsonHelper.Str(it, "doubanId", JsonHelper.Str(it, "imdbId")),
                            Title = JsonHelper.Str(data, "name", JsonHelper.Str(it, "originalName")),
                            OriginalTitle = JsonHelper.Str(it, "originalName"),
                            Year = yr,
                            Img = JsonHelper.Str(data, "poster"),
                            IsTv = JsonHelper.Str(it, "type") == "TVSeries",
                            Rating = JsonHelper.Double(it, "doubanRating"),
                            RatingCount = JsonHelper.Int(it, "doubanVotes"),
                            EpisodesCount = JsonHelper.Int(it, "episodes"),
                            Intro = JsonHelper.Str(data, "description").Trim(),
                            Source = "wmdb"
                        };
                        if (dur > 0) r.Durations.Add((int)Math.Round(dur / 60.0) + "分钟");
                        foreach (var g in JsonHelper.Str(data, "genre").Split(new[] { '/' }, StringSplitOptions.RemoveEmptyEntries))
                            r.Genres.Add(g.Trim());
                        foreach (var c in JsonHelper.Str(data, "country").Split(new[] { '/' }, StringSplitOptions.RemoveEmptyEntries))
                            r.Countries.Add(c.Trim());
                        foreach (var name in FlattenWmdbNames(JsonHelper.List(it, "director"))) r.Directors.Add(name);
                        foreach (var name in FlattenWmdbNames(JsonHelper.List(it, "actor"))) r.Actors.Add(name);
                        outList.Add(r);
                    }
                }
            }
            return outList;
        }

        private static List<string> FlattenWmdbNames(List<object> entries)
        {
            var r = new List<string>();
            foreach (var o in entries)
            {
                var d = o as Dictionary<string, object>;
                if (d == null) continue;
                foreach (var inner in JsonHelper.List(d, "data"))
                {
                    string name = JsonHelper.Str(inner as Dictionary<string, object>, "name");
                    if (name.Length > 0 && r.Count < 14) r.Add(name);
                }
            }
            return r;
        }

        public static double TitleSimilarity(string localTitle, string altTitle, string candTitle, string candOrig)
        {
            var localVars = new List<string>();
            string l1 = StripSeasonSuffix(localTitle);
            string l2 = StripSeasonSuffix(altTitle);
            if (l1.Length > 0) localVars.Add(l1);
            if (l2.Length > 0 && l2 != l1) localVars.Add(l2);

            var candVars = new List<string>();
            string c1 = StripSeasonSuffix(candTitle);
            string c2 = StripSeasonSuffix(candOrig);
            if (c1.Length > 0) candVars.Add(c1);
            if (c2.Length > 0 && c2 != c1) candVars.Add(c2);

            double best = 0;
            foreach (var a in localVars)
            {
                foreach (var b in candVars)
                {
                    double s = PairSimilarity(a, b);
                    if (s > best) best = s;
                }
            }
            return best;
        }

        private static double PairSimilarity(string aRaw, string bRaw)
        {
            string a = MediaParser.NormalizeKey(aRaw);
            string b = MediaParser.NormalizeKey(bRaw);
            if (a.Length == 0 || b.Length == 0) return 0;
            if (a == b) return 1.0;

            if (a.Contains(b) || b.Contains(a))
            {
                double ratio = (double)Math.Min(a.Length, b.Length) / Math.Max(a.Length, b.Length);
                return 0.62 + 0.35 * ratio;
            }

            if (MediaParser.HasCjk(a) && MediaParser.HasCjk(b))
            {
                string sh = a.Length <= b.Length ? a : b;
                string lo = a.Length <= b.Length ? b : a;
                if (sh.Length >= 3 && IsSubsequence(sh, lo))
                {
                    double ratio = (double)sh.Length / lo.Length;
                    if (ratio >= 0.45) return 0.55 + 0.35 * ratio;
                }
                return DiceBigram(a, b);
            }

            var stop = new HashSet<string> { "the", "a", "an", "of", "in", "on", "to", "and", "or", "at", "for" };
            var wa = new HashSet<string>();
            foreach (Match m in Regex.Matches((aRaw ?? "").ToLowerInvariant(), @"[a-z0-9]+"))
                if (!stop.Contains(m.Value)) wa.Add(m.Value);
            var wb = new HashSet<string>();
            foreach (Match m in Regex.Matches((bRaw ?? "").ToLowerInvariant(), @"[a-z0-9]+"))
                if (!stop.Contains(m.Value)) wb.Add(m.Value);
            if (wa.Count == 0 || wb.Count == 0) return DiceBigram(a, b);

            int inter = 0;
            foreach (var w in wa) if (wb.Contains(w)) inter++;
            int union = wa.Count + wb.Count - inter;
            return union > 0 ? (double)inter / union : 0;
        }

        private static bool IsSubsequence(string sh, string lo)
        {
            int i = 0;
            for (int j = 0; j < lo.Length && i < sh.Length; j++)
                if (lo[j] == sh[i]) i++;
            return i == sh.Length;
        }

        private static double DiceBigram(string a, string b)
        {
            if (a.Length < 2 || b.Length < 2) return a == b ? 1.0 : 0.0;
            var map = new Dictionary<string, int>();
            for (int i = 0; i < a.Length - 1; i++)
            {
                string g = a.Substring(i, 2);
                int c;
                map.TryGetValue(g, out c);
                map[g] = c + 1;
            }
            int overlap = 0;
            for (int i = 0; i < b.Length - 1; i++)
            {
                string g = b.Substring(i, 2);
                int c;
                if (map.TryGetValue(g, out c) && c > 0)
                {
                    overlap++;
                    map[g] = c - 1;
                }
            }
            return (2.0 * overlap) / ((a.Length - 1) + (b.Length - 1));
        }

        public static string StripSeasonSuffix(string s)
        {
            return Regex.Replace((s ?? "").Trim(), @"[\s·:：\-]*(?:第\s*(?:\d{1,2}|[一二三四五六七八九十]+)\s*季|Season\s*\d{1,2}|S0?\d{1,2})$", "", RegexOptions.IgnoreCase).Trim();
        }

        public static bool IsMetaConsistentWithLocal(MediaItem item, MediaMeta meta)
        {
            if (item == null || meta == null) return false;
            string local = !string.IsNullOrWhiteSpace(item.RawTitle) ? item.RawTitle : item.Title;
            if (MediaParser.HasCjk(local) && !MediaParser.HasCjk(meta.Title))
            {
                double enSim = !string.IsNullOrEmpty(item.AltTitle) ? PairSimilarity(item.AltTitle, meta.Title) : 0;
                if (enSim < 0.80) return false;
            }

            double sim = TitleSimilarity(local, item.AltTitle, meta.Title, meta.OriginalTitle);
            if (sim < 0.42)
            {
                // Allow verified masked Quark titles (e.g. 是A首A / 是II相 -> 是，首相) when year aligns tightly
                bool maskOk = MatchesWildcardMask(local, meta.Title)
                    && item.Year.HasValue && meta.Year.HasValue
                    && Math.Abs(item.Year.Value - meta.Year.Value) <= 2;
                if (!maskOk) return false;
                sim = 0.84;
            }

            // Purge stale remake/adaptation mismatches (e.g. 钢之炼金术师 2003 wrongly holding 钢之炼金术师FA 2009!)
            if (item.Year.HasValue && meta.Year.HasValue && Math.Abs(item.Year.Value - meta.Year.Value) >= 5 && sim < 0.96)
                return false;
            return true;
        }

        private static double EffectiveSimilarity(MediaItem item, MetaSearchResult c, bool hasConsensus)
        {
            string local = !string.IsNullOrWhiteSpace(item.RawTitle) ? item.RawTitle : item.Title;
            double sim = TitleSimilarity(local, item.AltTitle, c.Title, c.OriginalTitle);

            // Anchored wildcard mask match for Quark obfuscated titles (e.g. 是A首A (1987) -> 是，首相 第二季 (1987))
            if (sim < 0.80 && MatchesWildcardMask(local, c.Title))
            {
                bool wantTv = item.Kind == "tv";
                if (c.IsTv == wantTv && item.Year.HasValue && c.Year.HasValue && Math.Abs(item.Year.Value - c.Year.Value) <= 1)
                {
                    sim = Math.Max(sim, 0.84);
                }
            }

            // Cross-engine homophone consensus (e.g. `澳德塞` 2026 where BOTH Douban & Maoyan agree on `奥德赛` 2026)
            if (sim < 0.72 && hasConsensus && MediaParser.HasCjk(local) && MediaParser.HasCjk(c.Title))
            {
                string na = MediaParser.NormalizeKey(local);
                string nb = MediaParser.NormalizeKey(StripSeasonSuffix(c.Title));
                bool wantTv = item.Kind == "tv";
                if (c.IsTv == wantTv && item.Year.HasValue && c.Year.HasValue && item.Year.Value == c.Year.Value &&
                    na.Length >= 2 && na.Length <= 8 && Math.Abs(na.Length - nb.Length) <= 1)
                {
                    sim = Math.Max(sim, 0.78);
                }
            }
            return sim;
        }

        private static int ScoreCandidate(MediaItem item, MetaSearchResult c, bool hasConsensus)
        {
            string local = !string.IsNullOrWhiteSpace(item.RawTitle) ? item.RawTitle : item.Title;
            if (MediaParser.HasCjk(local) && !MediaParser.HasCjk(c.Title))
            {
                double enSim = !string.IsNullOrEmpty(item.AltTitle) ? PairSimilarity(item.AltTitle, c.Title) : 0;
                if (enSim < 0.80) return -500;
            }
            double sim = EffectiveSimilarity(item, c, hasConsensus);
            if (sim < 0.35) return -500;

            int sc = (int)Math.Round(sim * 85.0);
            bool wantTv = item.Kind == "tv";
            sc += (c.IsTv == wantTv) ? 20 : -12;
            if (item.Year.HasValue && c.Year.HasValue)
            {
                int diff = Math.Abs(item.Year.Value - c.Year.Value);
                if (diff == 0) sc += 35;
                else if (diff == 1) sc += 18;
                else if (diff > 3) sc -= Math.Min(45, diff * 6);
            }
            if (!string.IsNullOrEmpty(c.Img)) sc += 6;
            if (c.Rating > 0) sc += 4;
            if (c.Source == "douban") sc += 8;
            return sc;
        }

        private static HashSet<string> FindCrossEngineConsensusKeys(List<MetaSearchResult> results)
        {
            var doubanKeys = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            var maoyanKeys = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (var r in results)
            {
                if (!r.Year.HasValue) continue;
                string k = MediaParser.NormalizeKey(StripSeasonSuffix(r.Title)) + ":" + r.Year.Value;
                if (r.Source == "douban") doubanKeys.Add(k);
                else if (r.Source == "maoyan") maoyanKeys.Add(k);
            }
            doubanKeys.IntersectWith(maoyanKeys);
            return doubanKeys;
        }

        public async Task<bool> MatchAndApplyAsync(MediaItem item, CancellationToken ct = default(CancellationToken))
        {
            string queryTitle = !string.IsNullOrWhiteSpace(item.RawTitle) ? item.RawTitle : item.Title;
            var results = await SearchAsync(queryTitle, ct, item.AltTitle).ConfigureAwait(false);
            if (results.Count == 0 && !string.IsNullOrWhiteSpace(item.AltTitle))
                results = await SearchAsync(item.AltTitle, ct).ConfigureAwait(false);
            if (results.Count == 0) return false;

            var consensusKeys = FindCrossEngineConsensusKeys(results);

            MetaSearchResult best;
            int bestScore;
            double bestSim;
            PickBestCandidate(item, results, consensusKeys, out best, out bestScore, out bestSim);

            // Pre-score fallback: if Douban search omitted `original_title` and Maoyan didn't cover it,
            // inspect top 2 year-matching Douban candidates' detail to verify their real `original_title`!
            if ((best == null || bestScore < 58 || bestSim < 0.42) && (!MediaParser.HasCjk(queryTitle) || !string.IsNullOrWhiteSpace(item.AltTitle)))
            {
                var doubanToVerify = results
                    .Where(delegate(MetaSearchResult r) { return r.Source == "douban" && string.IsNullOrWhiteSpace(r.OriginalTitle); })
                    .OrderBy(delegate(MetaSearchResult r)
                    {
                        int yDiff = (item.Year.HasValue && r.Year.HasValue) ? Math.Abs(item.Year.Value - r.Year.Value) : 50;
                        int kindPen = (r.IsTv == (item.Kind == "tv")) ? 0 : 20;
                        return yDiff + kindPen;
                    })
                    .Take(2)
                    .ToList();

                foreach (var dc in doubanToVerify)
                {
                    await EnrichDoubanDetailAsync(dc, ct).ConfigureAwait(false);
                }
                if (doubanToVerify.Count > 0)
                {
                    PickBestCandidate(item, results, consensusKeys, out best, out bestScore, out bestSim);
                }
            }

            if (best == null || bestScore < 58 || bestSim < 0.42) return false;

            string searchThumb = best.Img;
            if (best.Source == "douban" && string.IsNullOrEmpty(best.Intro))
                await EnrichDoubanDetailAsync(best, ct).ConfigureAwait(false);
            await ApplySearchResultAsync(item, best, ct, searchThumb).ConfigureAwait(false);
            return true;
        }

        private static void PickBestCandidate(
            MediaItem item,
            List<MetaSearchResult> results,
            HashSet<string> consensusKeys,
            out MetaSearchResult best,
            out int bestScore,
            out double bestSim)
        {
            best = null;
            bestScore = int.MinValue;
            bestSim = 0;

            foreach (var c in results)
            {
                string ck = c.Year.HasValue ? (MediaParser.NormalizeKey(StripSeasonSuffix(c.Title)) + ":" + c.Year.Value) : "";
                bool hasConsensus = ck.Length > 0 && consensusKeys.Contains(ck);
                int sc = ScoreCandidate(item, c, hasConsensus);
                if (sc > bestScore)
                {
                    bestScore = sc;
                    best = c;
                    bestSim = EffectiveSimilarity(item, c, hasConsensus);
                }
            }
        }

        public async Task ApplySearchResultAsync(MediaItem item, MetaSearchResult r, CancellationToken ct = default(CancellationToken), string fallbackImg = "")
        {
            string localCover = "";
            if (!string.IsNullOrEmpty(r.Img))
                localCover = await DownloadCoverAsync(r.Id, r.Img, ct).ConfigureAwait(false);
            if (string.IsNullOrEmpty(localCover) && !string.IsNullOrEmpty(fallbackImg) && fallbackImg != r.Img)
                localCover = await DownloadCoverAsync(r.Id, fallbackImg, ct).ConfigureAwait(false);

            item.Meta = new MediaMeta
            {
                DoubanId = r.Id,
                IsTv = r.IsTv,
                Title = r.Title,
                OriginalTitle = r.OriginalTitle,
                Year = r.Year ?? item.Year,
                Rating = r.Rating,
                RatingCount = r.RatingCount,
                Genres = new List<string>(r.Genres),
                Countries = new List<string>(r.Countries),
                Intro = r.Intro,
                CoverUrl = r.Img,
                Cover = string.IsNullOrEmpty(localCover) ? "" : ("/covers/" + Path.GetFileName(localCover)),
                CoverRemote = r.Img,
                Directors = new List<string>(r.Directors),
                Actors = new List<string>(r.Actors),
                Durations = new List<string>(r.Durations),
                EpisodesCount = r.EpisodesCount,
                DetailLoaded = !string.IsNullOrEmpty(r.Intro),
                Source = r.Source
            };

            var seasons = new HashSet<int>();
            foreach (var f in item.Files) if (f.Season.HasValue) seasons.Add(f.Season.Value);
            string displayTitle = (item.Kind == "tv" && seasons.Count >= 2)
                ? StripSeasonSuffix(r.Title)
                : r.Title;
            if (!string.IsNullOrWhiteSpace(displayTitle)) item.Title = displayTitle;
            else if (!string.IsNullOrEmpty(r.Title)) item.Title = r.Title;

            if (r.Year.HasValue) item.Year = r.Year;
            if (!string.IsNullOrEmpty(localCover)) item.Cover = "/covers/" + Path.GetFileName(localCover);
            if (!string.IsNullOrEmpty(r.Img)) item.CoverRemote = r.Img;
            item.UpdatedAt = JsonHelper.NowMs();
        }

        public async Task<string> DownloadCoverAsync(string id, string url, CancellationToken ct = default(CancellationToken))
        {
            if (string.IsNullOrEmpty(url)) return "";
            string key = string.IsNullOrEmpty(id) ? AppStore.Sha1Short(url, 16) : Regex.Replace(id, @"[^a-zA-Z0-9_-]", "");
            string dest = Path.Combine(_store.CoverDir, key + ".jpg");
            if (File.Exists(dest) && new FileInfo(dest).Length > 2000) return dest;

            try
            {
                using (var req = new HttpRequestMessage(HttpMethod.Get, url))
                {
                    req.Headers.TryAddWithoutValidation("User-Agent", QuarkClient.WEB_UA);
                    if (url.Contains("douban")) req.Headers.TryAddWithoutValidation("Referer", "https://movie.douban.com/");
                    else if (url.Contains("pipi.cn") || url.Contains("meituan")) req.Headers.TryAddWithoutValidation("Referer", "https://m.maoyan.com/");
                    using (var res = await _http.SendAsync(req, ct).ConfigureAwait(false))
                    {
                        if (!res.IsSuccessStatusCode) return "";
                        byte[] bytes = await res.Content.ReadAsByteArrayAsync().ConfigureAwait(false);
                        if (bytes.Length < 1500) return "";
                        Directory.CreateDirectory(_store.CoverDir);
                        File.WriteAllBytes(dest, bytes);
                        return dest;
                    }
                }
            }
            catch
            {
                return "";
            }
        }
    }
}
