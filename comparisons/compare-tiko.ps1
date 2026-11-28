# Measures Tiko's cold start at two versions, back to back, and checks ARCH-22
# (docs/architecture-invariants.md): total_ns may grow over the previous release by at most
# 5 ms or 10 %, whichever is larger.
#
#   pwsh comparisons/compare-tiko.ps1                      # the pinned release vs the local snapshot
#   pwsh comparisons/compare-tiko.ps1 -Baseline 0.7.0 -Candidate 0.8.0-SNAPSHOT
#
# The baseline defaults to <tiko.version> in comparisons/tiko/pom.xml (the release README.md
# installs), the candidate to the reactor version; install it first with `mvn install -DskipTests`
# from the repository root. Run on an idle machine: close IDEs and builds. Raw results land in
# comparisons/results/compare/ (gitignored).

[CmdletBinding()]
param(
    [string]$Baseline,
    [string]$Candidate,
    [int]$Samples = 20,
    [int]$Rounds = 2
)

$ErrorActionPreference = 'Stop'
$culture = [System.Globalization.CultureInfo]::InvariantCulture
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$repo = Split-Path -Parent $root
$outDir = Join-Path $root 'results\compare'
$null = New-Item -ItemType Directory -Force -Path $outDir

function First-Group([string]$pattern, [string]$file) {
    $m = [regex]::Match([IO.File]::ReadAllText($file), $pattern)
    if (-not $m.Success) { throw "pattern $pattern not found in $file" }
    return $m.Groups[1].Value
}

if (-not $Baseline) {
    $Baseline = First-Group '<tiko\.version>([^<]+)</tiko\.version>' (Join-Path $root 'tiko\pom.xml')
}
if (-not $Candidate) {
    $Candidate = First-Group '<artifactId>tiko-parent</artifactId>\s*<version>([^<]+)</version>' (Join-Path $repo 'pom.xml')
}
if ($Baseline -eq $Candidate) { throw "baseline and candidate are both $Baseline" }
if ($Candidate.EndsWith('-SNAPSHOT')) {
    $m2 = Join-Path $HOME ".m2\repository\io\github\tomas-samek\tiko-runtime\$Candidate"
    if (-not (Test-Path $m2)) { throw "Tiko $Candidate is not installed locally: run 'mvn install -DskipTests' from $repo first." }
}

function Median([double[]]$values) {
    $sorted = @($values | Sort-Object)
    $n = $sorted.Count
    if ($n % 2 -eq 1) { return $sorted[[int][math]::Floor($n / 2)] }
    return ($sorted[$n / 2 - 1] + $sorted[$n / 2]) / 2
}

function Format-Ms([double]$ms) { return $ms.ToString('N1', $culture) }

$runs = [System.Collections.ArrayList]::new()
for ($round = 1; $round -le $Rounds; $round++) {
    foreach ($version in @($Baseline, $Candidate)) {
        Write-Host "Round $round of ${Rounds}: Tiko $version" -ForegroundColor Green
        & (Join-Path $root 'run-all.ps1') -Only tiko -Samples $Samples -TikoVersion $version | Out-Null
        $label = "tiko-$version.r$round"
        Copy-Item (Join-Path $root 'results\tiko.csv') (Join-Path $outDir "$label.csv") -Force
        Copy-Item (Join-Path $root 'results\wall.csv') (Join-Path $outDir "$label.wall.csv") -Force

        $bench = @(Import-Csv (Join-Path $outDir "$label.csv"))
        $wall = @(Import-Csv (Join-Path $outDir "$label.wall.csv") -Header name, sample, wall_ms |
                Where-Object { $_.name -and -not $_.name.StartsWith('#') -and $_.name -ne 'name' })
        if ($bench.Count -lt $Samples) { throw "Tiko $version, round ${round}: $($bench.Count) of $Samples samples ran; see $root\results" }
        $null = $runs.Add([pscustomobject]@{
            Version = $version
            Round = $round
            Jvm = Median ($wall | Where-Object name -eq 'jvm' | ForEach-Object { [double]$_.wall_ms })
            Wall = Median ($wall | Where-Object name -eq 'tiko' | ForEach-Object { [double]$_.wall_ms })
            Create = Median ($bench | ForEach-Object { [double]$_.create_ns / 1e6 })
            GetA = Median ($bench | ForEach-Object { [double]$_.first_get_a_ns / 1e6 })
            Close = Median ($bench | ForEach-Object { [double]$_.close_ns / 1e6 })
            Total = Median ($bench | ForEach-Object { [double]$_.total_ns / 1e6 })
        })
    }
}

Write-Output ''
Write-Output "Medians of $Samples cold JVMs per run, ms:"
Write-Output ''
Write-Output '| Tiko | round | `java -version` | wall | `create` | `first_get_a` | `close` | `total_ns` |'
Write-Output '|---|---:|---:|---:|---:|---:|---:|---:|'
foreach ($r in $runs) {
    Write-Output ("| {0} | {1} | {2} | {3} | {4} | {5} | {6} | {7} |" -f $r.Version, $r.Round, (Format-Ms $r.Jvm),
            (Format-Ms $r.Wall), (Format-Ms $r.Create), (Format-Ms $r.GetA), (Format-Ms $r.Close), (Format-Ms $r.Total))
}

# The machine check: an idle machine starts `java -version` within a few ms every time, and the
# rounds of one version agree. Anything else measures the machine, not Tiko.
$jvm = @($runs | ForEach-Object { $_.Jvm })
$jvmSpread = ($jvm | Measure-Object -Maximum).Maximum - ($jvm | Measure-Object -Minimum).Minimum
$stable = $jvmSpread -le 5
$totals = @{}
foreach ($version in @($Baseline, $Candidate)) {
    $t = @($runs | Where-Object Version -eq $version | ForEach-Object { $_.Total })
    $totals[$version] = Median $t
    $spread = ($t | Measure-Object -Maximum).Maximum - ($t | Measure-Object -Minimum).Minimum
    if ($spread -gt [math]::Max(3, 0.1 * $totals[$version])) { $stable = $false }
}

$growth = $totals[$Candidate] - $totals[$Baseline]
$threshold = [math]::Max(5, 0.1 * $totals[$Baseline])
Write-Output ''
Write-Output ("total_ns: {0} {1} ms, {2} {3} ms, growth {4} ms, threshold {5} ms; ``java -version`` spread {6} ms." -f
        $Baseline, (Format-Ms $totals[$Baseline]), $Candidate, (Format-Ms $totals[$Candidate]),
        $growth.ToString('+0.0;-0.0', $culture), (Format-Ms $threshold), (Format-Ms $jvmSpread))
if (-not $stable) {
    Write-Output 'ARCH-22: no verdict. The machine was not idle or the rounds disagree; close what runs and measure again, or add -Rounds.'
} elseif ($growth -le $threshold) {
    Write-Output 'ARCH-22: holds.'
} else {
    Write-Output ('ARCH-22: over the threshold. Account for each cost in comparisons/README.md ("What Tiko''s create() pays for")' +
            ' and the gate is CONDITIONAL; unaccounted, it is a NO-GO.')
}
