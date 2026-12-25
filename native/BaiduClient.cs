using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using System.Web.Script.Serialization;

namespace QuarkBoxNative
{
    public class BaiduAuthException : Exception
    {
        public BaiduAuthException(string message) : base(message) { }
    }

    public class QrBaiduSessionInfo
    {
        public string Sign = "";
        public string Gid = "";
        public string QrImageUrl = "";
        public string QrUrl = "";
        public long ExpiresAt;
    }

    /// <summary>
    /// Native Baidu Netdisk (pan.baidu.com) client: QR login, Cookie auth, directory scan,
    /// original direct link (302 resolve) + cloud M3U8 multi-resolution streaming.
    /// </summary>
    public class BaiduClient
    {
        public const string UA_WEB =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
        public const string UA_BAIDU_DOWNLOAD = "netdisk;P2SP;3.0.0.8";
        public const string REFERER_BAIDU = "https://pan.baidu.com/disk/home";
        public const string ORIGIN_BAIDU = "https://pan.baidu.com";

        private const string PAN_API = "https://pan.baidu.com";
        private const string PASSPORT = "https://passport.baidu.com";

        private readonly AppStore _store;
        private readonly HttpClient _http;
        private readonly HttpClient _noRedirectHttp;
        private readonly JavaScriptSerializer _json;
        private readonly object _cacheLock = new object();
        private readonly Dictionary<string, PlayStreamInfo> _streamCache = new Dictionary<string, PlayStreamInfo>();
        private readonly Dictionary<string, Tuple<string, long>> _dlCache = new Dictionary<string, Tuple<string, long>>();

        public string Cookie { get; private set; }

        public BaiduClient(AppStore store)
        {
            _store = store;
            _json = new JavaScriptSerializer { MaxJsonLength = 64 * 1024 * 1024 };
            Cookie = NormalizeCookie(store != null && store.Config != null ? store.Config.CookiesBaidu : "");

            var handler = new HttpClientHandler
            {
                AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate,
                UseCookies = false,
                AllowAutoRedirect = true
            };
            _http = new HttpClient(handler) { Timeout = TimeSpan.FromSeconds(30) };

            var noRedir = new HttpClientHandler
            {
                AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate,
                UseCookies = false,
                AllowAutoRedirect = false
            };
            _noRedirectHttp = new HttpClient(noRedir) { Timeout = TimeSpan.FromSeconds(20) };
        }

        private static string NormalizeCookie(string raw)
        {
            if (string.IsNullOrWhiteSpace(raw)) return "";
            string c = raw.Replace("\r", "").Replace("\n", "").Trim();
            if (c.StartsWith("Cookie:", StringComparison.OrdinalIgnoreCase))
                c = c.Substring(7).Trim();
            if (c.IndexOf('=') < 0) c = "BDUSS=" + c;
            return c;
        }

        private static Dictionary<string, string> ParseCookieMap(string raw)
        {
            var map = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            if (string.IsNullOrWhiteSpace(raw)) return map;
            foreach (var part in raw.Split(';'))
            {
                string p = part.Trim();
                int idx = p.IndexOf('=');
                if (idx <= 0) continue;
                string k = p.Substring(0, idx).Trim();
                string v = p.Substring(idx + 1).Trim();
                if (k.Length > 0) map[k] = v;
            }
            return map;
        }

        private static string StringifyCookieMap(Dictionary<string, string> map)
        {
            var parts = new List<string>();
            foreach (var kv in map) parts.Add(kv.Key + "=" + kv.Value);
            return string.Join("; ", parts.ToArray());
        }

        public bool HasAuth()
        {
            if (string.IsNullOrWhiteSpace(Cookie)) return false;
            var map = ParseCookieMap(Cookie);
            string bduss;
            return map.TryGetValue("BDUSS", out bduss) && !string.IsNullOrEmpty(bduss);
        }

        public void SetCookie(string raw, bool persist = true)
        {
            Cookie = NormalizeCookie(raw);
            lock (_cacheLock)
            {
                _streamCache.Clear();
                _dlCache.Clear();
            }
            if (persist && _store != null && _store.Config != null)
            {
                _store.Config.CookiesBaidu = Cookie;
                _store.SaveConfig();
            }
        }

        public void ClearAuth()
        {
            Cookie = "";
            lock (_cacheLock)
            {
                _streamCache.Clear();
                _dlCache.Clear();
            }
            if (_store != null && _store.Config != null)
            {
                _store.Config.CookiesBaidu = "";
                _store.Config.UserBaidu = null;
                _store.Config.MemberBaidu = null;
                _store.SaveConfig();
            }
        }

        public Dictionary<string, string> PlayerHeaders(VideoVariant v = null)
        {
            var h = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            string ua = (v != null && !string.IsNullOrEmpty(v.UserAgent)) ? v.UserAgent : UA_BAIDU_DOWNLOAD;
            string rf = (v != null && !string.IsNullOrEmpty(v.Referer)) ? v.Referer : REFERER_BAIDU;
            string ck = (v != null && !string.IsNullOrEmpty(v.Cookie)) ? v.Cookie : Cookie;
            h["User-Agent"] = ua;
            h["Referer"] = rf;
            h["Origin"] = ORIGIN_BAIDU;
            h["Cookie"] = ck ?? "";
            return h;
        }

        private void MergeSetCookies(HttpResponseMessage res)
        {
            IEnumerable<string> headers;
            if (!res.Headers.TryGetValues("Set-Cookie", out headers)) return;
            var map = ParseCookieMap(Cookie);
            bool changed = false;
            foreach (var raw in headers)
            {
                string first = raw.Split(';')[0];
                int idx = first.IndexOf('=');
                if (idx <= 0) continue;
                string k = first.Substring(0, idx).Trim();
                string v = first.Substring(idx + 1).Trim();
                if (k.Length == 0 || v.Length == 0 || v == "deleted") continue;
                string old;
                if (!map.TryGetValue(k, out old) || old != v)
                {
                    map[k] = v;
                    changed = true;
                }
            }
            if (changed)
            {
                Cookie = StringifyCookieMap(map);
                if (_store != null && _store.Config != null)
                {
                    _store.Config.CookiesBaidu = Cookie;
                    try { _store.SaveConfig(); } catch { }
                }
            }
        }

