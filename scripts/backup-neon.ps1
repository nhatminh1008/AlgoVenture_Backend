param(
    [string]$OutputDirectory = (Join-Path ([Environment]::GetFolderPath('MyDocuments')) 'AlgoVenture_DB_Backups'),
    [string]$PgBin = (Join-Path $env:ProgramFiles 'PostgreSQL\18\bin')
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'dev-runtime.ps1')

$settings = @{}
$envFile = Join-Path (Split-Path -Parent $PSScriptRoot) '.env'
foreach ($line in [IO.File]::ReadAllLines($envFile)) {
    if ($line -match '^\s*(DB_URL|DB_USER|DB_PASSWORD)\s*=(.*)$') {
        $settings[$Matches[1]] = $Matches[2].Trim()
    }
}
foreach ($key in 'DB_URL', 'DB_USER', 'DB_PASSWORD') {
    if (!$settings[$key]) { throw "Missing $key in the backend .env file." }
}
$dbUri = $null
if (![uri]::TryCreate(($settings.DB_URL -replace '^jdbc:', ''), [UriKind]::Absolute, [ref]$dbUri) -or
    $dbUri.Scheme -ne 'postgresql' -or $dbUri.Host -notlike '*.neon.tech' -or $dbUri.AbsolutePath.Length -le 1) {
    throw 'DB_URL must point to a named PostgreSQL database on Neon.'
}
$directHost = $dbUri.Host -replace '^([^.]+)-pooler\.', '$1.'
$dbName = [uri]::UnescapeDataString($dbUri.AbsolutePath.Substring(1))
$port = if ($dbUri.Port -gt 0) { $dbUri.Port } else { 5432 }
$pgDump = Get-Item -LiteralPath (Join-Path $PgBin 'pg_dump.exe')
$pgRestore = Get-Item -LiteralPath (Join-Path $PgBin 'pg_restore.exe')

$directory = [IO.Directory]::CreateDirectory($OutputDirectory)
$archive = Join-Path $directory.FullName ("algoventure-neon-{0}.dump" -f (Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
$partial = Join-Path $directory.FullName ([IO.Path]::GetRandomFileName() + '.partial')
$saved = Save-DevEnvironment @('PGPASSWORD', 'PGSSLMODE', 'PGCHANNELBINDING', 'PGSSLROOTCERT', 'PGCONNECT_TIMEOUT')
try {
    $env:PGPASSWORD = $settings.DB_PASSWORD
    $env:PGSSLMODE = 'verify-full'
    $env:PGCHANNELBINDING = 'require'
    $env:PGCONNECT_TIMEOUT = '20'
    $bundledCA = Join-Path (Split-Path -Parent $PgBin) 'ssl\certs\ca-bundle.crt'
    if (!$env:PGSSLROOTCERT -and (Test-Path -LiteralPath $bundledCA -PathType Leaf)) {
        $env:PGSSLROOTCERT = $bundledCA
    }
    & $pgDump.FullName --no-password --host $directHost --port $port --username $settings.DB_USER --dbname $dbName --format=custom --file $partial
    if ($LASTEXITCODE -ne 0) { throw 'pg_dump failed.' }
    # Decode the whole archive locally before publishing the backup.
    & $pgRestore.FullName --file=NUL $partial
    if ($LASTEXITCODE -ne 0) { throw 'pg_restore could not read the entire backup.' }
    [IO.File]::Move($partial, $archive)
    $archive
} finally {
    Restore-DevEnvironment $saved
    if ([IO.File]::Exists($partial)) { [IO.File]::Delete($partial) }
}
