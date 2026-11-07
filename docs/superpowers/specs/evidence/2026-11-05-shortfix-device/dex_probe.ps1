param([Parameter(Mandatory=$true)][string]$Apk, [Parameter(Mandatory=$true)][string]$RawOut)
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead([IO.Path]::GetFullPath($Apk))
$e = $zip.Entries | Where-Object { $_.FullName -eq 'classes.dex' } | Select-Object -First 1
$tmp = Join-Path $env:TEMP ('dd_' + [IO.Path]::GetRandomFileName() + '.dex')
[IO.Compression.ZipFileExtensions]::ExtractToFile($e, $tmp, $true)
$zip.Dispose()
$exe = "C:\Users\Administrator\AppData\Local\Android\Sdk\build-tools\36.0.0\dexdump.exe"
Start-Process -FilePath $exe -ArgumentList @('-d', $tmp) -NoNewWindow -Wait -RedirectStandardOutput $RawOut
Remove-Item $tmp -Force
"raw bytes = $((Get-Item $RawOut).Length)"
"--- lines containing 'Log' + util (first 6) ---"
Get-Content $RawOut | Select-String -Pattern 'util/Log' | Select-Object -First 6 | ForEach-Object { $_.Line }
"--- count ---"
"util/Log lines  = $(@(Get-Content $RawOut | Select-String -Pattern 'util/Log').Count)"
"Log;. lines     = $(@(Get-Content $RawOut | Select-String -Pattern 'Log;\.').Count)"
