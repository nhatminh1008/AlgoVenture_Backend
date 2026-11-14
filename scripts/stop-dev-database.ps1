param([string]$DatabaseRuntimeDirectory)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'dev-runtime.ps1')
$runtime = Get-DevRuntime $DatabaseRuntimeDirectory
if (-not (Test-Path -LiteralPath (Join-Path $runtime.DatabaseDirectory 'PG_VERSION'))) {
    throw "No prepared portable PostgreSQL cluster exists at $($runtime.DatabaseDirectory)."
}
$postgresBin = Resolve-DevPostgres $runtime
if (-not (Test-DevClusterRunning $runtime $postgresBin 0)) {
    Write-Host 'The selected portable PostgreSQL cluster is already stopped.'
    return
}
& (Join-Path $postgresBin 'pg_ctl.exe') -D $runtime.DatabaseDirectory -m fast -w stop
if ($LASTEXITCODE -ne 0) { throw 'Failed to stop the selected portable PostgreSQL cluster.' }