        private async Task<Dictionary<string, object>> GetJsonAsync(string url, bool needAuth = true, CancellationToken ct = default(CancellationToken))
        {
            if (needAuth && !HasAuth())
                throw new BaiduAuthException("请先登录百度网盘账号");
            using (var req = new HttpRequestMessage(HttpMethod.Get, url))
            {
                req.Headers.TryAddWithoutValidation("User-Agent", UA_WEB);
                req.Headers.TryAddWithoutValidation("Referer", REFERER_BAIDU);
                req.Headers.TryAddWithoutValidation("Accept", "application/json, text/plain, */*");
                if (!string.IsNullOrEmpty(Cookie))
                    req.Headers.TryAddWithoutValidation("Cookie", Cookie);
                using (var res = await _http.SendAsync(req, ct).ConfigureAwait(false))
                {
                    if (needAuth) MergeSetCookies(res);
                    string txt = await res.Content.ReadAsStringAsync().ConfigureAwait(false);
                    if (string.IsNullOrWhiteSpace(txt))
                        throw new Exception("百度网盘接口返回空响应（HTTP " + (int)res.StatusCode + "）");
                    Dictionary<string, object> dict = null;
                    try { dict = _json.DeserializeObject(txt) as Dictionary<string, object>; } catch { }
                    if (dict == null) throw new Exception("百度网盘接口返回异常格式");
                    return dict;
                }
            }
        }

        /* ==================== QR Code Login ==================== */

