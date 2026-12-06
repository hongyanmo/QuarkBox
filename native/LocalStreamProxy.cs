using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Net.Sockets;
using System.Text;
using System.Threading;
using System.Threading.Tasks;

namespace QuarkBoxNative
{
    /// <summary>
    /// Built-in zero-privilege localhost multi-connection HTTP Range streaming accelerator.
    /// Converts single-connection throttled cloud direct links (e.g., Quark non-SVIP ~100 KB/s open-Range cap)
    /// into parallel bounded 4MB-chunk prefetch streams (3-10+ MB/s) for instant 4K HDR/Remux playback in libmpv.
    /// </summary>
    public sealed class LocalStreamProxy : IDisposable
    {
        private const int CHUNK_SIZE = 2 * 1024 * 1024; // 2 MB bounded Range chunks (faster first-frame + smooth 4K seek)
        private const int MAX_CONCURRENCY = 8;
        private const int PREFETCH_AHEAD = 8;           // 16 MB lookahead ahead of playhead
        private const int MAX_CACHED_CHUNKS = 14;       // ~28 MB RAM ceiling per active stream

        private sealed class StreamEntry
        {
            public string Token;
            public string RemoteUrl;
            public string Cookie;
            public string UserAgent;
            public string Referer;
            public string Origin;
            public string ContentType;
            public long TotalSize;
            public long LastReadChunk = -1;
            public readonly object CacheLock = new object();
            public readonly Dictionary<long, byte[]> Chunks = new Dictionary<long, byte[]>();
            public readonly Dictionary<long, Task<byte[]>> InFlight = new Dictionary<long, Task<byte[]>>();
            public readonly LinkedList<long> Lru = new LinkedList<long>();
            public readonly CancellationTokenSource Cts = new CancellationTokenSource();
        }

        private static readonly Lazy<LocalStreamProxy> _lazy = new Lazy<LocalStreamProxy>(() => new LocalStreamProxy());
        public static LocalStreamProxy Instance { get { return _lazy.Value; } }

        private readonly HttpClient _http;
        private readonly SemaphoreSlim _netSlots = new SemaphoreSlim(MAX_CONCURRENCY, MAX_CONCURRENCY);
        private readonly ConcurrentDictionary<string, StreamEntry> _entries = new ConcurrentDictionary<string, StreamEntry>(StringComparer.Ordinal);
        private readonly object _startLock = new object();

        private TcpListener _listener;
        private CancellationTokenSource _serverCts;
        private int _port;
        private bool _disposed;

        // Rolling throughput measurement (bytes received in recent 3-second window)
        private long _bytesWindow;
        private long _windowStartMs;
        private double _lastSpeedBps;

        private LocalStreamProxy()
        {
            // Critical on .NET Framework 4.x: default connection limit is 2 per host!
            try { ServicePointManager.DefaultConnectionLimit = 32; } catch { }
            try { ServicePointManager.Expect100Continue = false; } catch { }

            var handler = new HttpClientHandler
            {
                UseCookies = false,
                AllowAutoRedirect = true,
                AutomaticDecompression = DecompressionMethods.None,
                UseProxy = false // Direct to domestic Quark / 115 CDN (bypasses slow system proxy tunnels)
            };
            _http = new HttpClient(handler)
            {
                Timeout = TimeSpan.FromSeconds(35)
            };
            _windowStartMs = JsonHelper.NowMs();
        }

        public double CurrentSpeedBytesPerSec
        {
            get
            {
                long now = JsonHelper.NowMs();
                long elapsed = now - Interlocked.Read(ref _windowStartMs);
                if (elapsed > 5000) return 0;
                return _lastSpeedBps;
            }
        }

