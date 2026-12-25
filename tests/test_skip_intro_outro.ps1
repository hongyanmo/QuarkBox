$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
[void][System.Reflection.Assembly]::Load([System.IO.File]::ReadAllBytes((Join-Path $repoRoot 'release\QuarkBox-Native\QuarkBox.exe')))
Add-Type -AssemblyName System.Web.Extensions

function Assert-True($cond, $msg) {
    if (-not $cond) { throw "ASSERTION FAILED: $msg" }
    Write-Host "[PASS] $msg" -ForegroundColor Green
}

# === PART 1: SkipIntroHelper 3-Tier Resolution Tests ===
$emptyChapters = New-Object 'System.Collections.Generic.List[QuarkBoxNative.VideoChapter]'

# 1. TV series with default durations (90s intro / 120s outro)
$planTv = [QuarkBoxNative.SkipIntroHelper]::ResolvePlan(2700, $true, $null, $emptyChapters, 90, 120)
Assert-True ($planTv.IntroSource -eq 'default' -and $planTv.IntroEndSec -eq 90) "TV series uses global default intro (90s)"
Assert-True ($planTv.OutroSource -eq 'default' -and $planTv.OutroStartSec -eq 2580 -and $planTv.OutroDurationSec -eq 120) "TV series uses global default outro (120s)"
Assert-True ($planTv.AllowAutoSkipIntro -and $planTv.AllowAutoSkipOutro) "TV series allows auto-skip with global defaults"

# 2. Movie safety guard: no chapter & no custom rule => AllowAutoSkipIntro/Outro = false, manual prompt allowed
$planMovie = [QuarkBoxNative.SkipIntroHelper]::ResolvePlan(7200, $false, $null, $emptyChapters, 90, 120)
Assert-True ($planMovie.IntroSource -eq 'default' -and $planMovie.IntroEndSec -eq 90) "Movie resolves global default intro for manual prompt"
Assert-True (-not $planMovie.AllowAutoSkipIntro -and -not $planMovie.AllowAutoSkipOutro) "Movie safety guard blocks blind auto-skip without chapter/custom rule"
Assert-True ([QuarkBoxNative.SkipIntroHelper]::ShouldShowIntroPrompt($true, $true, $planMovie, $false, $false, 5, 7200)) "Movie still shows manual intro prompt when autoSkip enabled"
Assert-True (-not [QuarkBoxNative.SkipIntroHelper]::ShouldAutoSkipIntro($true, $planMovie, $false, $false, 5, 7200)) "Movie does NOT auto-skip without chapter/custom rule"

# 3. Per-media custom rule overrides chapters and defaults (including 0 = explicit disable)
$chList = [QuarkBoxNative.SkipIntroHelper]::ParseMpvChaptersJson('[{"title":"Prologue","time":0},{"title":"OP","time":15},{"title":"Part A","time":105},{"title":"ED","time":1320}]', 1440)
Assert-True ($chList.Count -eq 4) "ParseMpvChaptersJson parses 4 chapters"
Assert-True ($chList[1].EndSec -eq 105) "Chapter end time computed from next chapter start"

$planCh = [QuarkBoxNative.SkipIntroHelper]::ResolvePlan(1440, $false, $null, $chList, 90, 120)
Assert-True ($planCh.IntroSource -eq 'chapter' -and $planCh.IntroStartSec -eq 15 -and $planCh.IntroEndSec -eq 105) "Named OP chapter detected (15s-105s)"
Assert-True ($planCh.OutroSource -eq 'chapter' -and $planCh.OutroStartSec -eq 1320 -and $planCh.OutroDurationSec -eq 120) "Named ED chapter detected (1320s-1440s)"
Assert-True ($planCh.AllowAutoSkipIntro -and $planCh.AllowAutoSkipOutro) "Movie with explicit chapters allows auto-skip"

$customOverride = New-Object QuarkBoxNative.MediaSkipRule
$customOverride.IntroSec = 65
$customOverride.OutroSec = 0
$planCustom = [QuarkBoxNative.SkipIntroHelper]::ResolvePlan(1440, $false, $customOverride, $chList, 90, 120)
Assert-True ($planCustom.IntroSource -eq 'custom' -and $planCustom.IntroEndSec -eq 65) "Custom rule overrides chapter intro (65s)"
Assert-True ($planCustom.OutroSource -eq 'none' -and $planCustom.OutroStartSec -eq 0) "Custom rule OutroSec=0 explicitly disables outro"
Assert-True ($planCustom.AllowAutoSkipIntro) "Movie with custom intro allows auto-skip"

