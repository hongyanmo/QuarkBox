$ErrorActionPreference = 'Stop'

$passed = 0
$failed = 0
function Assert-True($cond, $msg) {
    if ($cond) {
        $script:passed++
        Write-Host "[PASS] $msg"
    } else {
        $script:failed++
        Write-Host "[FAIL] $msg" -ForegroundColor Red
    }
}

$repoRoot = Split-Path -Parent $PSScriptRoot
$exe = Join-Path $repoRoot 'release\QuarkBox-Native\QuarkBox.exe'
$asm = [System.Reflection.Assembly]::Load([System.IO.File]::ReadAllBytes($exe))

$storeType = $asm.GetType('QuarkBoxNative.AppStore')
$itemType = $asm.GetType('QuarkBoxNative.MediaItem')
$fileType = $asm.GetType('QuarkBoxNative.MediaFile')
$metaType = $asm.GetType('QuarkBoxNative.MediaMeta')
$folderType = $asm.GetType('QuarkBoxNative.CustomFolder')
$syncType = $asm.GetType('QuarkBoxNative.LibrarySyncService')
$scannerType = $asm.GetType('QuarkBoxNative.LibraryScanner')
$baiduType = $asm.GetType('QuarkBoxNative.BaiduClient')
$n115Type = $asm.GetType('QuarkBoxNative.Netdisk115Client')
$proxyType = $asm.GetType('QuarkBoxNative.LocalStreamProxy')
$itemListType = [System.Collections.Generic.List``1].MakeGenericType($itemType)
$strDictType = [System.Collections.Generic.Dictionary``2].MakeGenericType([string], [object])
$strListType = [System.Collections.Generic.List``1].MakeGenericType([string])

