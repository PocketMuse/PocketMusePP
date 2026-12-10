param(
    [Parameter(Mandatory)][string]$Profile,
    [Parameter(Mandatory)][ValidateSet('dev','context-dev','holdout','sequence','regression','handler')][string]$Split,
    [Parameter(Mandatory)][string]$Output,
    [string]$Launcher = 'harness/build/install/harness/bin/harness.bat'
)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '../../..')).Path
Push-Location -LiteralPath $root
try {
    $mode = 'independent'
    $dataset = "harness/eval/stage1b/$Split.jsonl"
    if ($Split -in 'regression','sequence','handler') {
        $mode = if ($Split -eq 'handler') { 'handler' } else { 'sequential' }
        $dir = New-Item -ItemType Directory -Force -Path 'harness/build/eval/stage1b'
        $dataset = Join-Path $dir "$Split.jsonl"
        if ($Split -eq 'handler') {
            $cases = @(Get-Content -Encoding utf8 harness/eval/stage1b/dev.jsonl | ConvertFrom-Json |
                Where-Object { $_.intent -in 'GENERATE','EDIT','VISION' })
        } elseif ($Split -eq 'sequence') {
            # Only conversations with their own opening turn; standalone gold-image probes are independent-only.
            $rows = @(Get-Content -Encoding utf8 harness/eval/stage1b/holdout.jsonl | ConvertFrom-Json)
            $groups = @($rows | Group-Object conversation | Where-Object Count -gt 1 | ForEach-Object Name)
            $cases = @($rows | Where-Object { $_.conversation -in $groups })
        } else {
            $labels = 'CHAT','CLARIFY','CLARIFY','GENERATE','VISION','EDIT','GENERATE','CLARIFY','CHAT','CHAT','GENERATE'
            $rows = @(Get-Content -Encoding utf8 harness/eval/cases.jsonl | ConvertFrom-Json)
            if ($labels.Length -ne $rows.Count) { throw "Stage 1 regression set changed" }
            $cases = for ($i=0; $i -lt $rows.Count; $i++) {
                $row = $rows[$i]
                $row | Add-Member -NotePropertyName id -NotePropertyValue "r$($i+1)"
                $row | Add-Member -NotePropertyName intent -NotePropertyValue $labels[$i]
                $row
            }
        }
        $lines = @($cases | ForEach-Object { ConvertTo-Json -InputObject $_ -Compress -Depth 10 })
        [System.IO.File]::WriteAllLines($dataset,$lines,[System.Text.UTF8Encoding]::new($false))
    }
    & $Launcher experiment $Profile $mode $dataset $Output
    if ($LASTEXITCODE -ne 0) { throw "Experiment exited $LASTEXITCODE" }
} finally {
    Pop-Location
}