# 4. Unnamed anime chapter heuristic (85-105s chapter 0 or 1)
$animeCh = [QuarkBoxNative.SkipIntroHelper]::ParseMpvChaptersJson('[{"title":"Chapter 1","time":0},{"title":"Chapter 2","time":90},{"title":"Chapter 3","time":700},{"title":"Chapter 4","time":1320}]', 1440)
$planAnime = [QuarkBoxNative.SkipIntroHelper]::ResolvePlan(1440, $true, $null, $animeCh, 120, 120)
Assert-True ($planAnime.IntroSource -eq 'chapter' -and $planAnime.IntroStartSec -eq 0 -and $planAnime.IntroEndSec -eq 90) "Unnamed 90s series chapter triggers anime intro heuristic"

# 5. Short video sanity guard
$planShort = [QuarkBoxNative.SkipIntroHelper]::ResolvePlan(180, $true, $null, $emptyChapters, 90, 120)
Assert-True ($planShort.IntroSource -eq 'none' -and $planShort.OutroSource -eq 'none') "Short 3-minute clip safely disables intro/outro skip"

# 6. Anti-loop guards
Assert-True (-not [QuarkBoxNative.SkipIntroHelper]::ShouldAutoSkipIntro($true, $planTv, $false, $true, 10, 2700)) "startedPastIntro blocks auto-skip after rewinding"
Assert-True (-not [QuarkBoxNative.SkipIntroHelper]::ShouldShowIntroPrompt($true, $false, $planTv, $false, $true, 10, 2700)) "startedPastIntro blocks manual prompt after rewinding"
Assert-True (-not [QuarkBoxNative.SkipIntroHelper]::ShouldAutoSkipIntro($true, $planTv, $true, $false, 10, 2700)) "introHandled blocks duplicate auto-skip"
Assert-True ([QuarkBoxNative.SkipIntroHelper]::ShouldAutoSkipIntro($true, $planTv, $false, $false, 10, 2700)) "Fresh TV episode auto-skips inside intro range"
Assert-True ([QuarkBoxNative.SkipIntroHelper]::ShouldTriggerOutro($true, $true, $true, $planTv, $false, 2600, 2700)) "Outro triggers when hasNextEpisode=true"
Assert-True (-not [QuarkBoxNative.SkipIntroHelper]::ShouldTriggerOutro($true, $true, $false, $planTv, $false, 2600, 2700)) "Outro suppressed when hasNextEpisode=false"

# === PART 2: AppStore Persistence & LibrarySyncService LWW Merge ===
$store = New-Object QuarkBoxNative.AppStore
$origPrompt = $store.Config.SkipIntroPrompt
$origAuto = $store.Config.AutoSkipIntroOutro
$origDefIn = $store.Config.DefaultIntroSeconds
$origDefOut = $store.Config.DefaultOutroSeconds
$origRulesCount = if ($store.Config.MediaSkipRules) { $store.Config.MediaSkipRules.Count } else { 0 }

