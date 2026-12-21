$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$exeBytes = [System.IO.File]::ReadAllBytes((Join-Path $repoRoot 'release\QuarkBox-Native\QuarkBox.exe'))
[void][System.Reflection.Assembly]::Load($exeBytes)

$pass = 0
$fail = 0
function Assert-True($cond, $msg) {
    if ($cond) {
        $script:pass++
        Write-Host "[PASS] $msg" -ForegroundColor Green
    } else {
        $script:fail++
        Write-Host "[FAIL] $msg" -ForegroundColor Red
    }
}

# === PART 1: Issue #3 — 115 Control & Illegal Characters in Windows MediaParser ===
$mp = [QuarkBoxNative.MediaParser]
$bs8 = ([string][char]8) * 8
$nameMkv = "一代宗師.mkv" + $bs8 + "×8"
$nameMp4 = "某片.2023.1080p.mp4" + [char]8
$nameVob = "某片.VOB" + [char]8
$dirNewline = "合集" + [char]10 + "经典"
$dirPipe = "动作|科幻"

Assert-True ($mp::IsVideo($nameMkv) -eq $true) "IsVideo recognizes 一代宗師.mkv + 8x0x08 + ×8"
Assert-True ($mp::SafeGetExtension($nameMkv).ToLowerInvariant() -eq '.mkv') "SafeGetExtension extracts .mkv from dirty name"
Assert-True ($mp::SafeGetFileNameWithoutExtension($nameMkv) -eq '一代宗師') "SafeGetFileNameWithoutExtension extracts stem from dirty mkv"
Assert-True ($mp::IsVideo($nameMp4) -eq $true) "IsVideo recognizes 某片.2023.1080p.mp4 + 0x08"
Assert-True ($mp::IsVideo($nameVob) -eq $true) "IsVideo recognizes 某片.VOB + 0x08"
Assert-True ($mp::IsVideo($dirNewline) -eq $false) "IsVideo safely rejects dir containing 0x0A"
Assert-True ($mp::IsVideo($dirPipe) -eq $false) "IsVideo safely rejects dir containing |"
Assert-True ($mp::IsSubtitle("字幕.srt" + [char]8) -eq $true) "IsSubtitle recognizes dirty .srt"
Assert-True ($mp::IsPlayableDisc("原盘.iso" + [char]8) -eq $true) "IsPlayableDisc recognizes dirty .iso"
Assert-True ($mp::IsVideo("正常文件.mkv") -eq $true) "IsVideo normal .mkv no regression"
Assert-True ($mp::IsVideo("字幕.srt") -eq $false) "IsVideo rejects .srt"
Assert-True ($mp::IsVideo("") -eq $false) "IsVideo rejects empty string"

# GroupMedia with dirty names & dirty parent folder must not throw and must group movie properly
$videos = New-Object 'System.Collections.Generic.List[QuarkBoxNative.QuarkFileEntry]'
$subs = New-Object 'System.Collections.Generic.List[QuarkBoxNative.QuarkFileEntry]'
$vf = New-Object QuarkBoxNative.QuarkFileEntry
$vf.Provider = '115'
$vf.Fid = 'dirty_1'
$vf.Name = $nameMkv
$vf.Path = "/$dirNewline/$dirPipe/$nameMkv"
$vf.Size = 8589934592
$videos.Add($vf)

$sf = New-Object QuarkBoxNative.QuarkFileEntry
$sf.Provider = '115'
$sf.Fid = 'dirty_sub_1'
$sf.Name = "一代宗師.chs.ass" + [char]8
$sf.Path = "/$dirNewline/$dirPipe/一代宗師.chs.ass" + [char]8
$subs.Add($sf)

$grouped = $mp::GroupMedia($videos, $subs, '115片库')
Assert-True ($grouped.Count -eq 1) "GroupMedia groups dirty 115 movie without throwing (count=$($grouped.Count))"
Assert-True ($grouped[0].Files.Count -eq 1 -and $grouped[0].Files[0].Ext -eq 'mkv') "Grouped dirty movie keeps ext=mkv"
Assert-True ($grouped[0].Subtitles.Count -eq 1 -and $grouped[0].Subtitles[0].Ext -eq 'ass') "Grouped dirty subtitle keeps ext=ass"

# OnlineSubtitleService CleanFilenameForSubQuery must not throw on dirty filename
$cleanedQuery = [QuarkBoxNative.OnlineSubtitleService]::CleanFilenameForSubQuery($nameMp4)
Assert-True ($cleanedQuery -like '*2023*') "OnlineSubtitleService.CleanFilenameForSubQuery handles dirty mp4 name"

