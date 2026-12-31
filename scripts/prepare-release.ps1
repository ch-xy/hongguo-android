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
### 首页布局修正
- 修复首页推荐舞台下方 5 个操作按钮（观看正片 / 剧集详情 / 静音 / 多看这类 / 不感兴趣）显示不全、下半部分被裁切的问题。
- 重新平衡首页纵向布局：收紧首页上下留白、区块间距、标题与简介行高，保留可完整显示三行剧名的选片轨，使舞台、操作按钮与选片轨完整显示在一屏内。

### 更新地址说明
- 在线更新地址为 https://github.com/ch-xy/hongguo-android ，检查更新、下载与安装均从本仓库 Release 获取。
- 正式版更新清单：https://github.com/ch-xy/hongguo-android/releases/latest/download/update.json
- “我的 → 关于软件 → 开源项目与发布页”展示并打开 ch-xy/hongguo-android。
- 本版本沿用同一签名，可直接覆盖安装 v0.9.4.3 及更早同签名版本。

### 排行榜与新剧
- 电视版侧栏在“首页”与“发现”之间新增“排行榜”“新剧”入口。
- 排行榜支持全部 / 漫剧 / 真人剧 / AI 剧分类、子榜、筛选与自动分页，剧集可进入详情并正常播放。
- 新剧包含“新剧推荐”（全部 / 男频 / 女频）和“上新日历”（按日期查看上新安排）；不提供任何预约按钮。
- 未上映剧集点击后提示“《剧名》还未上映，上映时间：…”，已上映剧集可直接进入播放。

### 界面与播放
- 首页删除右下角操作提示，提示内容合并到选片轨右上角。
- 增加下方选片轨高度，剧集名称最多显示三行，完整显示不再被截断。
- 播放页左下角“播放 / 上一集 / 下一集 / 选集”四个按钮整体右移 10px，间距、样式与交互不变。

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
