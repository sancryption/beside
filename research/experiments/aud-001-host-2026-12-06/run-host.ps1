param(
    [ValidateSet("asr", "tts", "kitten")] [string[]] $Modes = @("asr", "tts", "kitten"),
    [string] $Label = "verified",
    [ValidateRange(1, 3)] [int] $TtsRepetitions = 1
)
$ErrorActionPreference = "Stop"
$root = (Resolve-Path (Join-Path $PSScriptRoot '../../..')).Path
$localKit = Join-Path $root '.tools/aud-001'
Push-Location $root
try {
    . .tools/android-env.ps1
    $kotlin = (Get-ChildItem .tools/gradle-home/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib/2.2.20 -Filter *.jar -Recurse | Select-Object -First 1).FullName
    $output = Join-Path $localKit $Label
    New-Item -ItemType Directory -Path $output | Out-Null
    Copy-Item -LiteralPath core/build/libs/core.jar -Destination (Join-Path $output "core.jar")
    $classpath = "$localKit/sherpa-jvm.jar;$localKit/sherpa-win.jar;$output/core.jar;$kotlin"
    & "$env:JAVA_HOME/bin/javac.exe" -cp $classpath -d $output "$PSScriptRoot/VoiceBench.java"
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    foreach ($mode in $Modes) {
        $config = switch ($mode) {
            "asr" { @("$localKit/android-kit/assets/voice/asr", "$localKit/fixtures", "0", "zipformer2") }
            "tts" { @("$localKit/android-kit/assets/voice/tts", "$output/kokoro-pcm", "$TtsRepetitions") }
            "kitten" { @("$localKit/kitten/kitten-nano-en-v0_1-fp16", "$output/kitten-pcm", "$TtsRepetitions") }
        }
        $argsForJava = @("-cp", "`"$classpath;$output`"", "VoiceBench", $mode)
        $argsForJava += $config | ForEach-Object { "`"$_`"" }
        $launch = @{
            FilePath = "$env:JAVA_HOME/bin/java.exe"
            ArgumentList = $argsForJava
            PassThru = $true
            WindowStyle = "Hidden"
            RedirectStandardOutput = "$output/$mode.tsv"
            RedirectStandardError = "$output/$mode.log"
        }
        $process = Start-Process @launch
        $clock = [System.Diagnostics.Stopwatch]::StartNew()
        $peakBytes = 0
        $cpuMs = 0
        $samples = 0
        while (!$process.HasExited) {
            $process.Refresh()
            if (!$process.HasExited) {
                $peakBytes = [Math]::Max($process.WorkingSet64, $peakBytes)
                $cpuMs = [Math]::Max($process.TotalProcessorTime.TotalMilliseconds, $cpuMs)
                $samples++
            }
            Start-Sleep -Milliseconds 300
        }
        $process.WaitForExit()
        [pscustomobject]@{
            exit_code = $process.ExitCode
            elapsed_ms = $clock.ElapsedMilliseconds
            sampled_peak_working_set_bytes = $peakBytes
            last_sample_process_cpu_ms = $cpuMs
            samples = $samples
            sample_period_ms = 300
        } | ConvertTo-Json | Set-Content -Encoding utf8 "$output/$mode-process.json"
        if ($process.ExitCode -ne 0) { exit $process.ExitCode }
        $kind = if ($mode -eq "asr") { "asr" } else { "tts" }
        python "$PSScriptRoot/collect.py" $kind "$output/$mode.tsv" > "$output/$mode-summary.json"
        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    }
} finally {
    Pop-Location
}