        private void RecordBytes(int count)
        {
            if (count <= 0) return;
            long total = Interlocked.Add(ref _bytesWindow, count);
            long now = JsonHelper.NowMs();
            long start = Interlocked.Read(ref _windowStartMs);
            long elapsed = now - start;
            if (elapsed >= 1200)
            {
                if (Interlocked.CompareExchange(ref _windowStartMs, now, start) == start)
                {
                    long snap = Interlocked.Exchange(ref _bytesWindow, 0);
                    _lastSpeedBps = (snap * 1000.0) / Math.Max(100, elapsed);
                }
            }
            else if (elapsed >= 300)
            {
                _lastSpeedBps = (total * 1000.0) / elapsed;
            }
        }

        public void EnsureStarted()
        {
            if (_listener != null && _port > 0) return;
            lock (_startLock)
            {
                if (_listener != null && _port > 0) return;
                _serverCts = new CancellationTokenSource();
                _listener = new TcpListener(IPAddress.Loopback, 0);
                _listener.Start(32);
                _port = ((IPEndPoint)_listener.LocalEndpoint).Port;
                Task.Run(() => AcceptLoopAsync(_serverCts.Token));
            }
        }

        public string RegisterStream(
            string remoteUrl,
            string cookie,
            string userAgent,
            string referer,
            string origin,
            long knownSize = 0,
            string ext = "mkv")
        {
            EnsureStarted();

            // Clean up older streams so RAM stays strictly bounded
            foreach (var kv in _entries)
            {
                StreamEntry old;
                if (_entries.TryRemove(kv.Key, out old))
                {
                    try { old.Cts.Cancel(); } catch { }
                    lock (old.CacheLock)
                    {
                        old.Chunks.Clear();
                        old.InFlight.Clear();
                        old.Lru.Clear();
                    }
                }
            }

            string cleanExt = string.IsNullOrWhiteSpace(ext) ? "mkv" : ext.Trim().TrimStart('.').ToLowerInvariant();
            if (cleanExt.Length > 6) cleanExt = "mkv";
            string token = Guid.NewGuid().ToString("N").Substring(0, 14);
            var entry = new StreamEntry
            {
                Token = token,
                RemoteUrl = remoteUrl,
                Cookie = cookie ?? "",
                UserAgent = string.IsNullOrEmpty(userAgent) ? QuarkClient.PC_CLIENT_UA : userAgent,
                Referer = string.IsNullOrEmpty(referer) ? "https://pan.quark.cn/" : referer,
                Origin = origin ?? "",
                ContentType = GuessContentType(cleanExt),
                TotalSize = knownSize > 0 ? knownSize : -1
            };
            _entries[token] = entry;
            return "http://127.0.0.1:" + _port + "/s/" + token + "." + cleanExt;
        }

        private static string GuessContentType(string ext)
        {
            switch (ext)
            {
                case "mp4":
                case "m4v": return "video/mp4";
                case "mkv": return "video/x-matroska";
                case "webm": return "video/webm";
                case "ts":
                case "m2ts": return "video/mp2t";
                case "mov": return "video/quicktime";
                case "avi": return "video/x-msvideo";
                default: return "application/octet-stream";
            }
        }

        private async Task AcceptLoopAsync(CancellationToken ct)
        {
            while (!ct.IsCancellationRequested)
            {
                TcpClient client = null;
                bool failed = false;
                try
                {
                    client = await _listener.AcceptTcpClientAsync().ConfigureAwait(false);
                    client.NoDelay = true;
                    client.SendBufferSize = 256 * 1024;
                    var captured = client;
                    var _ = Task.Run(() => HandleClientAsync(captured, ct));
                }
                catch
                {
                    if (client != null) { try { client.Close(); } catch { } }
                    failed = true;
                }
                if (failed)
                {
                    if (ct.IsCancellationRequested) break;
                    try { await Task.Delay(50, ct).ConfigureAwait(false); } catch { break; }
                }
            }
        }