$tmpDir = Join-Path $env:TEMP ('qb_test_v222_' + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force -Path $tmpDir | Out-Null
$origLocal = $env:LOCALAPPDATA

try {
    $env:LOCALAPPDATA = $tmpDir
    $store = [Activator]::CreateInstance($storeType)
    $dataProp = $storeType.GetProperty('DataDir')
    $dataProp.SetValue($store, $tmpDir, $null)
    $coverDir = Join-Path $tmpDir 'covers'
    New-Item -ItemType Directory -Force -Path $coverDir | Out-Null
    $coverProp = $storeType.GetProperty('CoverDir')
    $coverProp.SetValue($store, $coverDir, $null)

    # ==================== 1. Batch Remove + Tombstone Recording + Persistence ====================
    $now = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    $m1 = [Activator]::CreateInstance($itemType)
    $m1.Id = 'rm_1'; $m1.Key = 'movie:alpha'; $m1.Provider = 'quark'; $m1.Title = 'Alpha'; $m1.AddedAt = $now - 5000; $m1.UpdatedAt = $now - 5000
    $f1 = [Activator]::CreateInstance($fileType); $f1.Provider = 'quark'; $f1.Fid = 'q_rm_1'; $f1.Name = 'Alpha.mkv'
    $m1.Files.Add($f1)
    $customCovPath = Join-Path $coverDir 'custom_rm_1.jpg'
    [IO.File]::WriteAllBytes($customCovPath, [byte[]](0..60 | ForEach-Object { 0xFF }))
    $m1.Cover = '/covers/custom_rm_1.jpg'

    $m2 = [Activator]::CreateInstance($itemType)
    $m2.Id = 'rm_2'; $m2.Key = 'movie:beta'; $m2.Provider = 'baidu'; $m2.Title = 'Beta'; $m2.AddedAt = $now - 5000; $m2.UpdatedAt = $now - 5000
    $f2 = [Activator]::CreateInstance($fileType); $f2.Provider = 'baidu'; $f2.Fid = 'b_rm_2'; $f2.Name = 'Beta.mkv'
    $m2.Files.Add($f2)

    $mKeep = [Activator]::CreateInstance($itemType)
    $mKeep.Id = 'keep_1'; $mKeep.Key = 'movie:gamma'; $mKeep.Provider = 'quark'; $mKeep.Title = 'Gamma'; $mKeep.AddedAt = $now - 5000; $mKeep.UpdatedAt = $now - 5000
    $fK = [Activator]::CreateInstance($fileType); $fK.Provider = 'quark'; $fK.Fid = 'q_keep_1'; $fK.Name = 'Gamma.mkv'
    $mKeep.Files.Add($fK)

    $store.Library.Add($m1); $store.Library.Add($m2); $store.Library.Add($mKeep)
    $cf = [Activator]::CreateInstance($folderType); $cf.Id = 'cf_1'; $cf.Name = 'MyList'
    $cf.ItemIds.Add('rm_1'); $cf.ItemIds.Add('keep_1')
    $store.Config.CustomFolders.Add($cf)

    $idsToRemove = [Activator]::CreateInstance($strListType)
    $idsToRemove.Add('rm_1'); $idsToRemove.Add('rm_2')
    $removedCount = $store.RemoveMediaItems($idsToRemove)
    Assert-True ($removedCount -eq 2) "RemoveMediaItems removed 2 items (got $removedCount)"
    Assert-True ($store.Library.Count -eq 1 -and $store.Library[0].Id -eq 'keep_1') 'Only keep_1 remains in Library'
    Assert-True ($store.Config.DeletedMediaItems.ContainsKey('rm_1') -and $store.Config.DeletedMediaItems.ContainsKey('key:movie:alpha')) 'DeletedMediaItems records id and normalized key'
    Assert-True ($store.Config.DeletedMediaFids.ContainsKey('quark:q_rm_1') -and $store.Config.DeletedMediaFids.ContainsKey('baidu:b_rm_2')) 'DeletedMediaFids records provider:fid tombstones'
    Assert-True ($cf.ItemIds.Count -eq 1 -and $cf.ItemIds[0] -eq 'keep_1') 'CustomFolder pruned batch-removed item id'
    Assert-True (-not (Test-Path $customCovPath)) 'Orphaned custom_* cover file deleted on removal'

    # Persistence reload check
    $store2 = [Activator]::CreateInstance($storeType)
    $dataProp.SetValue($store2, $tmpDir, $null)
    $loadCfg = $storeType.GetMethod('LoadConfig', [System.Reflection.BindingFlags]'NonPublic,Instance')
    $loadCfg.Invoke($store2, @())
    Assert-True ($store2.Config.DeletedMediaFids.ContainsKey('quark:q_rm_1') -and $store2.Config.DeletedMediaItems.ContainsKey('rm_2')) 'Media tombstones persist across reload'

    # ==================== 2. Cloud Sync Tombstone Enforcement ====================
    $importMethod = $syncType.GetMethod('ImportFromJson')
    $resurrectJson = '{"schema":"quarkbox-sync-v1","scanRoots":[],"library":[{"id":"rm_1","key":"movie:alpha","provider":"quark","title":"Alpha","addedAt":' + ($now - 8000) + ',"updatedAt":' + ($now - 8000) + ',"files":[{"provider":"quark","fid":"q_rm_1","name":"Alpha.mkv"}]},{"id":"new_1","key":"movie:delta","provider":"quark","title":"Delta","addedAt":' + $now + ',"updatedAt":' + $now + ',"files":[{"provider":"quark","fid":"q_new_1","name":"Delta.mkv"}]}],"progress":{},"customFolders":[],"deletedCustomFolders":{},"deletedMediaItems":{},"deletedMediaFids":{},"duplicatePlatformChoices":{}}'
    $importMethod.Invoke($null, @($store2, $resurrectJson))
    Assert-True (@($store2.Library | Where-Object { $_.Id -eq 'rm_1' }).Count -eq 0) 'Sync ImportFromJson blocks tombstoned rm_1 from resurrecting'
    Assert-True (@($store2.Library | Where-Object { $_.Id -eq 'new_1' }).Count -eq 1) 'Sync ImportFromJson still merges non-tombstoned new_1'

    # Remote tombstone prunes local copy + clamps future timestamp
    $futureTs = $now + 999999999999
    $remoteDelJson = '{"schema":"quarkbox-sync-v1","scanRoots":[],"library":[],"progress":{},"customFolders":[],"deletedCustomFolders":{},"deletedMediaItems":{"new_1":' + $futureTs + '},"deletedMediaFids":{"quark:q_new_1":' + $futureTs + '},"duplicatePlatformChoices":{}}'
    $importMethod.Invoke($null, @($store2, $remoteDelJson))
    Assert-True (@($store2.Library | Where-Object { $_.Id -eq 'new_1' }).Count -eq 0) 'Remote tombstone prunes local new_1'
    Assert-True ([long]$store2.Config.DeletedMediaItems['new_1'] -le ($now + 660000)) 'Future media tombstone timestamp clamped against clock skew'

    # ClearRemovedMediaHistory works
    $store2.ClearRemovedMediaHistory()
    Assert-True ($store2.Config.DeletedMediaItems.Count -eq 0 -and $store2.Config.DeletedMediaFids.Count -eq 0) 'ClearRemovedMediaHistory clears both tombstone maps'

    # ==================== 3. ManualLocked Immunity (Sync + Scanner Merge) ====================
    $lockedItem = [Activator]::CreateInstance($itemType)
    $lockedItem.Id = 'lock_1'; $lockedItem.Key = 'movie:customname'; $lockedItem.Kind = 'movie'; $lockedItem.Provider = 'quark'
    $lockedItem.Title = 'My Custom Title'; $lockedItem.ManualLocked = $true; $lockedItem.UpdatedAt = $now - 50000
    $lm = [Activator]::CreateInstance($metaType); $lm.Title = 'My Custom Title'; $lm.Source = 'manual'
    $lockedItem.Meta = $lm
    $lockedItem.Cover = '/covers/custom_lock_1.jpg'
    $lf = [Activator]::CreateInstance($fileType); $lf.Provider = 'quark'; $lf.Fid = 'q_lock_1'; $lf.Name = 'raw.mkv'
    $lockedItem.Files.Add($lf)
    $store2.Library.Clear()
    $store2.Library.Add($lockedItem)

    $overwriteJson = '{"schema":"quarkbox-sync-v1","scanRoots":[],"library":[{"id":"lock_1","key":"movie:customname","provider":"quark","manualLocked":false,"title":"Auto Scraped Wrong","updatedAt":' + ($now + 1000) + ',"coverRemote":"https://example.com/wrong.jpg","meta":{"doubanId":"999","title":"Auto Scraped Wrong","source":"douban"},"files":[{"provider":"quark","fid":"q_lock_1","name":"raw.mkv"}]}],"progress":{},"customFolders":[],"deletedCustomFolders":{},"deletedMediaItems":{},"deletedMediaFids":{},"duplicatePlatformChoices":{}}'
    $importMethod.Invoke($null, @($store2, $overwriteJson))
    Assert-True ($store2.Library[0].Title -eq 'My Custom Title' -and $store2.Library[0].ManualLocked -eq $true -and $store2.Library[0].Cover -eq '/covers/custom_lock_1.jpg') 'Sync ImportFromJson NEVER overwrites local ManualLocked item with unlocked incoming item'

    # Scanner merge: target.ManualLocked survives unlocked src with Douban meta
    $unlockedSrc = [Activator]::CreateInstance($itemType)
    $unlockedSrc.Id = 'auto_2'; $unlockedSrc.Key = 'movie:customname'; $unlockedSrc.Kind = 'movie'; $unlockedSrc.Provider = '115'
    $unlockedSrc.Title = 'My Custom Title'; $unlockedSrc.ManualLocked = $false; $unlockedSrc.UpdatedAt = $now + 2000
    $um = [Activator]::CreateInstance($metaType); $um.DoubanId = '12345'; $um.Title = 'Douban Title'; $um.Source = 'douban'; $um.DetailLoaded = $true
    $unlockedSrc.Meta = $um
    $unlockedSrc.Cover = '/covers/12345.jpg'; $unlockedSrc.CoverRemote = 'https://example.com/12345.jpg'
    $uf = [Activator]::CreateInstance($fileType); $uf.Provider = '115'; $uf.Fid = 'n_lock_1'; $uf.Name = 'raw.mkv'
    $unlockedSrc.Files.Add($uf)

    $mergeMethod = $scannerType.GetMethod('MergeDuplicateItemsByMeta')
    $mList = [Activator]::CreateInstance($itemListType)
    $mList.Add($lockedItem); $mList.Add($unlockedSrc)
    $mergedOut = @($mergeMethod.Invoke($null, @(,$mList)))
    Assert-True ($mergedOut.Count -eq 1 -and $mergedOut[0].Title -eq 'My Custom Title' -and $mergedOut[0].Cover -eq '/covers/custom_lock_1.jpg' -and $mergedOut[0].Meta.Source -eq 'manual' -and $mergedOut[0].ManualLocked) 'Scanner merge keeps target.ManualLocked meta, title, and cover intact'

    # Scanner merge: src.ManualLocked overrides unlocked target completely
    $mList2 = [Activator]::CreateInstance($itemListType)
    $mList2.Add($unlockedSrc); $mList2.Add($lockedItem)
    $mergedOut2 = @($mergeMethod.Invoke($null, @(,$mList2)))
    Assert-True ($mergedOut2.Count -eq 1 -and $mergedOut2[0].Id -eq 'lock_1' -and $mergedOut2[0].Title -eq 'My Custom Title' -and $mergedOut2[0].Cover -eq '/covers/custom_lock_1.jpg' -and $mergedOut2[0].ManualLocked) 'Scanner merge promotes src.ManualLocked id, title, meta, and cover over unlocked target'

    # ==================== 4. Netdisk115Client Login Helpers ====================
    $normApp = $n115Type.GetMethod('NormalizeQrApp')
    Assert-True ($normApp.Invoke($null, @('tv')) -eq 'tv' -and $normApp.Invoke($null, @('alipaymini')) -eq 'alipaymini' -and $normApp.Invoke($null, @('unknown')) -eq 'web') '115 NormalizeQrApp validates multi-channel apps'

    $extract115 = $n115Type.GetMethod('ExtractQrLoginCookies')
    $loginDict = [Activator]::CreateInstance($strDictType)
    $dataDict = [Activator]::CreateInstance($strDictType)
    $ckDict = [Activator]::CreateInstance($strDictType)
    $ckDict['UID'] = '123_A1'; $ckDict['CID'] = 'cid_val'
    $dataDict['cookie'] = $ckDict
    $loginDict['data'] = $dataDict
    $setCookies = [string[]]@('SEID=seid_val; Path=/; HttpOnly', 'KID=kid_val; Path=/')
    $merged115 = $extract115.Invoke($null, @($loginDict, $setCookies))
    Assert-True ($merged115.Contains('UID=123_A1') -and $merged115.Contains('CID=cid_val') -and $merged115.Contains('SEID=seid_val') -and $merged115.Contains('KID=kid_val')) '115 ExtractQrLoginCookies merges JSON data.cookie and Set-Cookie headers'

    $n115 = [Activator]::CreateInstance($n115Type, @($store2))
    $n115.SetCookie('Cookie: UID=u1; CID=c1', $false)
    Assert-True ($n115.HasCookie()) '115 HasCookie strips Cookie: prefix and accepts UID+CID'

    # ==================== 5. BaiduClient Multi-Tier Parsing Helpers ====================
    Add-Type -AssemblyName System.Web.Extensions
    $js = New-Object System.Web.Script.Serialization.JavaScriptSerializer
    $extractLoc = $baiduType.GetMethod('ExtractLocateDownloadUrls')
    $locDict = $js.DeserializeObject('{"urls":[{"url":"https://d.pcs.baidu.com/file/abc"}]}')
    $parsedLoc = @($extractLoc.Invoke($null, @($locDict)))
    Assert-True ($parsedLoc.Count -eq 1 -and $parsedLoc[0] -eq 'https://d.pcs.baidu.com/file/abc') 'Baidu ExtractLocateDownloadUrls parses urls[] array'

    $extractDlink = $baiduType.GetMethod('ExtractDlink')
    $fmInfo = $js.DeserializeObject('{"info":[{"dlink":"https://d.pcs.baidu.com/rest/info_dlink"}]}')
    Assert-True ($extractDlink.Invoke($null, @($fmInfo)) -eq 'https://d.pcs.baidu.com/rest/info_dlink') 'Baidu ExtractDlink supports info[] response'

    $extractM3u8 = $baiduType.GetMethod('ExtractM3u8UrlFromResponse')
    $m3u8Url = 'https://pan.baidu.com/api/streaming?path=%2Fa.mp4&type=M3U8_AUTO_1080'
    Assert-True ($extractM3u8.Invoke($null, @("#EXTM3U`n#EXT-X-VERSION:3", $m3u8Url)) -eq $m3u8Url) 'Baidu ExtractM3u8UrlFromResponse accepts raw #EXTM3U playlist'
    Assert-True ($extractM3u8.Invoke($null, @('{"errno":133,"adToken":"tok"}', $m3u8Url)) -eq '') 'Baidu ExtractM3u8UrlFromResponse rejects JSON adToken challenge'

    # ==================== 6. LocalStreamProxy Slow-Client Non-Blocking / Spooled Window ====================
    Add-Type -Language CSharp -TypeDefinition @'
using System;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Threading;
using System.Threading.Tasks;

namespace QuarkBoxV222Mock {
    public sealed class RangeServer : IDisposable {
        private readonly TcpListener _listener;
        private readonly CancellationTokenSource _cts = new CancellationTokenSource();
        public readonly int TotalSize;
        public int Port { get; private set; }
        public string Url { get { return "http://127.0.0.1:" + Port + "/video.mkv"; } }
        public RangeServer(int totalSize) {
            TotalSize = totalSize;
            _listener = new TcpListener(IPAddress.Loopback, 0);
            _listener.Start(64);
            Port = ((IPEndPoint)_listener.LocalEndpoint).Port;
            Task.Run(() => Loop(_cts.Token));
        }
        private async Task Loop(CancellationToken ct) {
            while (!ct.IsCancellationRequested) {
                try {
                    var c = await _listener.AcceptTcpClientAsync().ConfigureAwait(false);
                    var unused = Task.Run(() => Handle(c));
                } catch { break; }
            }
        }
        private async Task Handle(TcpClient c) {
            using (c) {
                try {
                    var ns = c.GetStream();
                    byte[] buf = new byte[4096];
                    int n = await ns.ReadAsync(buf, 0, buf.Length).ConfigureAwait(false);
                    if (n <= 0) return;
                    string req = Encoding.ASCII.GetString(buf, 0, n);
                    long start = 0, end = TotalSize - 1;
                    foreach (var line in req.Split(new[] { "\r\n" }, StringSplitOptions.None)) {
                        if (line.StartsWith("Range:", StringComparison.OrdinalIgnoreCase)) {
                            var spec = line.Substring(6).Trim();
                            if (spec.StartsWith("bytes=")) {
                                var parts = spec.Substring(6).Split('-');
                                long.TryParse(parts[0], out start);
                                if (parts.Length > 1 && !string.IsNullOrEmpty(parts[1])) long.TryParse(parts[1], out end);
                            }
                        }
                    }
                    if (end >= TotalSize) end = TotalSize - 1;
                    long len = end - start + 1;
                    string hdr = "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + start + "-" + end + "/" + TotalSize + "\r\nContent-Length: " + len + "\r\nContent-Type: video/x-matroska\r\nConnection: close\r\n\r\n";
                    byte[] hb = Encoding.ASCII.GetBytes(hdr);
                    await ns.WriteAsync(hb, 0, hb.Length).ConfigureAwait(false);
                    byte[] chunk = new byte[65536];
                    for (int i = 0; i < chunk.Length; i++) chunk[i] = (byte)(i & 0xFF);
                    long sent = 0;
                    while (sent < len) {
                        int w = (int)Math.Min(chunk.Length, len - sent);
                        await ns.WriteAsync(chunk, 0, w).ConfigureAwait(false);
                        sent += w;
                    }
                } catch { }
            }
        }
        public void Dispose() { try { _cts.Cancel(); _listener.Stop(); } catch { } }
    }
}
'@
    $srv = New-Object QuarkBoxV222Mock.RangeServer (4 * 1024 * 1024)
    $proxy = $proxyType.GetProperty('Instance').GetValue($null, $null)
    $regUrl = $proxy.RegisterStream($srv.Url, '', 'test', '', '', [long]$srv.TotalSize, 'mkv', $null, $null)
    $probe = $proxy.ProbeStreamAsync($regUrl, [Threading.CancellationToken]::None).GetAwaiter().GetResult()
    Assert-True ($probe.Item1) 'LocalStreamProxy ProbeStreamAsync succeeds on mock range server'
    # Verify Baidu host caps concurrency to 3
    $bdReg = $proxy.RegisterStream('https://d.pcs.baidu.com/file/test.mkv', '', 'test', '', '', [long](4GB), 'mkv', $null, $null)
    $entriesField = $proxyType.GetField('_entries', [System.Reflection.BindingFlags]'NonPublic,Instance')
    $entries = $entriesField.GetValue($proxy)
    $bdToken = $proxyType.GetMethod('ExtractToken').Invoke($null, @($bdReg))
    $bdEntry = $entries[$bdToken]
    Assert-True ($bdEntry.ActiveConcurrency -eq 3 -and $bdEntry.PrefetchAhead -eq 24) 'LocalStreamProxy caps Baidu concurrency=3 and prefetchAhead=24'
    $proxy.UnregisterStream($bdReg)
    $proxy.UnregisterStream($regUrl)
    $srv.Dispose()

    # ==================== 7. Android Static Contract Parity Checks ====================
    $andRoot = Join-Path $repoRoot 'android-native\app\src\main\java\com\quarkbox\app'
    $andStore = [IO.File]::ReadAllText((Join-Path $andRoot 'data\AppStore.kt'), [Text.Encoding]::UTF8)
    $andSync = [IO.File]::ReadAllText((Join-Path $andRoot 'data\LibrarySyncService.kt'), [Text.Encoding]::UTF8)
    $andScan = [IO.File]::ReadAllText((Join-Path $andRoot 'data\LibraryScanner.kt'), [Text.Encoding]::UTF8)
    $andLib = [IO.File]::ReadAllText((Join-Path $andRoot 'ui\screens\LibraryScreens.kt'), [Text.Encoding]::UTF8)
    $andCard = [IO.File]::ReadAllText((Join-Path $andRoot 'ui\components\CinemaComponents.kt'), [Text.Encoding]::UTF8)
    $and115 = [IO.File]::ReadAllText((Join-Path $andRoot 'data\Netdisk115Client.kt'), [Text.Encoding]::UTF8)
    $andLogin = [IO.File]::ReadAllText((Join-Path $andRoot 'ui\screens\LoginDialog.kt'), [Text.Encoding]::UTF8)
    $andProxy = [IO.File]::ReadAllText((Join-Path $andRoot 'data\LocalStreamProxy.kt'), [Text.Encoding]::UTF8)
    $andBaidu = [IO.File]::ReadAllText((Join-Path $andRoot 'data\BaiduClient.kt'), [Text.Encoding]::UTF8)

    Assert-True ($andStore.Contains('fun removeMediaItems(') -and $andStore.Contains('deletedMediaItems') -and $andStore.Contains('deletedMediaFids')) 'Android AppStore has batch remove and media tombstones'
    Assert-True ($andSync.Contains('isMediaItemTombstoned') -and $andSync.Contains('cur.manualLocked && !parsed.manualLocked -> false')) 'Android LibrarySyncService enforces tombstones and manual lock protection'
    Assert-True ($andScan.Contains('deletedFids') -and $andScan.Contains('lockOwner')) 'Android LibraryScanner skips deleted FIDs and locks manual edits'
    Assert-True ($andLib.Contains('BatchRemoveActionBar') -and $andLib.Contains('onDeleteItems') -and $andCard.Contains('batchSelectMode')) 'Android UI implements long-press batch removal bar and card checkmarks'
    Assert-True ($and115.Contains('qrPollHttpClient') -and $and115.Contains('normalizeQrApp') -and $andLogin.Contains('alipaymini') -and $andLogin.Contains('QuarkClient.WEB_UA')) 'Android 115 login uses 45s poll client, multi-channel QR, and Chrome UA WebView'
    Assert-True ($andProxy.Contains('LinkedBlockingQueue') -and $andProxy.Contains('isBaiduHost') -and $andProxy.Contains('fut.get(remMs')) 'Android LocalStreamProxy decouples sink writes with bounded queue and timeout'
    Assert-True ($andBaidu.Contains('locatedownload') -and $andBaidu.Contains('EXTM3U') -and $andBaidu.Contains('adToken') -and $andBaidu.Contains('loginInfo')) 'Android BaiduClient has 3-tier direct link, raw #EXTM3U + adToken, and loginInfo fix'

    $andMain = [IO.File]::ReadAllText((Join-Path $andRoot 'MainActivity.kt'), [Text.Encoding]::UTF8)
    Assert-True ($andMain.Contains('.navigationBarsPadding()' + "`r`n" + '                .width(80.dp)') -or ($andMain -match 'NavigationRail\([\s\S]*?\.width\(80\.dp\)')) 'Android NavigationRail constrained to width(80.dp)'
    Assert-True ($andMain -match '\.padding\(horizontal\s*=\s*6\.dp\)\s*\.width\(68\.dp\)') 'Android NavigationRail design button uses width(68.dp) instead of fillMaxWidth()'
    Assert-True ($andCard.Contains('pagerState.layoutInfo.pageSize > 0')) 'Android HeroCarousel guards animateScrollToPage with pageSize > 0'

    # ==================== 8. Live-Probed 115 & Baidu Protocol Bug Fixes ====================
    $winBaidu = [IO.File]::ReadAllText((Join-Path $repoRoot 'native\BaiduClient.cs'), [Text.Encoding]::UTF8)
    $win115 = [IO.File]::ReadAllText((Join-Path $repoRoot 'native\Netdisk115Client.cs'), [Text.Encoding]::UTF8)
    $winPlayer = [IO.File]::ReadAllText((Join-Path $repoRoot 'native\PlayerOverlayWindow.cs'), [Text.Encoding]::UTF8)
    $winExt = [IO.File]::ReadAllText((Join-Path $repoRoot 'native\ExternalPlayerService.cs'), [Text.Encoding]::UTF8)
    $andPlayer = [IO.File]::ReadAllText((Join-Path $andRoot 'player\PlayerActivity.kt'), [Text.Encoding]::UTF8)

    Assert-True ($winBaidu.Contains('/v3/login/main/qrbdusslogin') -and -not $winBaidu.Contains('/v2/identity/auth/api/qrbdusslogin') -and $winBaidu.Contains('/v3/login/api/auth/')) 'Windows BaiduClient uses live v3 qrbdusslogin + v3 auth handshake'
    Assert-True ($andBaidu.Contains('/v3/login/main/qrbdusslogin') -and -not $andBaidu.Contains('/v2/api/qrbdusslogin') -and $andBaidu.Contains('/v3/login/api/auth/')) 'Android BaiduClient uses live v3 qrbdusslogin + v3 auth handshake'
    Assert-True ($andBaidu.Contains('qrPollHttpClient') -and $andBaidu.Contains('if (errno == 1)') -and $andBaidu.Contains('0 -> {')) 'Android BaiduClient handles long-poll errno=1 as waiting and status=0 token confirmation'
    Assert-True ($andBaidu.Contains('ctype.contains("text/html") || ctype.contains("application/json")')) 'Android BaiduClient probeFinalRedirect rejects HTML/JSON error pages'
    Assert-True ($andPlayer.Contains('MimeTypes.APPLICATION_M3U8') -and $andPlayer.Contains('/api/streaming')) 'Android PlayerActivity sets explicit APPLICATION_M3U8 MIME type for Baidu HLS'
    Assert-True ($win115.Contains('JsonHelper.List(vdict, "video_url")') -and $win115.Contains('vuRaw is string')) 'Windows Netdisk115Client parses video_url array without Object[] stringify bug'
    Assert-True ($winPlayer.Contains('string pc115 = !string.IsNullOrEmpty(_file.PickCode) ? _file.PickCode : _file.Fid;') -and $winExt.Contains('string pc115 = !string.IsNullOrEmpty(file.PickCode) ? file.PickCode : file.Fid;')) 'Windows player and external launcher prefer PickCode for cross-synced 115 files'
} finally {
    $env:LOCALAPPDATA = $origLocal
    Remove-Item -Recurse -Force -ErrorAction SilentlyContinue $tmpDir
}

Write-Host ""
Write-Host "V222 TESTS: $passed passed, $failed failed"
if ($failed -gt 0) { exit 1 }
exit 0
