param([string]$Report = "$PSScriptRoot/../build/eval/results.jsonl")
$ErrorActionPreference = 'Stop'
$rows = @(Get-Content -LiteralPath $Report -Encoding UTF8 | ForEach-Object { ConvertFrom-Json -InputObject $_ })
if ($rows.Count -eq 0) { throw 'No evaluation rows' }
$attempts = @($rows | Where-Object { $null -ne $_.parsed })
$parsed = @($attempts | Where-Object { $_.parsed })
$textExpected = @($rows | Where-Object expect -eq text)
[pscustomobject]@{
    SelectionCorrect = @($rows | Where-Object { $_.expect -eq $_.selection }).Count
    Total = $rows.Count
    CallsParsed = $parsed.Count
    CallAttempts = $attempts.Count
    CallsPassingPolicy = @($parsed | Where-Object valid).Count
    TextExpected = $textExpected.Count
    UnnecessaryCallAttempts = @($textExpected | Where-Object { $null -ne $_.parsed }).Count
    UnnecessaryImageRuns = @($textExpected | Where-Object imageInvoked).Count
    Completed = @($rows | Where-Object terminal -eq Completed).Count
    Failed = @($rows | Where-Object terminal -eq Failed).Count
    Cancelled = @($rows | Where-Object terminal -eq Cancelled).Count
}