        private async Task HandleClientAsync(TcpClient client, CancellationToken serverCt)
        {
            using (client)
            using (var net = client.GetStream())
            {
                try
                {
                    // 1. Read HTTP request headers
                    string reqHead = await ReadHttpHeadersAsync(net, serverCt).ConfigureAwait(false);
                    if (string.IsNullOrEmpty(reqHead)) return;

                    string[] lines = reqHead.Split(new[] { "\r\n" }, StringSplitOptions.RemoveEmptyEntries);
                    if (lines.Length == 0) return;
                    string[] reqLine = lines[0].Split(' ');
                    if (reqLine.Length < 2) return;
                    string method = reqLine[0].ToUpperInvariant();
                    string path = reqLine[1];
                    int qIdx = path.IndexOf('?');
                    if (qIdx >= 0) path = path.Substring(0, qIdx);

                    if (!path.StartsWith("/s/", StringComparison.Ordinal))
                    {
                        await WriteErrorAsync(net, 404, "Not Found").ConfigureAwait(false);
                        return;
                    }
                    string seg = path.Substring(3);
                    int dot = seg.IndexOf('.');
                    string token = dot > 0 ? seg.Substring(0, dot) : seg;

                    StreamEntry entry;
                    if (!_entries.TryGetValue(token, out entry))
                    {
                        await WriteErrorAsync(net, 404, "Stream Expired").ConfigureAwait(false);
                        return;
                    }

                    string rangeHdr = null;
                    for (int i = 1; i < lines.Length; i++)
                    {
                        int colon = lines[i].IndexOf(':');
                        if (colon > 0 && lines[i].Substring(0, colon).Trim().Equals("Range", StringComparison.OrdinalIgnoreCase))
                        {
                            rangeHdr = lines[i].Substring(colon + 1).Trim();
                            break;
                        }
                    }

                    using (var linked = CancellationTokenSource.CreateLinkedTokenSource(serverCt, entry.Cts.Token))
                    {
                        var ct = linked.Token;
                        if (entry.TotalSize <= 0)
                        {
                            bool probed = await ProbeSizeAsync(entry, ct).ConfigureAwait(false);
                            if (!probed || entry.TotalSize <= 0)
                            {
                                await WriteErrorAsync(net, 502, "Upstream Unavailable").ConfigureAwait(false);
                                return;
                            }
                        }

                        long total = entry.TotalSize;
                        long rangeStart = 0;
                        long rangeEnd = total - 1;
                        bool isRange = false;

                        if (!string.IsNullOrEmpty(rangeHdr) && rangeHdr.StartsWith("bytes=", StringComparison.OrdinalIgnoreCase))
                        {
                            string spec = rangeHdr.Substring(6).Trim();
                            int comma = spec.IndexOf(',');
                            if (comma >= 0) spec = spec.Substring(0, comma).Trim();
                            int dash = spec.IndexOf('-');
                            if (dash >= 0)
                            {
                                string sPart = spec.Substring(0, dash).Trim();
                                string ePart = spec.Substring(dash + 1).Trim();
                                if (sPart.Length == 0 && ePart.Length > 0)
                                {
                                    long suffix;
                                    if (long.TryParse(ePart, out suffix) && suffix > 0)
                                    {
                                        rangeStart = Math.Max(0, total - suffix);
                                        rangeEnd = total - 1;
                                        isRange = true;
                                    }
                                }
                                else if (long.TryParse(sPart, out rangeStart))
                                {
                                    isRange = true;
                                    if (ePart.Length > 0 && long.TryParse(ePart, out rangeEnd))
                                    {
                                        if (rangeEnd >= total) rangeEnd = total - 1;
                                    }
                                    else
                                    {
                                        rangeEnd = total - 1;
                                    }
                                }
                            }
                        }

                        if (rangeStart < 0 || rangeStart >= total || rangeEnd < rangeStart)
                        {
                            string hdr416 = "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */" + total + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
                            byte[] b416 = Encoding.ASCII.GetBytes(hdr416);
                            await net.WriteAsync(b416, 0, b416.Length, ct).ConfigureAwait(false);
                            return;
                        }

                        long contentLen = rangeEnd - rangeStart + 1;
                        var sb = new StringBuilder();
                        if (isRange)
                        {
                            sb.Append("HTTP/1.1 206 Partial Content\r\n");
                            sb.Append("Content-Range: bytes ").Append(rangeStart).Append('-').Append(rangeEnd).Append('/').Append(total).Append("\r\n");
                        }
                        else
                        {
                            sb.Append("HTTP/1.1 200 OK\r\n");
                        }
                        sb.Append("Content-Type: ").Append(entry.ContentType).Append("\r\n");
                        sb.Append("Accept-Ranges: bytes\r\n");
                        sb.Append("Content-Length: ").Append(contentLen).Append("\r\n");
                        sb.Append("Connection: close\r\n\r\n");
                        byte[] headBytes = Encoding.ASCII.GetBytes(sb.ToString());
                        await net.WriteAsync(headBytes, 0, headBytes.Length, ct).ConfigureAwait(false);

                        if (method == "HEAD") return;

                        // Fast path for tiny metadata seeks (MKV header at 0 or Cues / MP4 moov at EOF)
                        // Serving the first 256KB immediately drops cold-start latency from ~4s to <1s while parallel chunks warm up!
                        bool nearEofSeek = rangeStart > total - (2 * 1024 * 1024) && total > 8 * 1024 * 1024;
                        bool coldHeaderProbe = (rangeStart == 0);
                        if (coldHeaderProbe)
                        {
                            bool hasChunk0;
                            lock (entry.CacheLock) { hasChunk0 = entry.Chunks.ContainsKey(0); }
                            if (!hasChunk0)
                            {
                                // Kick off chunk 0..N prefetch immediately while returning the first 256KB right away
                                TriggerPrefetch(entry, -1);
                                long headEnd = Math.Min(rangeEnd, 262143);
                                byte[] headFast = await FetchRangeBytesAsync(entry, 0, headEnd, ct).ConfigureAwait(false);
                                if (headFast != null && headFast.Length > 0)
                                {
                                    int toWrite = (int)Math.Min(headFast.Length, contentLen);
                                    await net.WriteAsync(headFast, 0, toWrite, ct).ConfigureAwait(false);
                                    if (toWrite == contentLen) return;
                                    rangeStart += toWrite;
                                }
                            }
                        }
                        else if (contentLen <= 512 * 1024 || nearEofSeek)
                        {
                            byte[] direct = await FetchRangeBytesAsync(entry, rangeStart, Math.Min(rangeEnd, rangeStart + (2 * 1024 * 1024) - 1), ct).ConfigureAwait(false);
                            if (direct != null && direct.Length > 0)
                            {
                                int toWrite = (int)Math.Min(direct.Length, contentLen);
                                await net.WriteAsync(direct, 0, toWrite, ct).ConfigureAwait(false);
                                if (toWrite == contentLen) return;
                                rangeStart += toWrite;
                            }
                        }

                        // Multi-threaded 4MB chunked lookahead streaming loop
                        long pos = rangeStart;
                        while (pos <= rangeEnd && !ct.IsCancellationRequested)
                        {
                            long chunkIdx = pos / CHUNK_SIZE;
                            entry.LastReadChunk = chunkIdx;

                            // Trigger parallel prefetch ahead of current chunk
                            TriggerPrefetch(entry, chunkIdx);

                            byte[] chunkData = await GetOrFetchChunkAsync(entry, chunkIdx, ct).ConfigureAwait(false);
                            if (chunkData == null || chunkData.Length == 0) break;

                            int offsetInChunk = (int)(pos - (chunkIdx * CHUNK_SIZE));
                            if (offsetInChunk >= chunkData.Length) break;
                            int avail = chunkData.Length - offsetInChunk;
                            int need = (int)Math.Min(avail, rangeEnd - pos + 1);

                            await net.WriteAsync(chunkData, offsetInChunk, need, ct).ConfigureAwait(false);
                            pos += need;
                        }
                    }
                }
                catch
                {
                    // Normal when mpv/player aborts a Range connection during seek or stop
                }
            }
        }

