# M2 acceptance test: how often does the trigger bubble long-press actually fire?
#
# Brief M2 acceptance: "long-press fires reliably in 20/20 attempts over at least three
# different third-party apps."
#
# Why this script exists rather than a logcat grep:
#   The reference device runs OriginOS 6 with persist.sys.vivolog.state=off and silently drops
#   app-level logcat output. A Log.i from the app never reaches 'adb logcat', while a log written
#   by the adb shell itself does arrive. So the app also appends every trigger to
#   files/trigger_events.log in app-private storage, which is read back here with 'run-as'.
#
# The bubble's on-screen position is re-read from dumpsys for every app, because the window is
# inset by the status bar and that inset differs between normal and immersive apps.
#
# ASCII only on purpose: this is a Windows PowerShell 5.1 script and non-ASCII characters in a
# .ps1 are decoded as GBK by that shell.

param(
    [string]$Adb = "C:\Users\zyc\AppData\Local\Android\Sdk\platform-tools\adb.exe",
    [string]$Package = "com.screenlens",
    [int]$Presses = 20,
    [int]$PressMs = 550,
    [int]$GapMs = 800,
    # Seconds to let a freshly launched app settle. 6s was measurably too short: the first run
    # against com.quark.browser lost 4 of 20 presses while the app was still starting, and the
    # same app scored 20/20 twice in a row at 8s. The trigger is not the variable here.
    [int]$SettleSeconds = 9,
    [string[]]$Packages = @("com.android.chrome", "com.tencent.mm", "com.quark.browser")
)

function Get-BubbleCenter {
    param([string]$AdbExe)
    $dump = & $AdbExe shell dumpsys window windows 2>&1
    $lines = $dump -split "`n"
    for ($i = 0; $i -lt $lines.Count; $i++) {
        if ($lines[$i] -match 'type=2038') {
            $limit = [Math]::Min($i + 30, $lines.Count - 1)
            for ($j = $i; $j -le $limit; $j++) {
                $m = [regex]::Match($lines[$j], 'frame=\[(\d+),(\d+)\]\[(\d+),(\d+)\]')
                if ($m.Success) {
                    $x = ([int]$m.Groups[1].Value + [int]$m.Groups[3].Value) / 2
                    $y = ([int]$m.Groups[2].Value + [int]$m.Groups[4].Value) / 2
                    return @($x, $y)
                }
            }
            break
        }
    }
    return $null
}

function Get-TriggerCount {
    param([string]$AdbExe, [string]$Pkg)
    $out = & $AdbExe shell run-as $Pkg cat files/trigger_events.log 2>&1
    if (-not $out) { return 0 }
    return ($out | Select-String -Pattern 'bubble_long_press' | Measure-Object).Count
}

& $Adb shell run-as $Package rm -f files/trigger_events.log 2>&1 | Out-Null
$baseline = Get-TriggerCount -AdbExe $Adb -Pkg $Package
Write-Output "baseline trigger count: $baseline"
Write-Output ""

$totalPass = 0
$totalAttempts = 0

foreach ($pkg in $Packages) {
    & $Adb shell monkey -p $pkg -c android.intent.category.LAUNCHER 1 2>&1 | Out-Null
    Start-Sleep -Seconds $SettleSeconds

    $center = Get-BubbleCenter -AdbExe $Adb
    if ($null -eq $center) {
        Write-Output "FAIL  $pkg : overlay bubble window not found"
        continue
    }
    $cx = [int]$center[0]
    $cy = [int]$center[1]

    $before = Get-TriggerCount -AdbExe $Adb -Pkg $Package
    for ($k = 0; $k -lt $Presses; $k++) {
        & $Adb shell input swipe $cx $cy $cx $cy $PressMs 2>&1 | Out-Null
        Start-Sleep -Milliseconds $GapMs
    }
    Start-Sleep -Seconds 2
    $after = Get-TriggerCount -AdbExe $Adb -Pkg $Package

    $fired = $after - $before
    $totalPass += $fired
    $totalAttempts += $Presses
    Write-Output ("{0,-24} {1,3} / {2} fired   (bubble at {3},{4})" -f $pkg, $fired, $Presses, $cx, $cy)
}

Write-Output ""
Write-Output "TOTAL: $totalPass / $totalAttempts"