# === PART 2: Issue #2 — Android DTS Float Downmix & FfmpegAudioRenderer Guarantee ===
$androidRoot = Join-Path $repoRoot 'android-native\app\src\main\java\com\quarkbox\app'
$playerTxt = [IO.File]::ReadAllText((Join-Path $androidRoot 'player\PlayerActivity.kt'), [Text.Encoding]::UTF8)
$modelsTxt = [IO.File]::ReadAllText((Join-Path $androidRoot 'data\Models.kt'), [Text.Encoding]::UTF8)
$ktParserTxt = [IO.File]::ReadAllText((Join-Path $androidRoot 'data\MediaParser.kt'), [Text.Encoding]::UTF8)
$ktUpdateTxt = [IO.File]::ReadAllText((Join-Path $androidRoot 'data\UpdateService.kt'), [Text.Encoding]::UTF8)
$mainTxt = [IO.File]::ReadAllText((Join-Path $androidRoot 'MainActivity.kt'), [Text.Encoding]::UTF8)
$filePathsTxt = [IO.File]::ReadAllText((Join-Path $repoRoot 'android-native\app\src\main\res\xml\file_paths.xml'), [Text.Encoding]::UTF8)
$gradleTxt = [IO.File]::ReadAllText((Join-Path $repoRoot 'android-native\app\build.gradle.kts'), [Text.Encoding]::UTF8)

Assert-True ($modelsTxt.Contains('val stereoDownmix: Boolean = true')) "Android PlayerPrefs defaults stereoDownmix=true"
Assert-True ($modelsTxt.Contains('stereoDownmixUserSet')) "Android PlayerPrefs tracks stereoDownmixUserSet migration flag"
Assert-True ($playerTxt.Contains('C.ENCODING_PCM_FLOAT')) "Android StereoDownmixAudioProcessor handles ENCODING_PCM_FLOAT"
Assert-True ($playerTxt.Contains('androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer')) "Android PlayerActivity explicitly guarantees FfmpegAudioRenderer registration"
Assert-True ($playerTxt.Contains('setExceedAudioConstraintsIfNecessary(true)')) "Android ExoPlayer keeps multi-channel DTS audio tracks selectable"

# === PART 3: Issue #1 — Movable Embedded Text Subtitles (TV Isolated) ===
Assert-True ($playerTxt.Contains('canMoveEmbeddedSub') -and $playerTxt.Contains('DraggableSubtitleOverlayBox')) "Android supports dragging embedded text subtitles on phone/tablet"
Assert-True ($playerTxt.Contains('else if (!effectiveTvMode && hasEmbeddedTextCues)')) "Android hides embedded subtitle position controls on TV"
$winOverlayTxt = [IO.File]::ReadAllText((Join-Path $repoRoot 'native\PlayerOverlayWindow.cs'), [Text.Encoding]::UTF8)
Assert-True ($winOverlayTxt.Contains('if (external || anyActive)')) "Windows PlayerOverlayWindow exposes position tuning for embedded subtitles"

# === PART 4: Issue #3 Android MediaParser & Mirror In-App Updates ===
Assert-True ($ktParserTxt.Contains('stripBadNameChars') -and $ktParserTxt.Contains('findKnownExtIndex')) "Android MediaParser strips control chars and recovers known extensions"
Assert-True ($ktUpdateTxt.Contains('buildDownloadCandidates') -and $ktUpdateTxt.Contains('gh-proxy.com') -and $ktUpdateTxt.Contains('getPackageArchiveInfo')) "Android UpdateService supports mirror failover & APK validation"
Assert-True ($filePathsTxt.Contains('external-files-path') -and $filePathsTxt.Contains('ext_updates')) "Android file_paths.xml declares ext_updates"
Assert-True ($mainTxt.Contains('updateNeedPerm && pendingApk != null') -and $mainTxt.Contains('installApkIfPermitted(pendingApk)')) "Android MainActivity auto-resumes APK install after permission grant"
Assert-True ($gradleTxt.Contains('Refusing to build unsigned release APK')) "Android build.gradle.kts enforces release keystore signing"

$winUpdTxt = [IO.File]::ReadAllText((Join-Path $repoRoot 'native\UpdateService.cs'), [Text.Encoding]::UTF8)
Assert-True ($winUpdTxt.Contains('BuildDownloadCandidates') -and $winUpdTxt.Contains('IsValidZipArchive') -and $winUpdTxt.Contains('updater.log')) "Windows UpdateService supports mirror failover, ZIP verification & updater.log"

Write-Host "`nTotal: $pass passed, $fail failed"
if ($fail -gt 0) { exit 1 }