        private static async Task<string> ReadHttpHeadersAsync(NetworkStream net, CancellationToken ct)
        {
            var ms = new MemoryStream();
            var buf = new byte[2048];
            int total = 0;
            while (total < 16384)
            {
                int n = await net.ReadAsync(buf, 0, buf.Length, ct).ConfigureAwait(false);
                if (n <= 0) break;
                ms.Write(buf, 0, n);
                total += n;
                string s = Encoding.ASCII.GetString(ms.GetBuffer(), 0, (int)ms.Length);
                int end = s.IndexOf("\r\n\r\n", StringComparison.Ordinal);
                if (end >= 0) return s.Substring(0, end);
            }
            return "";
        }

        private static async Task WriteErrorAsync(NetworkStream net, int code, string reason)
        {
            byte[] b = Encoding.ASCII.GetBytes("HTTP/1.1 " + code + " " + reason + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
            try { await net.WriteAsync(b, 0, b.Length).ConfigureAwait(false); } catch { }
        }

        private async Task<bool> ProbeSizeAsync(StreamEntry entry, CancellationToken ct)
        {
            try
            {
                using (var req = BuildUpstreamRequest(entry, 0, 65535))
                using (var res = await _http.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false))
                {
                    if (!res.IsSuccessStatusCode) return false;
                    if (res.Content.Headers.ContentRange != null && res.Content.Headers.ContentRange.Length.HasValue)
                        entry.TotalSize = res.Content.Headers.ContentRange.Length.Value;
                    else if (res.Content.Headers.ContentLength.HasValue)
                        entry.TotalSize = res.Content.Headers.ContentLength.Value;
                    if (res.Content.Headers.ContentType != null && !string.IsNullOrEmpty(res.Content.Headers.ContentType.MediaType))
                        entry.ContentType = res.Content.Headers.ContentType.MediaType;
                    return entry.TotalSize > 0;
                }
            }
            catch
            {
                return false;
            }
        }

