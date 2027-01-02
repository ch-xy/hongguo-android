param(
    [string]$Apk = 'app/build/outputs/apk/release/app-release.apk',
    [string]$OutputDirectory = '../dist',
    [string]$Repository = 'ch-xy/hongguo-android'
)
$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot -Parent
Push-Location $project
try {
    $apkPath = (Resolve-Path -LiteralPath $Apk).Path
    $sdk = $env:ANDROID_HOME
    if (-not $sdk) { throw 'Set ANDROID_HOME to the Android SDK directory.' }
    $buildTools = Join-Path $sdk 'build-tools/36.0.0'
    if (-not (Test-Path -LiteralPath $buildTools)) {
        $latest = Get-ChildItem -LiteralPath (Join-Path $sdk 'build-tools') -Directory | Sort-Object Name -Descending | Select-Object -First 1
        if (-not $latest) { throw 'No Android build-tools installed.' }
        $buildTools = $latest.FullName
    }
    # Build Tools ship aapt.exe / apksigner.bat on Windows and aapt / apksigner on macOS and Linux.
    $onWindows = $PSVersionTable.PSEdition -eq 'Desktop' -or $IsWindows
    $aapt = Join-Path $buildTools ($(if ($onWindows) { 'aapt.exe' } else { 'aapt' }))
    $apksigner = Join-Path $buildTools ($(if ($onWindows) { 'apksigner.bat' } else { 'apksigner' }))
    $badging = (& $aapt dump badging $apkPath) -join "`n"
    if ($LASTEXITCODE -ne 0) { throw 'Cannot inspect APK.' }
    if ($badging -notmatch "package: name='com.hongguo.android' versionCode='(\d+)' versionName='([^']+)'") {
        throw 'Unexpected application ID or APK metadata.'
    }
    $code = [long]$Matches[1]
    $version = $Matches[2]
    if ($badging -match '(?m)^application-debuggable') {
        throw 'Refusing to publish a debuggable APK. Use the distribution Release build.'
    }
    if ($version -cnotmatch '^\d+\.\d+\.\d+(\.\d+)?(-beta\.[1-9][0-9]*)?$') {
        throw 'Use a numeric release version or add a suffix such as -beta.1.'
    }
    if ($badging -notmatch "sdkVersion:'(\d+)'") { throw 'Missing minSdk.' }
    $minimum = [int]$Matches[1]
    $signature = (& $apksigner verify --print-certs $apkPath) -join "`n"
    if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }
    $expected = (Get-Content release-signing.sha256 -Raw).Trim().ToLowerInvariant()
    if ($signature -notmatch 'Signer #1 certificate SHA-256 digest: ([0-9a-fA-F]{64})' -or $Matches[1].ToLowerInvariant() -ne $expected) {
        throw 'Signing certificate differs from the existing installation.'
    }
    & git diff --exit-code HEAD --quiet
    if ($LASTEXITCODE -ne 0) { throw 'Commit source changes before preparing the matching source archive.' }
    $untracked = & git ls-files --others --exclude-standard
    if ($untracked) { throw 'Untracked source files must be reviewed and committed first.' }
    $null = New-Item -ItemType Directory -Force -Path $OutputDirectory
    $output = (Resolve-Path -LiteralPath $OutputDirectory).Path
    $apkName = "hongguo-android-$version.apk"
    $sourceName = "hongguo-android-$version-source.zip"
    Copy-Item -LiteralPath $apkPath -Destination (Join-Path $output $apkName)
    & git archive --format=zip "--prefix=hongguo-android-$version/" "--output=$(Join-Path $output $sourceName)" HEAD
    if ($LASTEXITCODE -ne 0) { throw 'Source archive failed.' }
    $manifest = [ordered]@{
        schemaVersion = 1
        applicationId = 'com.hongguo.android'
        versionCode = $code
        versionName = $version
        apkUrl = "https://github.com/$Repository/releases/download/v$version/$apkName"
        sha256 = (Get-FileHash -LiteralPath (Join-Path $output $apkName) -Algorithm SHA256).Hash.ToLowerInvariant()
        sizeBytes = (Get-Item -LiteralPath (Join-Path $output $apkName)).Length
        minSdk = $minimum
        notes = @'
### 电视端详情与选集交互完善
- 详情页与选集面板每组剧集由 20 集调整为 30 集；详情页的季选择器移动到分组条上方。
- 选集面板将季选择器移到面板顶部，“上一组 / 下一组”新增方向箭头；翻到第一组或最后一组时焦点自动落在组内对应剧集，浏览更顺手。
- 详情页“观看正片”主按钮聚焦时不再缩放，界面更稳定。

### 排行榜与上新日历分层返回
- 排行榜新增分层返回：剧集卡片 → 子榜标签 → 顶部分类标签，逐层返回。
- 上新日历同样支持剧集行 → 日期标签 → 顶部标签的分层返回；切换日期后列表自动回到顶部。

### 剧集卡片统一展示
- 剧集卡片徽章统一：“全 N 集”显示在封面左上角，排行榜名次与“移除”标记统一在右上角；片单卡片改用左下角状态标签（“第 N 集 · 进度” / “未观看”）。
- 卡片副标题仅在需要时显示；首页选片轨标题改为“精选剧集”。

### 更新地址与说明
- 在线更新地址：https://github.com/ch-xy/hongguo-android ，正式版更新清单：https://github.com/ch-xy/hongguo-android/releases/latest/download/update.json
- 本版本沿用同一签名，可直接覆盖安装 v0.9.4.8 及更早同签名版本。
- 排行榜、新剧、左侧菜单交互、更新下载超时延长等既有功能保持不变。

### 说明
- 手机版及其他页面功能保持不变。
'@
        publishedAt = [DateTime]::UtcNow.ToString('yyyy-MM-ddTHH:mm:ssZ')
    }
    $utf8 = New-Object System.Text.UTF8Encoding($false)
    [IO.File]::WriteAllText((Join-Path $output 'update.json'), ($manifest | ConvertTo-Json -Depth 4) + "`n", $utf8)
    $sums = foreach ($name in @($apkName, $sourceName, 'update.json')) {
        $hash = (Get-FileHash -LiteralPath (Join-Path $output $name) -Algorithm SHA256).Hash.ToLowerInvariant()
        "$hash  $name"
    }
    [IO.File]::WriteAllText((Join-Path $output "SHA256SUMS-$version.txt"), ($sums -join "`n") + "`n", $utf8)
    [pscustomobject]$manifest | Select-Object versionCode, versionName, sizeBytes, sha256
    Write-Output "Release assets prepared in $output"
} finally { Pop-Location }