        public async Task<QrBaiduSessionInfo> StartQrLoginAsync(CancellationToken ct = default(CancellationToken))
        {
            string gid = Guid.NewGuid().ToString();
            long tt = JsonHelper.NowMs();
            string url = PASSPORT + "/v2/api/getqrcode?lp=pc&qrloginfrom=pc&gid=" + Uri.EscapeDataString(gid) +
                "&apiver=v3&tt=" + tt + "&tpl=netdisk";
            using (var req = new HttpRequestMessage(HttpMethod.Get, url))
            {
                req.Headers.TryAddWithoutValidation("User-Agent", UA_WEB);
                req.Headers.TryAddWithoutValidation("Referer", "https://pan.baidu.com/");
                req.Headers.TryAddWithoutValidation("Origin", "https://pan.baidu.com");
                using (var res = await _http.SendAsync(req, ct).ConfigureAwait(false))
                {
                    string txt = await res.Content.ReadAsStringAsync().ConfigureAwait(false);
                    var json = _json.DeserializeObject(txt) as Dictionary<string, object>;
                    string imgurl = JsonHelper.Str(json, "imgurl");
                    string sign = JsonHelper.Str(json, "sign");
                    if (string.IsNullOrEmpty(imgurl) || string.IsNullOrEmpty(sign))
                        throw new Exception("获取百度网盘二维码失败");
                    if (!imgurl.StartsWith("http://", StringComparison.OrdinalIgnoreCase) &&
                        !imgurl.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
                        imgurl = "https://" + imgurl.TrimStart('/');
                    return new QrBaiduSessionInfo
                    {
                        Sign = sign,
                        Gid = gid,
                        QrImageUrl = imgurl,
                        QrUrl = PASSPORT + "/v2/api/qrcode?sign=" + Uri.EscapeDataString(sign) + "&lp=pc",
                        ExpiresAt = JsonHelper.NowMs() + 4 * 60 * 1000
                    };
                }
            }
        }

        public async Task<byte[]> FetchQrImageBytesAsync(string imgUrl)
        {
            if (string.IsNullOrEmpty(imgUrl)) return null;
            using (var req = new HttpRequestMessage(HttpMethod.Get, imgUrl))
            {
                req.Headers.TryAddWithoutValidation("User-Agent", UA_WEB);
                req.Headers.TryAddWithoutValidation("Referer", "https://pan.baidu.com/");
                using (var res = await _http.SendAsync(req).ConfigureAwait(false))
                {
                    if (!res.IsSuccessStatusCode) return null;
                    return await res.Content.ReadAsByteArrayAsync().ConfigureAwait(false);
                }
            }
        }

        public async Task<string> PollQrLoginAsync(QrBaiduSessionInfo session, CancellationToken ct = default(CancellationToken))
        {
            if (session == null || string.IsNullOrEmpty(session.Sign))
                return "waiting";

            string url = PASSPORT + "/channel/unicast?channel_id=" + Uri.EscapeDataString(session.Sign) +
                "&tpl=netdisk&gid=" + Uri.EscapeDataString(session.Gid ?? "") +
                "&apiver=v3&tt=" + JsonHelper.NowMs() + "&callback=";

            Dictionary<string, object> json = null;
            using (var timeoutCts = new CancellationTokenSource(12000))
            using (var linked = CancellationTokenSource.CreateLinkedTokenSource(ct, timeoutCts.Token))
            {
                try
                {
                    using (var req = new HttpRequestMessage(HttpMethod.Get, url))
                    {
                        req.Headers.TryAddWithoutValidation("User-Agent", UA_WEB);
                        req.Headers.TryAddWithoutValidation("Referer", "https://pan.baidu.com/");
                        using (var res = await _http.SendAsync(req, linked.Token).ConfigureAwait(false))
                        {
                            string txt = await res.Content.ReadAsStringAsync().ConfigureAwait(false);
                            string clean = (txt ?? "").Trim();
                            int lp = clean.IndexOf('(');
                            int rp = clean.LastIndexOf(')');
                            if (lp >= 0 && rp > lp) clean = clean.Substring(lp + 1, rp - lp - 1);
                            try { json = _json.DeserializeObject(clean) as Dictionary<string, object>; } catch { }
                        }
                    }
                }
                catch
                {
                    return "waiting";
                }
            }
            if (json == null) return "waiting";

            object cvObj;
            if (!json.TryGetValue("channel_v", out cvObj) || cvObj == null) return "waiting";
            Dictionary<string, object> cv = cvObj as Dictionary<string, object>;
            if (cv == null)
            {
                string cvText = Convert.ToString(cvObj);
                try { cv = _json.DeserializeObject(Uri.UnescapeDataString(cvText)) as Dictionary<string, object>; } catch { }
                if (cv == null)
                {
                    try { cv = _json.DeserializeObject(cvText) as Dictionary<string, object>; } catch { }
                }
            }
            if (cv == null) return "waiting";

            int status = JsonHelper.Int(cv, "status", 0);
            if (status == 1) return "scanned";
            if (status == 2) return "canceled";
            string v = JsonHelper.Str(cv, "v");
            int pollErrno = JsonHelper.Int(json, "errno", 0);
            if (status == 0 && !string.IsNullOrEmpty(v))
            {
                bool exchanged = false;
                try
                {
                    await ExchangeQrTokenAsync(v, ct).ConfigureAwait(false);
                    exchanged = true;
                    await ValidateAndSaveAsync(ct).ConfigureAwait(false);
                    return "confirmed";
                }
                catch (BaiduAuthException ex)
                {
                    if (_store != null) _store.Log("Baidu QR auth failed: " + ex.Message);
                    if (pollErrno != 0 || !HasAuth()) return "failed";
                    return "waiting";
                }
                catch (Exception ex)
                {
                    if (_store != null) _store.Log("Baidu QR exchange failed: " + ex.Message);
                    if (HasAuth()) return "confirmed";
                    if (exchanged) return "failed";
                    return "waiting";
                }
            }
            return "waiting";
        }

        private async Task ExchangeQrTokenAsync(string v, CancellationToken ct)
        {
            var cc = new CookieContainer();
            var handler = new CookieHandlerHolder(cc);
            using (var http = new HttpClient(handler.Handler) { Timeout = TimeSpan.FromSeconds(25) })
            {
                string url = PASSPORT + "/v3/login/main/qrbdusslogin?bduss=" + Uri.EscapeDataString(v) +
                    "&u=" + Uri.EscapeDataString("https://pan.baidu.com/disk/home") +
                    "&loginVersion=v4&qrcode=1&tpl=netdisk&apiver=v3&tt=" + JsonHelper.NowMs();
                try
                {
                    using (var req = new HttpRequestMessage(HttpMethod.Get, url))
                    {
                        req.Headers.TryAddWithoutValidation("User-Agent", UA_WEB);
                        req.Headers.TryAddWithoutValidation("Referer", "https://pan.baidu.com/");
                        using (var res = await http.SendAsync(req, ct).ConfigureAwait(false))
                        {
                            string body = await res.Content.ReadAsStringAsync().ConfigureAwait(false);
                            string bdussFromBody = ExtractCookieFromBody(body, "BDUSS");
                            if (string.IsNullOrEmpty(bdussFromBody))
                                bdussFromBody = ExtractJsonishValue(body, "bduss");
                            if (!string.IsNullOrEmpty(bdussFromBody))
                            {
                                try
                                {
                                    cc.Add(new Uri("https://pan.baidu.com"), new Cookie("BDUSS", bdussFromBody, "/", ".baidu.com"));
                                }
                                catch { }
                            }
                        }
                    }
                }
                catch (Exception ex)
                {
                    if (_store != null) _store.Log("Baidu qrbdusslogin warn: " + ex.Message);
                }

                // Perform v3 netdisk auth redirect handshake to obtain BDUSS + STOKEN cleanly
                try
                {
                    string authUrl = PASSPORT + "/v3/login/api/auth/?return_type=5&tpl=netdisk&u=" +
                        Uri.EscapeDataString("https://pan.baidu.com/disk/home");
                    using (var req = new HttpRequestMessage(HttpMethod.Get, authUrl))
                    {
                        req.Headers.TryAddWithoutValidation("User-Agent", UA_WEB);
                        req.Headers.TryAddWithoutValidation("Referer", "https://passport.baidu.com/");
                        using (var res = await http.SendAsync(req, ct).ConfigureAwait(false))
                        {
                            await res.Content.ReadAsStringAsync().ConfigureAwait(false);
                        }
                    }
                }
                catch (Exception ex)
                {
                    if (_store != null) _store.Log("Baidu v3 auth warn: " + ex.Message);
                }

                // Fallback: hit pan home to collect STOKEN if not yet populated
                try
                {
                    var preMap = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
                    CollectCookies(cc, new Uri("https://pan.baidu.com/"), preMap);
                    if (!preMap.ContainsKey("STOKEN"))
                    {
                        using (var req = new HttpRequestMessage(HttpMethod.Get, PAN_API + "/disk/home"))
                        {
                            req.Headers.TryAddWithoutValidation("User-Agent", UA_WEB);
                            req.Headers.TryAddWithoutValidation("Referer", "https://pan.baidu.com/");
                            using (var res = await http.SendAsync(req, ct).ConfigureAwait(false))
                            {
                                await res.Content.ReadAsStringAsync().ConfigureAwait(false);
                            }
                        }
                    }
                }
                catch (Exception ex)
                {
                    if (_store != null) _store.Log("Baidu pan home cookie warn: " + ex.Message);
                }

                var map = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
                CollectCookies(cc, new Uri("https://passport.baidu.com/"), map);
                CollectCookies(cc, new Uri("https://pan.baidu.com/"), map);
                CollectCookies(cc, new Uri("https://baidu.com/"), map);
                string cookieStr = StringifyCookieMap(map);
                if (cookieStr.IndexOf("BDUSS=", StringComparison.OrdinalIgnoreCase) < 0)
                    throw new BaiduAuthException("未获取到百度网盘登录凭据 (BDUSS)");
                SetCookie(cookieStr, true);
            }
        }

        private static void CollectCookies(CookieContainer cc, Uri uri, Dictionary<string, string> map)
        {
            try
            {
                var cookies = cc.GetCookies(uri);
                if (cookies == null) return;
                foreach (Cookie c in cookies)
                {
                    if (c == null || string.IsNullOrEmpty(c.Name)) continue;
                    if (!string.IsNullOrEmpty(c.Value)) map[c.Name] = c.Value;
                }
            }
            catch { }
        }

        private static string ExtractJsonishValue(string body, string key)
        {
            if (string.IsNullOrEmpty(body) || string.IsNullOrEmpty(key)) return "";
            var m = System.Text.RegularExpressions.Regex.Match(
                body,
                "[\"']?" + System.Text.RegularExpressions.Regex.Escape(key) + "[\"']?\\s*[:=]\\s*[\"']([^\"'\\s;&\\\\]+)[\"']",
                System.Text.RegularExpressions.RegexOptions.IgnoreCase);
            return m.Success ? m.Groups[1].Value.Trim() : "";
        }

        private static string ExtractCookieFromBody(string body, string name)
        {
            if (string.IsNullOrEmpty(body)) return "";
            int idx = body.IndexOf(name + "=", StringComparison.OrdinalIgnoreCase);
            if (idx < 0) return "";
            string rest = body.Substring(idx + name.Length + 1);
            int end = rest.IndexOfAny(new[] { ';', '&', '"', '\'', '\\', ' ', '\r', '\n' });
            if (end >= 0) rest = rest.Substring(0, end);
            return rest.Trim();
        }

        private sealed class CookieHandlerHolder
        {
            public readonly HttpClientHandler Handler;
            public CookieHandlerHolder(CookieContainer cc)
            {
                Handler = new HttpClientHandler
                {
                    CookieContainer = cc,
                    UseCookies = true,
                    AllowAutoRedirect = true,
                    AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate
                };
            }
        }

        /* ==================== Account & Quota ==================== */

        public async Task<Tuple<QuarkUser, QuarkMember>> ValidateAndSaveAsync(CancellationToken ct = default(CancellationToken))
        {
            if (!HasAuth()) throw new BaiduAuthException("请先登录百度网盘账号");
            string nick = "";
            string avatar = "";
            int vipType = 0;
            bool ok = false;

            try
            {
                var json = await GetJsonAsync(PAN_API + "/api/loginStatus?clienttype=0&app_id=250528&web=1", true, ct).ConfigureAwait(false);
                int errno = JsonHelper.Int(json, "errno", 0);
                var info = JsonHelper.Dict(json, "loginInfo");
                if (info != null && (errno == 0 || errno == -1))
                {
                    nick = JsonHelper.Str(info, "uname", JsonHelper.Str(info, "username"));
                    avatar = JsonHelper.Str(info, "avatarUrl", JsonHelper.Str(info, "avatar_url"));
                    vipType = JsonHelper.Int(info, "is_vip", 0);
                    if (JsonHelper.Bool(info, "is_svip", false)) vipType = 2;
                    else if (JsonHelper.Bool(info, "is_vip", false)) vipType = 1;
                    ok = !string.IsNullOrEmpty(nick) || json.ContainsKey("loginInfo");
                }
                if (errno == 2 || errno == -6 || errno == 400002)
                    throw new BaiduAuthException("百度网盘登录态已失效，请重新扫码或更新 Cookie");
            }
            catch (BaiduAuthException)
            {
                throw;
            }
            catch (Exception ex)
            {
                if (_store != null) _store.Log("Baidu loginStatus warn: " + ex.Message);
            }

            if (!ok)
            {
                try
                {
                    var nas = await GetJsonAsync(PAN_API + "/rest/2.0/xpan/nas?method=uinfo", true, ct).ConfigureAwait(false);
                    int errno = JsonHelper.Int(nas, "errno", 0);
                    if (errno != 0) throw new BaiduAuthException("百度网盘登录态已失效，请重新扫码或更新 Cookie");
                    nick = JsonHelper.Str(nas, "netdisk_name", JsonHelper.Str(nas, "baidu_name"));
                    avatar = JsonHelper.Str(nas, "avatar_url", JsonHelper.Str(nas, "avatar"));
                    vipType = JsonHelper.Int(nas, "vip_type", 0);
                    ok = true;
                }
                catch (BaiduAuthException)
                {
                    throw;
                }
                catch (Exception ex)
                {
                    throw new BaiduAuthException("百度网盘登录校验失败：" + ex.Message);
                }
            }

            if (!ok) throw new BaiduAuthException("百度网盘登录态无效，请重新登录");

            // Ensure STOKEN is populated (required for /api/filemetas & /api/streaming playback endpoints)
            if (Cookie.IndexOf("STOKEN=", StringComparison.OrdinalIgnoreCase) < 0)
            {
                try
                {
                    string curUrl = PAN_API + "/disk/home";
                    for (int hop = 0; hop < 6; hop++)
                    {
                        using (var req = new HttpRequestMessage(HttpMethod.Get, curUrl))
                        {
                            req.Headers.TryAddWithoutValidation("User-Agent", UA_WEB);
                            req.Headers.TryAddWithoutValidation("Referer", "https://pan.baidu.com/");
                            Uri curUriObj = null;
                            Uri.TryCreate(curUrl, UriKind.Absolute, out curUriObj);
                            if (curUriObj != null && IsBaiduHost(curUriObj) && !string.IsNullOrEmpty(Cookie))
                                req.Headers.TryAddWithoutValidation("Cookie", Cookie);
                            using (var res = await _noRedirectHttp.SendAsync(req, ct).ConfigureAwait(false))
                            {
                                MergeSetCookies(res);
                                int code = (int)res.StatusCode;
                                if (code >= 300 && code < 400 && res.Headers.Location != null)
                                {
                                    Uri nextUri = res.Headers.Location.IsAbsoluteUri
                                        ? res.Headers.Location
                                        : new Uri(new Uri(curUrl), res.Headers.Location);
                                    curUrl = nextUri.ToString();
                                    continue;
                                }
                                await res.Content.ReadAsStringAsync().ConfigureAwait(false);
                                break;
                            }
                        }
                    }
                }
                catch { }
            }

            string memType = vipType == 2 ? "百度 SVIP" : (vipType == 1 ? "百度 VIP" : "百度普通用户");
            var user = new QuarkUser
            {
                Nickname = string.IsNullOrEmpty(nick) ? "百度用户" : nick,
                Avatar = avatar,
                MemberType = memType
            };
            var member = new QuarkMember { MemberType = memType };
            try
            {
                var q = await GetJsonAsync(PAN_API + "/api/quota?checkfree=1&checkexpire=1", true, ct).ConfigureAwait(false);
                member.TotalCapacity = JsonHelper.Long(q, "total", 0);
                member.UseCapacity = JsonHelper.Long(q, "used", JsonHelper.Long(q, "use", 0));
            }
            catch { }

            if (_store != null && _store.Config != null)
            {
                _store.Config.UserBaidu = user;
                _store.Config.MemberBaidu = member;
                _store.Config.CookiesBaidu = Cookie;
                _store.SaveConfig();
            }
            return Tuple.Create(user, member);
        }

        /* ==================== Directory Listing ==================== */

        public async Task<List<QuarkFileEntry>> ListDirAsync(string dirPath = "/", CancellationToken ct = default(CancellationToken))
        {
            var outList = new List<QuarkFileEntry>();
            string dir = dirPath ?? "/";
            if (dir == "0" || dir.Trim().Length == 0) dir = "/";
            if (!dir.StartsWith("/", StringComparison.Ordinal)) dir = "/" + dir;
            if (dir.Length > 1 && dir.EndsWith("/", StringComparison.Ordinal)) dir = dir.TrimEnd('/');
            if (dir.Length == 0) dir = "/";

            int start = 0;
            const int limit = 1000;
            for (int page = 0; page < 50; page++)
            {
                ct.ThrowIfCancellationRequested();
                string url = PAN_API + "/api/list?dir=" + Uri.EscapeDataString(dir) +
                    "&order=name&desc=0&start=" + start + "&limit=" + limit +
                    "&web=1&folder=0&showempty=1";
                var dict = await GetJsonAsync(url, true, ct).ConfigureAwait(false);
                int errno = JsonHelper.Int(dict, "errno", 0);
                if (errno == 2 || errno == -6 || errno == 400002)
                    throw new BaiduAuthException("百度网盘登录状态已失效，请重新登录");
                if (errno != 0)
                    throw new Exception("读取百度网盘目录失败 (errno=" + errno + ")");

                var list = JsonHelper.List(dict, "list");
                foreach (var obj in list)
                {
                    var f = obj as Dictionary<string, object>;
                    if (f == null) continue;
                    string path = JsonHelper.Str(f, "path");
                    string name = JsonHelper.Str(f, "server_filename", JsonHelper.Str(f, "filename"));
                    if (string.IsNullOrEmpty(name)) continue;
                    bool isDir = JsonHelper.Int(f, "isdir", 0) != 0;
                    long fsId = JsonHelper.Long(f, "fs_id", 0);
                    outList.Add(new QuarkFileEntry
                    {
                        Provider = "baidu",
                        Fid = isDir ? path : fsId.ToString(),
                        PickCode = path,
                        Name = name,
                        Size = JsonHelper.Long(f, "size", 0),
                        IsDir = isDir,
                        Category = JsonHelper.Int(f, "category", 0),
                        UpdatedAt = JsonHelper.Long(f, "server_mtime", 0) * 1000,
                        Path = path
                    });
                }
                start += list.Count;
                if (list.Count == 0 || list.Count < limit) break;
            }
            return outList;
        }

        /* ==================== Direct Link + Multi-Res Stream ==================== */

        private static string NormalizeBaiduPath(string rawPath)
        {
            if (string.IsNullOrWhiteSpace(rawPath)) return "";
            string p = rawPath.Trim();
            if (!p.StartsWith("/", StringComparison.Ordinal)) return "";
            return p;
        }

        public static List<string> ExtractLocateDownloadUrls(Dictionary<string, object> dict)
        {
            var urls = new List<string>();
            if (dict == null) return urls;
            var arr = JsonHelper.List(dict, "urls");
            foreach (var o in arr)
            {
                var d = o as Dictionary<string, object>;
                if (d == null) continue;
                string u = JsonHelper.Str(d, "url");
                if (string.IsNullOrEmpty(u)) continue;
                if (u.StartsWith("http://", StringComparison.OrdinalIgnoreCase) ||
                    u.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
                    urls.Add(u);
            }
            return urls;
        }

        private async Task<string> GetDlinkAsync(string fid, string filePath = "", bool force = false, CancellationToken ct = default(CancellationToken))
        {
            if (string.IsNullOrEmpty(fid) && string.IsNullOrEmpty(filePath))
                throw new Exception("缺少百度网盘文件标识 (fs_id / path)");
            string cacheKey = !string.IsNullOrEmpty(fid) ? fid : filePath;
            lock (_cacheLock)
            {
                Tuple<string, long> cached;
                if (!force && _dlCache.TryGetValue(cacheKey, out cached) && cached.Item2 > JsonHelper.NowMs())
                    return cached.Item1;
            }
            if (!HasAuth()) throw new BaiduAuthException("请先登录百度网盘账号");

            string normPath = NormalizeBaiduPath(filePath);
            string dlink = "";

            // 1. Try filemetas by fsids
            if (!string.IsNullOrEmpty(fid))
            {
                try
                {
                    string url = PAN_API + "/api/filemetas?dlink=1&web=1&app_id=250528&clienttype=0&fsids=[" + Uri.EscapeDataString(fid) + "]";
                    var dict = await GetJsonAsync(url, true, ct).ConfigureAwait(false);
                    dlink = ExtractDlink(dict);
                }
                catch (BaiduAuthException) { throw; }
                catch (Exception ex)
                {
                    if (_store != null) _store.Log("Baidu filemetas(fsids) warn: " + ex.Message);
                }
            }

            // 2. Try filemetas by target path
            if (string.IsNullOrEmpty(dlink) && !string.IsNullOrEmpty(normPath))
            {
                try
                {
                    string targetJson = _json.Serialize(new[] { normPath });
                    string urlT = PAN_API + "/api/filemetas?dlink=1&web=1&app_id=250528&clienttype=0&target=" + Uri.EscapeDataString(targetJson);
                    var dictT = await GetJsonAsync(urlT, true, ct).ConfigureAwait(false);
                    dlink = ExtractDlink(dictT);
                }
                catch (BaiduAuthException) { throw; }
                catch (Exception ex)
                {
                    if (_store != null) _store.Log("Baidu filemetas(target) warn: " + ex.Message);
                }
            }

            // 3. Fallback xpan multimedia filemetas
            if (string.IsNullOrEmpty(dlink) && !string.IsNullOrEmpty(fid))
            {
                try
                {
                    string url2 = PAN_API + "/rest/2.0/xpan/multimedia?method=filemetas&dlink=1&fsids=[" + Uri.EscapeDataString(fid) + "]";
                    var dict2 = await GetJsonAsync(url2, true, ct).ConfigureAwait(false);
                    dlink = ExtractDlink(dict2);
                }
                catch (BaiduAuthException) { throw; }
                catch (Exception ex)
                {
                    if (_store != null) _store.Log("Baidu xpan filemetas warn: " + ex.Message);
                }
            }

            if (string.IsNullOrEmpty(dlink)) throw new Exception("无法获取百度网盘文件下载地址");
            lock (_cacheLock)
            {
                _dlCache[cacheKey] = Tuple.Create(dlink, JsonHelper.NowMs() + 5 * 60 * 1000);
            }
            return dlink;
        }

        private async Task<string> ResolveOriginalDirectUrlAsync(string fid, string filePath, bool force, CancellationToken ct)
        {
            string normPath = NormalizeBaiduPath(filePath);
            string cacheKey = "direct:" + (!string.IsNullOrEmpty(fid) ? fid : normPath);
            lock (_cacheLock)
            {
                Tuple<string, long> cached;
                if (!force && _dlCache.TryGetValue(cacheKey, out cached) && cached.Item2 > JsonHelper.NowMs())
                    return cached.Item1;
            }

            var errs = new List<string>();

            // Tier 1: PCS locatedownload v4 (most reliable with BDUSS + netdisk;P2SP UA!)
            if (!string.IsNullOrEmpty(normPath))
            {
                try
                {
                    string locUrl = "https://d.pcs.baidu.com/rest/2.0/pcs/file?method=locatedownload&app_id=250528&ver=4.0&path=" +
                        Uri.EscapeDataString(normPath) + "&dtype=1&esl=1&ehps=0&check_blue=1&clienttype=17";
                    using (var req = new HttpRequestMessage(HttpMethod.Get, locUrl))
                    {
                        req.Headers.TryAddWithoutValidation("User-Agent", UA_BAIDU_DOWNLOAD);
                        req.Headers.TryAddWithoutValidation("Referer", REFERER_BAIDU);
                        if (!string.IsNullOrEmpty(Cookie)) req.Headers.TryAddWithoutValidation("Cookie", Cookie);
                        using (var res = await _http.SendAsync(req, ct).ConfigureAwait(false))
                        {
                            MergeSetCookies(res);
                            string txt = await res.Content.ReadAsStringAsync().ConfigureAwait(false);
                            var dict = _json.DeserializeObject(txt) as Dictionary<string, object>;
                            var candUrls = ExtractLocateDownloadUrls(dict);
                            foreach (var cand in candUrls)
                            {
                                string probed = await ProbeDirectUrlAsync(cand, ct).ConfigureAwait(false);
                                if (!string.IsNullOrEmpty(probed))
                                {
                                    lock (_cacheLock) { _dlCache[cacheKey] = Tuple.Create(probed, JsonHelper.NowMs() + 5 * 60 * 1000); }
                                    return probed;
                                }
                            }
                            if (dict != null && dict.ContainsKey("error_code"))
                                errs.Add("locatedownload=" + JsonHelper.Str(dict, "error_code") + ":" + JsonHelper.Str(dict, "error_msg"));
                        }
                    }
                }
                catch (Exception ex)
                {
                    errs.Add("locatedownload=" + ex.Message);
                    if (_store != null) _store.Log("Baidu locatedownload warn: " + ex.Message);
                }

                // Tier 2: Direct PCS method=download 302 resolve
                try
                {
                    string pcsUrl = "https://d.pcs.baidu.com/rest/2.0/pcs/file?method=download&app_id=250528&path=" +
                        Uri.EscapeDataString(normPath);
                    string resolved = await ProbeDirectUrlAsync(pcsUrl, ct).ConfigureAwait(false);
                    if (!string.IsNullOrEmpty(resolved))
                    {
                        lock (_cacheLock) { _dlCache[cacheKey] = Tuple.Create(resolved, JsonHelper.NowMs() + 5 * 60 * 1000); }
                        return resolved;
                    }
                    errs.Add("pcs_download=empty");
                }
                catch (Exception ex)
                {
                    errs.Add("pcs_download=" + ex.Message);
                    if (_store != null) _store.Log("Baidu pcs download warn: " + ex.Message);
                }
            }

            // Tier 3: Web /api/filemetas dlink + 6-hop redirect probe
            try
            {
                string dlink = await GetDlinkAsync(fid, normPath, force, ct).ConfigureAwait(false);
                string resolved = await ProbeDirectUrlAsync(dlink, ct).ConfigureAwait(false);
                if (!string.IsNullOrEmpty(resolved))
                {
                    lock (_cacheLock) { _dlCache[cacheKey] = Tuple.Create(resolved, JsonHelper.NowMs() + 5 * 60 * 1000); }
                    return resolved;
                }
                errs.Add("filemetas_probe=empty");
            }
            catch (BaiduAuthException) { throw; }
            catch (Exception ex)
            {
                errs.Add("filemetas=" + ex.Message);
                if (_store != null) _store.Log("Baidu filemetas direct warn: " + ex.Message);
            }

            if (_store != null && errs.Count > 0)
                _store.Log("Baidu ResolveOriginalDirectUrl failed: " + string.Join("; ", errs.ToArray()));
            return "";
        }

        private async Task<string> ProbeDirectUrlAsync(string startUrl, CancellationToken ct)
        {
            if (string.IsNullOrEmpty(startUrl)) return "";
            string cur = startUrl;
            for (int hop = 0; hop < 6; hop++)
            {
                using (var req = new HttpRequestMessage(HttpMethod.Get, cur))
                {
                    req.Headers.TryAddWithoutValidation("User-Agent", UA_BAIDU_DOWNLOAD);
                    req.Headers.TryAddWithoutValidation("Referer", REFERER_BAIDU);
                    Uri curUri;
                    if (!string.IsNullOrEmpty(Cookie) &&
                        Uri.TryCreate(cur, UriKind.Absolute, out curUri) &&
                        IsBaiduHost(curUri))
                    {
                        req.Headers.TryAddWithoutValidation("Cookie", Cookie);
                    }
                    req.Headers.TryAddWithoutValidation("Range", "bytes=0-0");
                    using (var res = await _noRedirectHttp.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false))
                    {
                        int code = (int)res.StatusCode;
                        if (code >= 300 && code < 400 && res.Headers.Location != null)
                        {
                            Uri loc = res.Headers.Location;
                            cur = loc.IsAbsoluteUri ? loc.ToString() : new Uri(new Uri(cur), loc).ToString();
                            continue;
                        }
                        if (code >= 200 && code < 300)
                        {
                            string ctype = res.Content.Headers.ContentType != null ? (res.Content.Headers.ContentType.MediaType ?? "") : "";
                            if (ctype.IndexOf("text/html", StringComparison.OrdinalIgnoreCase) >= 0 ||
                                ctype.IndexOf("application/json", StringComparison.OrdinalIgnoreCase) >= 0)
                                return "";
                            return cur;
                        }
                        return "";
                    }
                }
            }
            return "";
        }

        public static string ExtractM3u8UrlFromResponse(string body, string requestUrl)
        {
            if (string.IsNullOrWhiteSpace(body)) return "";
            if (body.IndexOf("#EXTM3U", StringComparison.OrdinalIgnoreCase) >= 0)
                return requestUrl;
            return "";
        }

        private async Task<string> ResolveStreamingM3u8UrlAsync(string normPath, string streamType, CancellationToken ct)
        {
            if (string.IsNullOrEmpty(normPath)) return "";
            string baseUrl = PAN_API + "/api/streaming?path=" + Uri.EscapeDataString(normPath) +
                "&type=" + Uri.EscapeDataString(streamType) +
                "&app_id=250528&clienttype=0&channel=chunlei&web=1&isplayer=1&check_blue=1&vip=2";
            for (int attempt = 0; attempt < 2; attempt++)
            {
                string reqUrl = baseUrl;
                using (var req = new HttpRequestMessage(HttpMethod.Get, reqUrl))
                {
                    req.Headers.TryAddWithoutValidation("User-Agent", UA_WEB);
                    req.Headers.TryAddWithoutValidation("Referer", REFERER_BAIDU);
                    if (!string.IsNullOrEmpty(Cookie)) req.Headers.TryAddWithoutValidation("Cookie", Cookie);
                    using (var res = await _http.SendAsync(req, ct).ConfigureAwait(false))
                    {
                        MergeSetCookies(res);
                        string body = await res.Content.ReadAsStringAsync().ConfigureAwait(false);
                        string directM3u8 = ExtractM3u8UrlFromResponse(body, reqUrl);
                        if (!string.IsNullOrEmpty(directM3u8)) return directM3u8;

                        Dictionary<string, object> dict = null;
                        try { dict = _json.DeserializeObject(body) as Dictionary<string, object>; } catch { }
                        if (dict == null) return "";
                        int errno = JsonHelper.Int(dict, "errno", 0);
                        if (errno == -6 || errno == 6 || errno == 400002)
                            throw new BaiduAuthException("百度网盘登录态已失效，请重新扫码或更新 Cookie");

                        string explicitUrl = JsonHelper.Str(dict, "m3u8_url", JsonHelper.Str(dict, "m3u8_link"));
                        if (string.IsNullOrEmpty(explicitUrl))
                        {
                            var data = JsonHelper.Dict(dict, "data");
                            explicitUrl = JsonHelper.Str(data, "m3u8_url", JsonHelper.Str(data, "m3u8_link"));
                        }
                        if (!string.IsNullOrEmpty(explicitUrl)) return explicitUrl;

                        string adToken = JsonHelper.Str(dict, "adToken");
                        if (attempt == 0 && !string.IsNullOrEmpty(adToken))
                        {
                            baseUrl = baseUrl + "&adToken=" + Uri.EscapeDataString(adToken);
                            continue;
                        }
                        return "";
                    }
                }
            }
            return "";
        }

        public static string ExtractDlink(Dictionary<string, object> dict)
        {
            if (dict == null) return "";
            int errno = JsonHelper.Int(dict, "errno", 0);
            if (errno == 2 || errno == -6 || errno == 400002)
                throw new BaiduAuthException("百度网盘登录状态已失效，请重新登录");
            string direct = JsonHelper.Str(dict, "dlink");
            if (!string.IsNullOrEmpty(direct)) return direct;
            var info = JsonHelper.List(dict, "info");
            foreach (var o in info)
            {
                var d = o as Dictionary<string, object>;
                if (d == null) continue;
                string u = JsonHelper.Str(d, "dlink");
                if (!string.IsNullOrEmpty(u)) return u;
            }
            var list = JsonHelper.List(dict, "list");
            foreach (var o in list)
            {
                var d = o as Dictionary<string, object>;
                if (d == null) continue;
                string u = JsonHelper.Str(d, "dlink");
                if (!string.IsNullOrEmpty(u)) return u;
            }
            return "";
        }

        private async Task<string> ResolveDirectUrlAsync(string dlink, CancellationToken ct)
        {
            if (string.IsNullOrEmpty(dlink)) return "";
            try
            {
                using (var req = new HttpRequestMessage(HttpMethod.Get, dlink))
                {
                    req.Headers.TryAddWithoutValidation("User-Agent", UA_BAIDU_DOWNLOAD);
                    req.Headers.TryAddWithoutValidation("Referer", REFERER_BAIDU);
                    if (!string.IsNullOrEmpty(Cookie))
                        req.Headers.TryAddWithoutValidation("Cookie", Cookie);
                    req.Headers.TryAddWithoutValidation("Range", "bytes=0-0");
                    using (var res = await _noRedirectHttp.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false))
                    {
                        int code = (int)res.StatusCode;
                        if (code < 200 || code >= 400) return "";
                        if (code >= 300 && code < 400 && res.Headers.Location != null)
                        {
                            Uri loc = res.Headers.Location;
                            string abs = loc.IsAbsoluteUri ? loc.ToString() : new Uri(new Uri(dlink), loc).ToString();
                            return abs;
                        }
                        return dlink;
                    }
                }
            }
            catch (Exception ex)
            {
                if (_store != null) _store.Log("Baidu dlink resolve warn: " + ex.Message);
                return dlink;
            }
        }

