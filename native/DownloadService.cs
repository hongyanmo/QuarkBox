using System;
using System.Collections.Generic;
using System.IO;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace QuarkBoxNative
{
    /// <summary>
    /// Downloads original-quality cloud files to a user-chosen local path.
    /// Streams through LocalStreamProxy so cookies, referers and expiring direct links
    /// are handled by the already-tested proxy layer; uses HTTP Range blocks with a
    /// completion bitmap for resumable, cancellable multi-connection downloads.
    /// </summary>
    public static class DownloadService
    {
        private const int BLOCK_SIZE = 4 * 1024 * 1024;   // 4 MiB per Range request
        private const int MAX_PARALLEL = 6;               // concurrent Range workers
        private const int BLOCK_RETRIES = 3;
        private const long MIN_FREE_MARGIN = 32L * 1024 * 1024;
        private static readonly object ReportLock = new object();
        private static DateTime _lastReport = DateTime.MinValue;

        public class DownloadProgress
        {
            public long Downloaded;
            public long Total;
            public int CompletedBlocks;
            public int TotalBlocks;
            public string Stage = "";
        }

        public class DownloadSource
        {
            public string ProxyUrl = "";
            public string Ext = "mkv";
            public long ExpectedSize;
            public string ModeLabel = "原画直链";
        }

        private static HttpClient CreateClient()
        {
            var handler = new HttpClientHandler
            {
                AllowAutoRedirect = true,
                UseProxy = false, // proxy endpoint is always 127.0.0.1
                UseCookies = false
            };
            var client = new HttpClient(handler);
            client.Timeout = Timeout.InfiniteTimeSpan;
            return client;
        }

        public static string MakeSafeFileName(string name, string ext)
        {
            string cleaned = Regex.Replace(name ?? "", @"[\\/:*?""<>|\x00-\x1F]", "_").Trim(' ', '.');
            if (string.IsNullOrWhiteSpace(cleaned)) cleaned = "QuarkBox_Download";
            if (cleaned.Length > 120) cleaned = cleaned.Substring(0, 120);
            string e = string.IsNullOrWhiteSpace(ext) ? "mkv" : ext.Trim().TrimStart('.').ToLowerInvariant();
            if (!Regex.IsMatch(e, @"^[a-z0-9]{1,6}$")) e = "mkv";
            return cleaned + "." + e;
        }

        private static bool IsRawVariant(VideoVariant v)
        {
            if (v == null) return false;
            string r = (v.Resolution ?? "").ToLowerInvariant();
            string fmt = (v.Format ?? "").ToLowerInvariant();
            return r == "raw" || r == "original" || fmt == "direct";
        }

        /// <summary>
        /// Resolves an original-quality stream and registers it with LocalStreamProxy.
        /// Caller must call LocalStreamProxy.Instance.UnregisterStream(source.ProxyUrl) when done.
        /// </summary>
        public static async Task<DownloadSource> PrepareAsync(
            AppStore store,
            QuarkClient quark,
            Netdisk115Client net115,
            BaiduClient baidu,
            MediaItem item,
            MediaFile file,
            CancellationToken ct = default(CancellationToken))
        {
            if (item == null || file == null) throw new Exception("未选择可下载的文件");

            if (store != null) LocalStreamProxy.Instance.Logger = store.Log;

            bool is115 = string.Equals(file.Provider, "115", StringComparison.OrdinalIgnoreCase);
            bool isBaidu = string.Equals(file.Provider, "baidu", StringComparison.OrdinalIgnoreCase);
            string ext = string.IsNullOrWhiteSpace(file.Ext) ? "mkv" : file.Ext.Trim().TrimStart('.').ToLowerInvariant();
            if (ext.Length > 6 || !Regex.IsMatch(ext, @"^[a-z0-9]{1,6}$")) ext = "mkv";

            string rawUrl = "";
            string cookie = "";
            string ua = "";
            string referer = "";
            string origin = "";
            Func<CancellationToken, Task<string>> refreshUrl = null;
            string lastErr = "";

            if (isBaidu && baidu != null)
            {
                string bdPath = !string.IsNullOrEmpty(file.Path) ? file.Path : file.PickCode;
                try
                {
                    var info = await baidu.GetPlayStreamAsync(file.Fid, bdPath, "original", true, ct).ConfigureAwait(false);
                    VideoVariant rawVar = (info != null && info.All != null) ? info.All.Find(IsRawVariant) : null;
                    if (rawVar != null && !string.IsNullOrEmpty(rawVar.Url))
                    {
                        rawUrl = rawVar.Url;
                        cookie = !string.IsNullOrEmpty(rawVar.Cookie) ? rawVar.Cookie : baidu.Cookie;
                        ua = !string.IsNullOrEmpty(rawVar.UserAgent) ? rawVar.UserAgent : BaiduClient.UA_BAIDU_DOWNLOAD;
                        referer = !string.IsNullOrEmpty(rawVar.Referer) ? rawVar.Referer : BaiduClient.REFERER_BAIDU;
                        origin = BaiduClient.ORIGIN_BAIDU;
                        refreshUrl = async delegate(CancellationToken c)
                        {
                            var r = await baidu.GetPlayStreamAsync(file.Fid, bdPath, "original", true, c).ConfigureAwait(false);
                            if (r == null || r.All == null) return null;
                            var v = r.All.Find(IsRawVariant);
                            return v != null ? v.Url : null;
                        };
                    }
                    else lastErr = "百度网盘未返回原画直链";
                }
                catch (Exception ex) { lastErr = ex.Message; }
            }
            else if (is115 && net115 != null)
            {
                string pc115 = !string.IsNullOrEmpty(file.PickCode) ? file.PickCode : file.Fid;
                try
                {
                    var t = await net115.GetDownloadUrlWithCookieAsync(pc115, true, ct).ConfigureAwait(false);
                    if (t != null && !string.IsNullOrEmpty(t.Item1))
                    {
                        rawUrl = t.Item1;
                        cookie = t.Item2 ?? net115.Cookie;
                        ua = Netdisk115Client.UA_115_BROWSER;
                        referer = Netdisk115Client.REFERER_115;
                        origin = Netdisk115Client.ORIGIN_115;
                        refreshUrl = async delegate(CancellationToken c)
                        {
                            var r = await net115.GetDownloadUrlWithCookieAsync(pc115, true, c).ConfigureAwait(false);
                            return r != null ? r.Item1 : null;
                        };
                    }
                    else lastErr = "115 网盘未返回原画直链";
                }
                catch (Exception ex) { lastErr = ex.Message; }
            }
            else if (quark != null)
            {
                try
                {
                    rawUrl = await quark.GetDownloadUrlAsync(file.Fid, true, ct).ConfigureAwait(false);
                    cookie = quark.Cookie;
                    ua = QuarkClient.PC_CLIENT_UA;
                    referer = "https://pan.quark.cn/";
                    origin = "https://pan.quark.cn";
                    refreshUrl = async delegate(CancellationToken c)
                    {
                        return await quark.GetDownloadUrlAsync(file.Fid, true, c).ConfigureAwait(false);
                    };
                    if (string.IsNullOrEmpty(rawUrl)) lastErr = "夸克网盘未返回原画直链";
                }
                catch (Exception ex) { lastErr = ex.Message; }
            }
            else lastErr = "对应网盘未登录";

            if (string.IsNullOrEmpty(rawUrl))
                throw new Exception("无法获取原画下载直链：" + (string.IsNullOrEmpty(lastErr) ? "请检查账号登录状态" : lastErr));

            string proxyUrl = LocalStreamProxy.Instance.RegisterStream(
                rawUrl, cookie, ua, referer, origin, file.Size, ext, refreshUrl);

            Tuple<bool, string> probe;
            try
            {
                probe = await LocalStreamProxy.Instance.ProbeStreamAsync(proxyUrl, ct).ConfigureAwait(false);
            }
            catch
            {
                LocalStreamProxy.Instance.UnregisterStream(proxyUrl);
                throw;
            }
            if (!probe.Item1)
            {
                LocalStreamProxy.Instance.UnregisterStream(proxyUrl);
                throw new Exception("原画直链探测失败：" + probe.Item2);
            }

            return new DownloadSource
            {
                ProxyUrl = proxyUrl,
                Ext = ext,
                ExpectedSize = file.Size > 0 ? file.Size : 0,
                ModeLabel = "原画直链"
            };
        }

        /// <summary>
        /// Downloads the proxy stream to targetPath, resuming from .part + bitmap when possible.
        /// </summary>
        public static async Task DownloadAsync(
            DownloadSource source,
            string targetPath,
            IProgress<DownloadProgress> progress,
            CancellationToken ct)
        {
            if (source == null || string.IsNullOrEmpty(source.ProxyUrl)) throw new Exception("下载源无效");
            if (string.IsNullOrWhiteSpace(targetPath)) throw new Exception("未指定保存路径");

            string dir = Path.GetDirectoryName(targetPath);
            if (string.IsNullOrEmpty(dir)) throw new Exception("保存路径无效");
            Directory.CreateDirectory(dir);

            string partPath = targetPath + ".part";
            string bitmapPath = targetPath + ".part.qbbitmap";

            using (var client = CreateClient())
            {
                // Probe total size and Range capability via a 1-byte GET
                long total = 0;
                bool supportsRange = false;
                using (var req = new HttpRequestMessage(HttpMethod.Get, source.ProxyUrl))
                {
                    req.Headers.Range = new RangeHeaderValue(0, 0);
                    using (var res = await client.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false))
                    {
                        var cr = res.Content.Headers.ContentRange;
                        if (res.StatusCode == System.Net.HttpStatusCode.PartialContent && cr != null && cr.HasLength)
                        {
                            total = cr.Length.Value;
                            supportsRange = true;
                            // Drain only the 1-byte body so the connection closes cleanly
                            try { await res.Content.ReadAsByteArrayAsync().ConfigureAwait(false); } catch { }
                        }
                        else if (res.Content.Headers.ContentLength.HasValue && res.Content.Headers.ContentLength.Value > 0)
                        {
                            total = res.Content.Headers.ContentLength.Value;
                            // Do NOT read a 200 OK body here: it could be the entire file
                        }
                    }
                }
                if (total <= 0) total = source.ExpectedSize;
                if (total <= 0) throw new Exception("无法获取文件大小，下载中止");

                var drive = new DriveInfo(Path.GetPathRoot(Path.GetFullPath(targetPath)));
                if (drive.IsReady && drive.AvailableFreeSpace < total + MIN_FREE_MARGIN)
                    throw new Exception("磁盘剩余空间不足，需要约 " + FormatBytes(total) + "，请更换保存位置");

                if (!supportsRange)
                {
                    await DownloadSequentialAsync(client, source.ProxyUrl, partPath, bitmapPath, targetPath, total, progress, ct).ConfigureAwait(false);
                    return;
                }

                int blockCount = (int)((total + BLOCK_SIZE - 1) / BLOCK_SIZE);
                int bitmapLen = (blockCount + 7) / 8;
                byte[] bitmap = new byte[bitmapLen];
                bool resume = false;

                if (File.Exists(partPath) && File.Exists(bitmapPath))
                {
                    try
                    {
                        byte[] saved = File.ReadAllBytes(bitmapPath);
                        if (saved.Length == bitmapLen && new FileInfo(partPath).Length <= total)
                        {
                            bitmap = saved;
                            resume = true;
                        }
                    }
                    catch { }
                }
                if (!resume)
                {
                    TryDelete(partPath);
                    TryDelete(bitmapPath);
                    bitmap = new byte[bitmapLen];
                }

                int doneBlocks = 0;
                long doneBytes = 0;
                for (int i = 0; i < blockCount; i++)
                {
                    if (IsBlockDone(bitmap, i)) { doneBlocks++; doneBytes += BlockLength(i, total); }
                }

                var fs = new FileStream(partPath, FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.Read, 64 * 1024);
                try
                {
                    int nextBlock = 0;
                    var workers = new Task[Math.Min(MAX_PARALLEL, blockCount)];
                    for (int w = 0; w < workers.Length; w++)
                    {
                        workers[w] = Task.Run(async delegate
                        {
                            while (!ct.IsCancellationRequested)
                            {
                                int idx = Interlocked.Increment(ref nextBlock) - 1;
                                if (idx >= blockCount) return;
                                lock (fs) { if (IsBlockDone(bitmap, idx)) continue; }

                                long start = (long)idx * BLOCK_SIZE;
                                long len = BlockLength(idx, total);
                                long end = start + len - 1;

                                bool ok = false;
                                string lastErr = "";
                                for (int attempt = 0; attempt < BLOCK_RETRIES && !ct.IsCancellationRequested; attempt++)
                                {
                                    long blockGot = 0;
                                    try
                                    {
                                        using (var req = new HttpRequestMessage(HttpMethod.Get, source.ProxyUrl))
                                        {
                                            req.Headers.Range = new RangeHeaderValue(start, end);
                                            using (var res = await client.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false))
                                            {
                                                if (res.StatusCode != System.Net.HttpStatusCode.PartialContent)
                                                {
                                                    lastErr = "HTTP " + (int)res.StatusCode;
                                                    throw new Exception(lastErr);
                                                }
                                                var cr = res.Content.Headers.ContentRange;
                                                if (cr == null || !cr.HasLength || cr.Length.Value != total)
                                                {
                                                    lastErr = "上游文件长度变化";
                                                    throw new Exception(lastErr);
                                                }
                                                using (var net = await res.Content.ReadAsStreamAsync().ConfigureAwait(false))
                                                {
                                                    byte[] buf = new byte[128 * 1024];
                                                    while (blockGot < len)
                                                    {
                                                        int want = (int)Math.Min(buf.Length, len - blockGot);
                                                        int n = await net.ReadAsync(buf, 0, want, ct).ConfigureAwait(false);
                                                        if (n <= 0) break;
                                                        lock (fs)
                                                        {
                                                            fs.Seek(start + blockGot, SeekOrigin.Begin);
                                                            fs.Write(buf, 0, n);
                                                        }
                                                        blockGot += n;
                                                        Report(progress, doneBytes + blockGot, total, doneBlocks, blockCount, "正在下载原画文件…");
                                                    }
                                                    if (blockGot != len) throw new Exception("分片数据不完整 (" + blockGot + "/" + len + ")");
                                                }
                                            }
                                        }
                                        ok = true;
                                        break;
                                    }
                                    catch (OperationCanceledException) { throw; }
                                    catch (Exception ex)
                                    {
                                        lastErr = ex.Message;
                                        if (attempt < BLOCK_RETRIES - 1)
                                            await Task.Delay(300 * (attempt + 1), ct).ConfigureAwait(false);
                                    }
                                }
                                if (!ok)
                                    throw new Exception("分片 " + (idx + 1) + "/" + blockCount + " 下载失败：" + lastErr);

                                lock (fs)
                                {
                                    SetBlockDone(bitmap, idx);
                                    TryWriteBitmap(bitmapPath, bitmap);
                                }
                                Interlocked.Add(ref doneBytes, len);
                                int completed = Interlocked.Increment(ref doneBlocks);
                                Report(progress, doneBytes, total, completed, blockCount, "正在下载原画文件…");
                            }
                        });
                    }
                    await Task.WhenAll(workers).ConfigureAwait(false);
                    ct.ThrowIfCancellationRequested();
                    fs.Flush(true);
                }
                finally
                {
                    fs.Dispose();
                }

                var fi = new FileInfo(partPath);
                if (fi.Length != total)
                    throw new Exception("文件校验失败：实际 " + fi.Length + " 字节，预期 " + total + " 字节。保留断点，可重试续传。");

                if (File.Exists(targetPath)) File.Delete(targetPath);
                File.Move(partPath, targetPath);
                TryDelete(bitmapPath);
                Report(progress, total, total, blockCount, blockCount, "下载完成", true);
            }
        }

        private static async Task DownloadSequentialAsync(
            HttpClient client, string proxyUrl, string partPath, string bitmapPath,
            string targetPath, long total, IProgress<DownloadProgress> progress, CancellationToken ct)
        {
            TryDelete(bitmapPath);
            using (var req = new HttpRequestMessage(HttpMethod.Get, proxyUrl))
            using (var res = await client.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false))
            {
                if (!res.IsSuccessStatusCode) throw new Exception("HTTP " + (int)res.StatusCode);
                using (var net = await res.Content.ReadAsStreamAsync().ConfigureAwait(false))
                using (var fs = new FileStream(partPath, FileMode.Create, FileAccess.ReadWrite, FileShare.Read, 64 * 1024))
                {
                    byte[] buf = new byte[128 * 1024];
                    long got = 0;
                    while (got < total)
                    {
                        int n = await net.ReadAsync(buf, 0, (int)Math.Min(buf.Length, total - got), ct).ConfigureAwait(false);
                        if (n <= 0) break;
                        fs.Write(buf, 0, n);
                        got += n;
                        Report(progress, got, total, 0, 0, "正在下载原画文件（单线程）…");
                    }
                    fs.Flush(true);
                    if (got != total) throw new Exception("下载中断，文件不完整。");
                }
            }
            if (File.Exists(targetPath)) File.Delete(targetPath);
            File.Move(partPath, targetPath);
            Report(progress, total, total, 0, 0, "下载完成", true);
        }

        private static long BlockLength(int idx, long total)
        {
            long start = (long)idx * BLOCK_SIZE;
            return Math.Min(BLOCK_SIZE, total - start);
        }

        private static bool IsBlockDone(byte[] bitmap, int idx)
        {
            return (bitmap[idx >> 3] & (1 << (idx & 7))) != 0;
        }

        private static void SetBlockDone(byte[] bitmap, int idx)
        {
            bitmap[idx >> 3] |= (byte)(1 << (idx & 7));
        }

        private static void TryWriteBitmap(string path, byte[] data)
        {
            try { File.WriteAllBytes(path, data); } catch { }
        }

        private static void TryDelete(string path)
        {
            try { if (File.Exists(path)) File.Delete(path); } catch { }
        }

        private static void Report(IProgress<DownloadProgress> progress, long done, long total, int blocksDone, int blocksTotal, string stage, bool force = false)
        {
            if (progress == null) return;
            if (!force)
            {
                lock (ReportLock)
                {
                    var now = DateTime.UtcNow;
                    if ((now - _lastReport).TotalMilliseconds < 150) return;
                    _lastReport = now;
                }
            }
            progress.Report(new DownloadProgress
            {
                Downloaded = done,
                Total = total,
                CompletedBlocks = blocksDone,
                TotalBlocks = blocksTotal,
                Stage = stage
            });
        }

        public static string FormatBytes(long bytes)
        {
            if (bytes < 1024) return bytes + " B";
            if (bytes < 1024L * 1024) return (bytes / 1024.0).ToString("F1") + " KB";
            if (bytes < 1024L * 1024 * 1024) return (bytes / (1024.0 * 1024)).ToString("F2") + " MB";
            return (bytes / (1024.0 * 1024 * 1024)).ToString("F2") + " GB";
        }

        public static string FormatSpeed(double bytesPerSec)
        {
            if (bytesPerSec <= 0) return "--";
            return FormatBytes((long)bytesPerSec) + "/s";
        }

        public static string FormatEta(long remaining, double bytesPerSec)
        {
            if (bytesPerSec <= 0 || remaining <= 0) return "--";
            double sec = remaining / bytesPerSec;
            if (sec < 60) return Math.Ceiling(sec) + " 秒";
            if (sec < 3600) return Math.Floor(sec / 60) + " 分 " + Math.Ceiling(sec % 60) + " 秒";
            return Math.Floor(sec / 3600) + " 小时 " + Math.Floor((sec % 3600) / 60) + " 分";
        }
    }
}
