param(
    [Parameter(Mandatory=$true)][string]$OutDir,
    [Parameter(Mandatory=$true)][string]$Label,
    [int]$DownCount = 6,
    [int]$EnterCount = 4
)
$adb = "D:\LDPlayer9\adb.exe"
$dev = "emulator-5554"
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

function Dump-Logcat {
    param([string[]]$Tail, [string]$File)
    $argv = @('-s', $dev, 'logcat', '-d') + $Tail
    $p = Start-Process -FilePath $adb -ArgumentList $argv -NoNewWindow -Wait -PassThru `
        -RedirectStandardOutput $File
    return $p.ExitCode
}

& $adb -s $dev shell am force-stop com.redtv.tv | Out-Null
Start-Sleep -Seconds 2
& $adb -s $dev logcat -c | Out-Null

& $adb -s $dev shell monkey -p com.redtv.tv -c android.intent.category.LAUNCHER 1 2>&1 | Out-Null
Start-Sleep -Seconds 12
$appPid = (& $adb -s $dev shell pidof com.redtv.tv).Trim()
Start-Sleep -Seconds 6

for ($i = 0; $i -lt $DownCount; $i++) { & $adb -s $dev shell input keyevent 20 | Out-Null; Start-Sleep -Milliseconds 500 }
for ($i = 0; $i -lt $EnterCount; $i++) {
    & $adb -s $dev shell input keyevent 23 | Out-Null; Start-Sleep -Seconds 2
    & $adb -s $dev shell input keyevent 4  | Out-Null; Start-Sleep -Seconds 2
}

$ts = (Get-Date).ToString("HHmmss")
& $adb -s $dev exec-out screencap -p > "$OutDir\screen_$Label_$ts.png"

# 原始字节落盘，避免 PowerShell 按控制台码页重编码毁掉中文片名
Dump-Logcat -Tail @('--pid', $appPid, '-v', 'brief') -File "$OutDir\logcat_$Label.txt"
Dump-Logcat -Tail @('-s', 'ActivityManager:*') -File "$OutDir\am_$Label.txt"

# 与 analyze.ps1 保持一致的框架噪声 tag 名单
$noise = @('libnb','nativebridge','houdini','Zygote','chatty','Choreographer','RenderThread',
           'OpenGLRenderer','EGL_emulation','HostConnection','vndksupport','ProfileInstaller',
           'libnativeloader','NetworkSecurityConfig','com.redtv.tv','ConfigStore','WM-Schedulers',
           'WM-PackageManagerHelper','WM-SystemJobService','WM-WorkerWrapper','WM-NetworkObserver',
           'HMIE','HYPUS','InsetsController','ImeTracker','System.err','art','Linker','crashdump_x86_64')

$lines = Get-Content "$OutDir\logcat_$Label.txt" -Encoding UTF8
$app = @(); $total = @{V=0;D=0;I=0;W=0;E=0}
foreach ($l in $lines) {
    if ($l -match '^([VDIWEFA])/([^ (]*)\(') {
        $lv = $matches[1]; $tag = $matches[2]
        if ($total.ContainsKey($lv)) { $total[$lv] = [int]$total[$lv] + 1 }
        if (($lv -eq 'V' -or $lv -eq 'D' -or $lv -eq 'I') -and ($noise -notcontains $tag)) { $app += $l }
    }
}

$am = Get-Content "$OutDir\am_$Label.txt" -Encoding UTF8
$disp = ($am | Select-String 'Displayed com.redtv.tv').Line
$anr = @($am | Select-String 'ANR in |Reason:').Count

$report = @(
"=== $Label  轮次时刻 $((Get-Date).ToString('yyyy-MM-dd_HH:mm:ss'))  pid=$appPid ===",
"logcat 总行数 = $($lines.Count)",
"级别计数 V=$($total['V']) D=$($total['D']) I=$($total['I']) W=$($total['W']) E=$($total['E'])",
"本 app 业务 tag 的 V/D/I 行数 = $($app.Count)",
"冷启动 Displayed: $disp",
"ANR 记录条数 = $anr",
"--- 业务 tag 分布 ---"
)
$report += ($app | ForEach-Object { if ($_ -match '^([VDI])/([^ (]*)\(') { "$($matches[1])|$($matches[2])" } } |
    Group-Object | Sort-Object Count -Descending | ForEach-Object { "  $($_.Count)`t$($_.Name)" })
$report += "--- 业务 V/D/I 明细 ---"
$report += ($app | ForEach-Object { "  $_" })

$report -join "`r`n" | Out-File -FilePath "$OutDir\summary_$Label.txt" -Encoding utf8
Write-Output "ROUND $Label  appTagVDI=$($app.Count)  Displayed=$disp  ANR=$anr"