        private HttpRequestMessage BuildUpstreamRequest(StreamEntry entry, long start, long end)
        {
            var req = new HttpRequestMessage(HttpMethod.Get, entry.RemoteUrl);
            if (!string.IsNullOrEmpty(entry.UserAgent)) req.Headers.TryAddWithoutValidation("User-Agent", entry.UserAgent);
            if (!string.IsNullOrEmpty(entry.Referer)) req.Headers.TryAddWithoutValidation("Referer", entry.Referer);
            if (!string.IsNullOrEmpty(entry.Origin)) req.Headers.TryAddWithoutValidation("Origin", entry.Origin);
            if (!string.IsNullOrEmpty(entry.Cookie)) req.Headers.TryAddWithoutValidation("Cookie", entry.Cookie);
            req.Headers.Range = new RangeHeaderValue(start, end);
            return req;
        }

        private void TriggerPrefetch(StreamEntry entry, long currentChunk)
        {
            long maxChunk = (entry.TotalSize - 1) / CHUNK_SIZE;
            for (long offset = 1; offset <= PREFETCH_AHEAD; offset++)
            {
                long idx = currentChunk + offset;
                if (idx > maxChunk) break;
                bool needed;
                lock (entry.CacheLock)
                {
                    needed = !entry.Chunks.ContainsKey(idx) && !entry.InFlight.ContainsKey(idx);
                }
                if (needed)
                {
                    long captured = idx;
                    var _ = GetOrFetchChunkAsync(entry, captured, entry.Cts.Token);
                }
            }
        }

        private Task<byte[]> GetOrFetchChunkAsync(StreamEntry entry, long chunkIdx, CancellationToken ct)
        {
            lock (entry.CacheLock)
            {
                byte[] cached;
                if (entry.Chunks.TryGetValue(chunkIdx, out cached))
                {
                    entry.Lru.Remove(chunkIdx);
                    entry.Lru.AddLast(chunkIdx);
                    return Task.FromResult(cached);
                }
                Task<byte[]> existing;
                if (entry.InFlight.TryGetValue(chunkIdx, out existing))
                    return existing;

                long start = chunkIdx * CHUNK_SIZE;
                long end = Math.Min(entry.TotalSize - 1, start + CHUNK_SIZE - 1);
                var fetchTask = FetchAndStoreChunkAsync(entry, chunkIdx, start, end, entry.Cts.Token);
                entry.InFlight[chunkIdx] = fetchTask;
                return fetchTask;
            }
        }

