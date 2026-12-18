# Windows version of provision.sh. From PowerShell:
#   $env:KIOSK_SERVER_URL="https://cbc-kiosk.fly.dev"; $env:KIOSK_KEY="xxxx"
#   .\provision.ps1 -Apk .\app-release.apk [-List .\tvs.txt]
param(
  [Parameter(Mandatory = $true)][string]$Apk,
  [string]$List = (Join-Path $PSScriptRoot "tvs.txt")
)
$Pkg = "org.cinemabaptist.kiosk"
$Server = $env:KIOSK_SERVER_URL
$Key = $env:KIOSK_KEY
if (-not (Test-Path $Apk)) { throw "APK not found: $Apk" }
if (-not (Test-Path $List)) { throw "TV list not found: $List (copy tvs.example.txt to tvs.txt)" }
if (-not (Get-Command adb -ErrorAction SilentlyContinue)) { throw "adb not found. Install Android platform-tools and add it to PATH." }

$ok = @(); $bad = @()
foreach ($line in Get-Content $List) {
  $line = $line.Trim()
  if (-not $line -or $line.StartsWith("#")) { continue }
  $parts = $line -split "\s+", 2
  $ip = $parts[0]; $name = if ($parts.Count -gt 1) { $parts[1] } else { "TV $ip" }
  $t = "${ip}:5555"
  Write-Host "== $name ($t)"
  adb connect $t | Out-Null
  adb -s $t wait-for-device shell true 2>$null
  if ($LASTEXITCODE -ne 0) { Write-Host "   cannot reach (ADB debugging on? prompt accepted on the TV?)"; $bad += $name; continue }
  $res = adb -s $t install -r -g $Apk | Select-Object -Last 1
  if ($res -notmatch "Success") { Write-Host "   install failed: $res"; $bad += $name; continue }
  adb -s $t shell appops set $Pkg SYSTEM_ALERT_WINDOW allow
  adb -s $t shell dumpsys deviceidle whitelist +$Pkg | Out-Null
  $a = @("shell", "am", "broadcast", "-a", "$Pkg.CONFIGURE", "-n", "$Pkg/.ConfigReceiver",
         "--es", "device_name", "'$name'", "--ez", "enforce", "true", "--ez", "resume", "true")
  if ($Server) { $a += @("--es", "server_url", $Server) }
  if ($Key) { $a += @("--es", "kiosk_key", $Key) }
  adb -s $t @a | Out-Null
  adb -s $t shell am start -n "$Pkg/.KioskActivity" | Out-Null
  Write-Host "   done"; $ok += $name
}
Write-Host ""
Write-Host "Installed: $($ok.Count)  $($ok -join ', ')"
if ($bad.Count) { Write-Host "Failed:    $($bad.Count)  $($bad -join ', ')"; exit 1 }