$testId = '__skip_test_item_' + [Guid]::NewGuid().ToString('N').Substring(0, 8)
try {
    $store.SetMediaSkipRule($testId, 77, 133)
    $r = $store.GetMediaSkipRule($testId)
    Assert-True ($r -ne $null -and $r.IntroSec -eq 77 -and $r.OutroSec -eq 133) "AppStore.SetMediaSkipRule / GetMediaSkipRule works"

    $exportedJson = [QuarkBoxNative.LibrarySyncService]::BuildExportJson($store)
    Assert-True ($exportedJson -match '"mediaSkipRules"' -and $exportedJson -match $testId) "LibrarySyncService exports mediaSkipRules"

    # Import newer rule => wins; import older rule => ignored
    $nowMs = [QuarkBoxNative.JsonHelper]::NowMs()
    $newerJson = '{"schema":2,"mediaSkipRules":{"' + $testId + '":{"introSec":88,"outroSec":144,"updatedAt":' + ($nowMs + 60000) + '}}}'
    [void][QuarkBoxNative.LibrarySyncService]::ImportFromJson($store, $newerJson)
    $r2 = $store.GetMediaSkipRule($testId)
    Assert-True ($r2 -ne $null -and $r2.IntroSec -eq 88 -and $r2.OutroSec -eq 144) "LibrarySyncService LWW merge accepts newer rule"

    $olderJson = '{"schema":2,"mediaSkipRules":{"' + $testId + '":{"introSec":12,"outroSec":12,"updatedAt":' + ($nowMs - 60000) + '}}}'
    [void][QuarkBoxNative.LibrarySyncService]::ImportFromJson($store, $olderJson)
    $r3 = $store.GetMediaSkipRule($testId)
    Assert-True ($r3 -ne $null -and $r3.IntroSec -eq 88 -and $r3.OutroSec -eq 144) "LibrarySyncService LWW merge rejects older rule"

    $store.ClearMediaSkipRule($testId)
    Assert-True ($store.GetMediaSkipRule($testId) -eq $null) "AppStore.ClearMediaSkipRule removes test entry"
}
finally {
    $store.Config.SkipIntroPrompt = $origPrompt
    $store.Config.AutoSkipIntroOutro = $origAuto
    $store.Config.DefaultIntroSeconds = $origDefIn
    $store.Config.DefaultOutroSeconds = $origDefOut
    $store.ClearMediaSkipRule($testId)
    $store.SaveConfig()
}

# === PART 3: Static Multi-Platform Checks ===
$checks = @(
    @{ File = 'native\MpvNative.cs'; Pattern = 'public List<VideoChapter> GetChapters\(\)'; Desc = 'Windows MpvNative exposes GetChapters()' },
    @{ File = 'native\MainViews.cs'; Pattern = '跳过片头片尾与播放偏好'; Desc = 'Windows Settings includes skip intro/outro card' },
    @{ File = 'native\PlayerOverlayWindow.cs'; Pattern = '是否跳过片头？'; Desc = 'Windows PlayerOverlayWindow includes bottom-left skip prompt' },
    @{ File = 'native\PlayerOverlayWindow.cs'; Pattern = 'case Key\.S:'; Desc = 'Windows PlayerOverlayWindow wires S hotkey to skip' },
    @{ File = 'native\PlayerOverlayWindow.cs'; Pattern = 'AddSkipSettingsSection'; Desc = 'Windows player settings popup exposes skip controls' },
    @{ File = 'android-native\app\src\main\java\com\quarkbox\app\data\Models.kt'; Pattern = 'data class MediaSkipRule'; Desc = 'Android Models.kt defines MediaSkipRule' },
    @{ File = 'android-native\app\src\main\java\com\quarkbox\app\data\Models.kt'; Pattern = 'autoSkipIntroOutro'; Desc = 'Android PlayerPrefs includes autoSkipIntroOutro' },
    @{ File = 'android-native\app\src\main\java\com\quarkbox\app\data\SkipIntroHelper.kt'; Pattern = 'object SkipIntroHelper'; Desc = 'Android defines SkipIntroHelper' },
    @{ File = 'android-native\app\src\main\java\com\quarkbox\app\ui\screens\LibraryScreens.kt'; Pattern = '自动跳过片头片尾'; Desc = 'Android SettingsScreen includes auto-skip toggle' },
    @{ File = 'android-native\app\src\main\java\com\quarkbox\app\player\PlayerActivity.kt'; Pattern = 'ChapterFrame'; Desc = 'Android PlayerActivity reads ID3 ChapterFrame metadata' },
    @{ File = 'android-native\app\src\main\java\com\quarkbox\app\player\PlayerActivity.kt'; Pattern = '是否跳过片头？'; Desc = 'Android PlayerActivity renders bottom-left skip prompt' },
    @{ File = 'android-native\app\src\main\java\com\quarkbox\app\player\PlayerActivity.kt'; Pattern = '跳过片头片尾'; Desc = 'Android player settings drawer includes skip controls' }
)

foreach ($c in $checks) {
    $full = Join-Path $repoRoot $c.File
    $txt = [System.IO.File]::ReadAllText($full, [System.Text.Encoding]::UTF8)
    Assert-True ($txt -match $c.Pattern) $c.Desc
}

Write-Host "[ALL PASS] test_skip_intro_outro.ps1" -ForegroundColor Green
