param([string]$Src = "r2-after\logcat_after-r2.txt")
$base = "c:\Users\Administrator\Documents\Qoder\2026-09-19\ae672c2c\redtv-tv\docs\superpowers\specs\evidence\2026-11-05-shortfix-device"
$map  = "c:\Users\Administrator\Documents\Qoder\2026-09-19\ae672c2c\redtv-tv\release\mapping\mapping-0.4.79-offline.txt"
$srcFile = Join-Path $base $Src

# ART prints frames as: at <ret> <cls>.<m>(<args>) (<file>:<line>)
# ReTrace wants the JVM form:  at <cls>.<m>(<file>:<line>)
$lines = Get-Content $srcFile -Encoding UTF8
$frames = @($lines | Where-Object { $_ -match '^I/com\.redtv\.tv\(\s*\d+\):\s+at\s' } | ForEach-Object {
    $s = $_ -replace '^I/com\.redtv\.tv\(\s*\d+\):\s+at\s+', ''
    if ($s -match '^\S+\s+([\w\.$]+)\.([\w<>$]+)\(.*\)\s*\(([^)]*)\)\s*$') {
        "at $($matches[1]).$($matches[2])($($matches[3]))"
    }
} | Where-Object { $_ })

"source          = $Src"
"normalized frames = $($frames.Count)"
$body = @("java.lang.NoClassDefFoundError: Failed resolution of: Landroid/telephony/TelephonyCallback;") +
    $frames | Select-Object -First 14
$inFile = Join-Path $base "retrace-input.txt"
$outFile = Join-Path $base "retrace-output.txt"
$body -join "`r`n" | Out-File -FilePath $inFile -Encoding ascii

$retrace = "C:\Users\Administrator\AppData\Local\Android\Sdk\cmdline-tools\latest\bin\retrace.bat"
& $retrace $map $inFile > $outFile 2>&1
"retrace exit=$LASTEXITCODE"
"--- INPUT (obfuscated) ---"; Get-Content $inFile
"--- OUTPUT (retraced) ---"; Get-Content $outFile