        public async Task<PlayStreamInfo> GetPlayStreamAsync(
            string fid,
            string filePath,
            string prefer = "auto",
            bool forceRefresh = false,
            CancellationToken ct = default(CancellationToken))
        {
            string normPath = NormalizeBaiduPath(filePath);
            string key = "baidu:" + fid + ":" + normPath + ":" + (prefer ?? "auto");
            lock (_cacheLock)
            {
                PlayStreamInfo cached;
                if (!forceRefresh && _streamCache.TryGetValue(key, out cached) && cached.ExpiresAt > JsonHelper.NowMs())
                    return cached;
            }

            var variants = new List<VideoVariant>();

            // 1. Original direct link ("原画") via 3-tier resolver (locatedownload -> pcs download -> filemetas)
            try
            {
                string direct = await ResolveOriginalDirectUrlAsync(fid, normPath, forceRefresh, ct).ConfigureAwait(false);
                if (!string.IsNullOrEmpty(direct))
                {
                    variants.Add(new VideoVariant
                    {
                        Resolution = "original",
                        Url = direct,
                        IsOriginal = true,
                        Format = "direct",
                        UserAgent = UA_BAIDU_DOWNLOAD,
                        Cookie = Cookie,
                        Referer = REFERER_BAIDU
                    });
                }
            }
            catch (BaiduAuthException) { throw; }
            catch (Exception ex)
            {
                if (_store != null) _store.Log("Baidu original link warn: " + ex.Message);
            }

            // 2. Cloud HLS M3U8 transcode variants via /api/streaming (supports raw #EXTM3U + adToken!)
            if (!string.IsNullOrEmpty(normPath))
            {
                string[][] types = new string[][]
                {
                    new[] { "M3U8_AUTO_1080", "super" },
                    new[] { "M3U8_AUTO_720", "high" },
                    new[] { "M3U8_AUTO_480", "normal" },
                    new[] { "M3U8_FLV_264_480", "low" }
                };
                foreach (var pair in types)
                {
                    try
                    {
                        string m3u8 = await ResolveStreamingM3u8UrlAsync(normPath, pair[0], ct).ConfigureAwait(false);
                        if (string.IsNullOrEmpty(m3u8)) continue;
                        variants.Add(new VideoVariant
                        {
                            Resolution = pair[1],
                            Url = m3u8,
                            Format = "m3u8",
                            UserAgent = UA_WEB,
                            Cookie = Cookie,
                            Referer = REFERER_BAIDU
                        });
                    }
                    catch (BaiduAuthException) { throw; }
                    catch (Exception ex)
                    {
                        if (_store != null) _store.Log("Baidu streaming(" + pair[0] + ") warn: " + ex.Message);
                    }
                }
            }

            if (variants.Count == 0)
                throw new Exception("无法获取百度网盘视频播放地址（请确认登录态包含有效 BDUSS/STOKEN 或在设置中重新扫码登录）");

            VideoVariant picked = null;
            if (string.IsNullOrEmpty(prefer) || prefer == "auto")
            {
                if (_store == null || _store.Config == null || _store.Config.PreferOriginalStream)
                    picked = variants.Find(delegate(VideoVariant x) { return x.Resolution == "original"; });
                if (picked == null)
                    picked = variants.Find(delegate(VideoVariant x) { return x.Resolution == "super"; })
                          ?? variants.Find(delegate(VideoVariant x) { return x.Resolution == "high"; })
                          ?? variants.Find(delegate(VideoVariant x) { return x.Resolution == "original"; })
                          ?? variants[0];
            }
            else
            {
                bool wantOriginal = string.Equals(prefer, "raw", StringComparison.OrdinalIgnoreCase)
                    || string.Equals(prefer, "original", StringComparison.OrdinalIgnoreCase);
                picked = variants.Find(delegate(VideoVariant x)
                {
                    if (wantOriginal)
                        return x.IsOriginal
                            || string.Equals(x.Resolution, "original", StringComparison.OrdinalIgnoreCase)
                            || string.Equals(x.Resolution, "raw", StringComparison.OrdinalIgnoreCase);
                    return string.Equals(x.Resolution, prefer, StringComparison.OrdinalIgnoreCase);
                }) ?? variants[0];
            }

            var result = new PlayStreamInfo
            {
                Fid = fid,
                Selected = picked,
                All = variants,
                DefaultResolution = picked.Resolution,
                ExpiresAt = JsonHelper.NowMs() + 5 * 60 * 1000
            };
            lock (_cacheLock) { _streamCache[key] = result; }
            return result;
        }