        private async Task<byte[]> FetchAndStoreChunkAsync(StreamEntry entry, long chunkIdx, long start, long end, CancellationToken ct)
        {
            try
            {
                byte[] data = await FetchRangeBytesAsync(entry, start, end, ct).ConfigureAwait(false);
                lock (entry.CacheLock)
                {
                    entry.InFlight.Remove(chunkIdx);
                    if (data != null && data.Length > 0)
                    {
                        entry.Chunks[chunkIdx] = data;
                        entry.Lru.Remove(chunkIdx);
                        entry.Lru.AddLast(chunkIdx);
                        // Evict oldest / out-of-window chunks to cap RAM strictly
                        while (entry.Chunks.Count > MAX_CACHED_CHUNKS && entry.Lru.First != null)
                        {
                            long evict = entry.Lru.First.Value;
                            // Prefer evicting chunks behind current read head
                            if (evict >= entry.LastReadChunk && evict <= entry.LastReadChunk + PREFETCH_AHEAD)
                            {
                                var node = entry.Lru.First;
                                long bestEvict = evict;
                                while (node != null)
                                {
                                    if (node.Value < entry.LastReadChunk || node.Value > entry.LastReadChunk + PREFETCH_AHEAD + 2)
                                    {
                                        bestEvict = node.Value;
                                        break;
                                    }
                                    node = node.Next;
                                }
                                evict = bestEvict;
                            }
                            entry.Lru.Remove(evict);
                            entry.Chunks.Remove(evict);
                        }
                    }
                }
                return data;
            }
            catch
            {
                lock (entry.CacheLock) { entry.InFlight.Remove(chunkIdx); }
                return null;
            }
        }

        private async Task<byte[]> FetchRangeBytesAsync(StreamEntry entry, long start, long end, CancellationToken ct)
        {
            await _netSlots.WaitAsync(ct).ConfigureAwait(false);
            try
            {
                for (int attempt = 0; attempt < 2; attempt++)
                {
                    bool shouldRetry = false;
                    try
                    {
                        using (var req = BuildUpstreamRequest(entry, start, end))
                        using (var res = await _http.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false))
                        {
                            if (!res.IsSuccessStatusCode)
                            {
                                shouldRetry = (attempt == 0);
                            }
                            else
                            {
                                using (var stream = await res.Content.ReadAsStreamAsync().ConfigureAwait(false))
                                using (var ms = new MemoryStream((int)Math.Min(CHUNK_SIZE, end - start + 1)))
                                {
                                    var buf = new byte[65536];
                                    int n;
                                    while ((n = await stream.ReadAsync(buf, 0, buf.Length, ct).ConfigureAwait(false)) > 0)
                                    {
                                        ms.Write(buf, 0, n);
                                        RecordBytes(n);
                                    }
                                    return ms.ToArray();
                                }
                            }
                        }
                    }
                    catch
                    {
                        if (ct.IsCancellationRequested || attempt == 1) return null;
                        shouldRetry = true;
                    }
                    if (shouldRetry)
                    {
                        try { await Task.Delay(150, ct).ConfigureAwait(false); } catch { return null; }
                    }
                    else
                    {
                        return null;
                    }
                }
                return null;
            }
            finally
            {
                _netSlots.Release();
            }
        }

        public void Dispose()
        {
            if (_disposed) return;
            _disposed = true;
            try { if (_serverCts != null) _serverCts.Cancel(); } catch { }
            try { if (_listener != null) _listener.Stop(); } catch { }
            foreach (var kv in _entries)
            {
                try { kv.Value.Cts.Cancel(); } catch { }
            }
            _entries.Clear();
            try { _http.Dispose(); } catch { }
        }
    }
}
