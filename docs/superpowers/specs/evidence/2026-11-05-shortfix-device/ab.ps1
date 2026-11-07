$base = "c:\Users\Administrator\Documents\Qoder\2026-09-19\ae672c2c\redtv-tv\docs\superpowers\specs\evidence\2026-11-05-shortfix-device"
$noise = @('libnb','nativebridge','houdini','Zygote','chatty','Choreographer','RenderThread',
           'OpenGLRenderer','EGL_emulation','HostConnection','vndksupport','ProfileInstaller',
           'libnativeloader','NetworkSecurityConfig','com.redtv.tv','ConfigStore','WM-Schedulers',
           'WM-PackageManagerHelper','WM-SystemJobService','WM-WorkerWrapper','WM-NetworkObserver',
           'HMIE','HYPUS','InsetsController','ImeTracker','System.err','art','Linker','crashdump_x86_64')

# U+300A = title mark bracket used around every movie name print
$LB = [string][char]0x300A

foreach ($item in @(@{f='r1-before\logcat-before-full.txt'; enc='Default'; tag='BEFORE (old ship pkg)'},
                    @{f='r2-after\logcat_after-r2.txt';      enc='UTF8';   tag='AFTER  (fixed pkg)'})) {
    $f = Join-Path $base $item.f
    if (-not (Test-Path $f)) { "SKIP $($item.f)"; continue }
    $lines = Get-Content $f -Encoding $item.enc
    $app = @()
    foreach ($l in $lines) {
        if ($l -match '^([VDI])/([^ (]*)\(') {
            if ($noise -notcontains $matches[2]) { $app += $l }
        }
    }
    "=== $($item.tag)  [$($item.f)] ==="
    "  app-business V/D/I lines = $($app.Count)"
    $app | ForEach-Object { if ($_ -match '^([VDI])/([^ (]*)\(') { "$($matches[1])|$($matches[2])" } } |
        Group-Object | Sort-Object Count -Descending | ForEach-Object { "    $($_.Count)`t$($_.Name)" }
    $titles = @($lines | Where-Object { $_.Contains($LB) })
    "  lines containing title-bracket = $($titles.Count)"
    $titles | Select-Object -First 6 | ForEach-Object { "     $_" }
    $warn = @($lines | Where-Object { $_ -match '^W/AppDatabase' })
    "  main-thread getDatabase warning lines = $($warn.Count)"
    $warn | ForEach-Object { "     $_" }
    ""
}