        public async Task<string> DownloadSubtitleToLocalAsync(SubtitleTrack track, CancellationToken ct = default(CancellationToken))
        {
            if (track == null || string.IsNullOrEmpty(track.Fid)) return null;
            string cacheKey = "baidu_" + track.Fid;
            string cached = _store.GetCachedSubtitlePath(cacheKey, track.Name);
            if (!string.IsNullOrEmpty(cached))
            {
                track.LocalPath = cached;
                return cached;
            }
            string bdSubPath = !string.IsNullOrEmpty(track.PickCode) && track.PickCode.StartsWith("/") ? track.PickCode : track.Path;
            string curUrl = await ResolveOriginalDirectUrlAsync(track.Fid, bdSubPath, false, ct).ConfigureAwait(false);
            if (string.IsNullOrEmpty(curUrl))
                curUrl = await GetDlinkAsync(track.Fid, bdSubPath, false, ct).ConfigureAwait(false);
            for (int hop = 0; hop <= 5; hop++)
            {
                using (var req = new HttpRequestMessage(HttpMethod.Get, curUrl))
                {
                    req.Headers.TryAddWithoutValidation("User-Agent", UA_BAIDU_DOWNLOAD);
                    req.Headers.TryAddWithoutValidation("Referer", REFERER_BAIDU);
                    Uri curUri;
                    if (!string.IsNullOrEmpty(Cookie) &&
                        Uri.TryCreate(curUrl, UriKind.Absolute, out curUri) &&
                        IsBaiduHost(curUri))
                    {
                        req.Headers.TryAddWithoutValidation("Cookie", Cookie);
                    }
                    using (var res = await _noRedirectHttp.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false))
                    {
                        int code = (int)res.StatusCode;
                        if (code >= 300 && code < 400 && res.Headers.Location != null && hop < 5)
                        {
                            Uri loc = res.Headers.Location;
                            curUrl = loc.IsAbsoluteUri ? loc.ToString() : new Uri(new Uri(curUrl), loc).ToString();
                            continue;
                        }
                        if (code < 200 || code >= 300)
                        {
                            if (_store != null) _store.Log("Baidu subtitle download failed: HTTP " + code + " for " + track.Name);
                            throw new Exception("百度网盘字幕下载失败（HTTP " + code + "）");
                        }
                        byte[] bytes = await res.Content.ReadAsByteArrayAsync().ConfigureAwait(false);
                        string saved = _store.SaveSubtitleUtf8(cacheKey, track.Name, bytes);
                        track.LocalPath = saved;
                        return saved;
                    }
                }
            }
            throw new Exception("百度网盘字幕下载失败（重定向次数过多）");
        }

        private static bool IsBaiduHost(Uri uri)
        {
            if (uri == null) return false;
            string host = (uri.Host ?? "").ToLowerInvariant();
            return host == "baidu.com" || host.EndsWith(".baidu.com", StringComparison.OrdinalIgnoreCase) ||
                host == "baidupcs.com" || host.EndsWith(".baidupcs.com", StringComparison.OrdinalIgnoreCase);
        }
    }
}
