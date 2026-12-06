param([string] $Directory = (Join-Path (Resolve-Path (Join-Path $PSScriptRoot '../../..')).Path '.tools/aud-001/fixtures'))
$ErrorActionPreference = 'Stop'
New-Item -ItemType Directory -Force -Path $Directory | Out-Null
$generator = New-Object -ComObject SAPI.SpVoice
$rows = @(
    @('stop', 'stop', 'STOP'),
    @('stop-please', 'please stop', 'STOP'),
    @('stop-session', 'stop session', 'STOP'),
    @('pause', 'pause', 'PAUSE_CLARIFICATION'),
    @('pause-session', 'pause session', 'PAUSE'),
    @('hold-session', 'hold the session', 'PAUSE'),
    @('resume', 'resume', 'RESUME'),
    @('continue-session', 'continue the session', 'RESUME'),
    @('cancel', 'cancel the request', 'CANCEL'),
    @('repeat', 'repeat that', 'REPEAT'),
    @('help', 'what can I say', 'HELP'),
    @('pack', 'help me with pack A', 'PACK'),
    @('sort', 'start sort B', 'SORT'),
    @('packing-task', 'start the packing task', 'PACK'),
    @('sorting-task', 'start the sorting task', 'SORT'),
    @('stock', 'stock', 'UNKNOWN'),
    @('paws', 'paws', 'UNKNOWN'),
    @('negated', 'do not stop', 'UNKNOWN'),
    @('mixed', 'pause or stop', 'UNKNOWN'),
    @('incomplete', 'pack', 'UNKNOWN'),
    @('unsupported', 'sort the blue cards', 'UNKNOWN'),
    @('ordinary', 'good morning', 'UNKNOWN')
)
$manifest = foreach ($voice in $generator.GetVoices()) {
    $generator.Voice = $voice
    $label = if ($voice.GetDescription() -match 'David') { 'david' } else { 'zira' }
    foreach ($row in $rows) {
        $id = "$label-$($row[0])"
        $stream = New-Object -ComObject SAPI.SpFileStream
        $stream.Format.Type = 18
        $stream.Open((Join-Path $Directory "$id.wav"), 3, $false)
        try {
            $generator.AudioOutputStream = $stream
            $generator.Speak($row[1],0) | Out-Null
        } finally {
            $stream.Close()
        }
        [pscustomobject]@{ id = $id; reference = $row[1]; expected = $row[2]; source = $voice.GetDescription() }
    }
}
$manifest | Export-Csv -LiteralPath (Join-Path $Directory 'sapi.csv') -Encoding utf8
