# Shared Windows development helpers. Dot-source from the entry scripts.
function Get-DevRuntime {
    param([string]$Directory)
    $projectRoot = Split-Path -Parent $PSScriptRoot
    $runtime = if ($Directory) {
        $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Directory)
    } else { Join-Path $projectRoot '.runtime' }
    [pscustomobject]@{
        ProjectRoot = $projectRoot; Directory = $runtime
        DatabaseDirectory = Join-Path $runtime 'postgres'
        SecretsFile = Join-Path $runtime 'dev-secrets.json'
        MetadataFile = Join-Path $runtime 'dev-runtime.json'
        ConfigFile = Join-Path $runtime 'application-local.properties'
    }
}

function Test-Jdk21Directory {
    param([string]$Directory)
    if (-not $Directory) { return $false }
    foreach ($name in @('bin\java.exe', 'bin\javac.exe', 'release')) {
        if (-not (Test-Path -LiteralPath (Join-Path $Directory $name))) { return $false }
    }
    return [bool]((Get-Content -LiteralPath (Join-Path $Directory 'release')) -match '^JAVA_VERSION="21(?:\.|\+|")')
}

function Resolve-DevJdk {
    if ($env:JAVA_HOME) {
        if (-not (Test-Jdk21Directory $env:JAVA_HOME)) {
            throw 'JAVA_HOME must point to a complete JDK 21 (including bin\java.exe and bin\javac.exe), not a JRE or another Java version.'
        }
        return [IO.Path]::GetFullPath($env:JAVA_HOME)
    }
    $candidates = New-Object 'System.Collections.Generic.List[string]'
    foreach ($commandName in @('javac.exe', 'java.exe')) {
        $command = Get-Command $commandName -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($command) { $candidates.Add((Split-Path -Parent (Split-Path -Parent $command.Source))) }
    }
    # PATH can contain a vendor shim; ask it for the actual java.home without printing version output.
    $pathJava = Get-Command java.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($pathJava) {
        $previousPreference = $ErrorActionPreference
        try {
            $ErrorActionPreference = 'Continue'
            $details = @(& $pathJava.Source '-XshowSettings:properties' '-version' 2>&1)
            foreach ($line in $details) {
                if ([string]$line -match '^\s*java\.home\s*=\s*(.+)$') { $candidates.Add($Matches[1].Trim()) }
            }
        } finally { $ErrorActionPreference = $previousPreference }
    }
    $roots = @(
        (Join-Path $env:ProgramFiles 'Java'), (Join-Path $env:ProgramFiles 'Eclipse Adoptium'),
        (Join-Path $env:ProgramFiles 'Microsoft'), (Join-Path $env:ProgramFiles 'Amazon Corretto'),
        (Join-Path $env:ProgramFiles 'Zulu'), (Join-Path $env:ProgramFiles 'BellSoft'),
        (Join-Path $env:USERPROFILE '.jdks'), (Join-Path $env:LOCALAPPDATA 'Programs\Eclipse Adoptium'),
        (Join-Path $env:LOCALAPPDATA 'AlgoVenture\tools')
    )
    foreach ($root in $roots) {
        $candidates.Add($root)
        foreach ($child in @(Get-ChildItem -LiteralPath $root -Directory -ErrorAction SilentlyContinue | Sort-Object Name -Descending)) {
            $candidates.Add($child.FullName)
        }
    }
    foreach ($candidate in ($candidates | Select-Object -Unique)) {
        if (Test-Jdk21Directory $candidate) { return [IO.Path]::GetFullPath($candidate) }
    }
    throw 'JDK 21 was not found. Install a JDK 21, then set JAVA_HOME to its installation directory or add its bin directory to PATH.'
}

function Get-PostgresMajor {
    param([string]$BinDirectory)
    foreach ($name in @('postgres.exe', 'pg_ctl.exe', 'initdb.exe')) {
        if (-not (Test-Path -LiteralPath (Join-Path $BinDirectory $name))) { return $null }
    }
    $version = & (Join-Path $BinDirectory 'postgres.exe') --version
    if ($LASTEXITCODE -eq 0 -and [string]$version -match 'PostgreSQL\)\s+(\d+)') { return [int]$Matches[1] }
    return $null
}

function Resolve-DevPostgres {
    param($Runtime)
    $requiredMajor = $null
    $versionFile = Join-Path $Runtime.DatabaseDirectory 'PG_VERSION'
    if (Test-Path -LiteralPath $versionFile) { $requiredMajor = [int](Get-Content -LiteralPath $versionFile -Raw).Trim() }
    if ($env:POSTGRES_BIN) {
        $major = Get-PostgresMajor $env:POSTGRES_BIN
        if (-not $major -or ($requiredMajor -and $major -ne $requiredMajor)) {
            throw "POSTGRES_BIN must contain postgres.exe, pg_ctl.exe and initdb.exe from the PostgreSQL version required by this cluster ($requiredMajor)."
        }
        return [IO.Path]::GetFullPath($env:POSTGRES_BIN)
    }
    $candidates = New-Object 'System.Collections.Generic.List[string]'
    if (Test-Path -LiteralPath $Runtime.MetadataFile) {
        $metadata = Get-Content -LiteralPath $Runtime.MetadataFile -Raw | ConvertFrom-Json
        if ($metadata.postgresBin) { $candidates.Add([string]$metadata.postgresBin) }
    }
    foreach ($commandName in @('pg_ctl.exe', 'initdb.exe', 'postgres.exe')) {
        $command = Get-Command $commandName -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($command) { $candidates.Add((Split-Path -Parent $command.Source)) }
    }
    foreach ($root in @((Join-Path $env:ProgramFiles 'PostgreSQL'), (Join-Path $env:LOCALAPPDATA 'AlgoVenture\tools'))) {
        foreach ($child in @(Get-ChildItem -LiteralPath $root -Directory -ErrorAction SilentlyContinue | Sort-Object Name -Descending)) {
            $candidates.Add((Join-Path $child.FullName 'bin'))
        }
    }
    foreach ($candidate in ($candidates | Select-Object -Unique)) {
        $major = Get-PostgresMajor $candidate
        if ($major -and (-not $requiredMajor -or $major -eq $requiredMajor)) { return [IO.Path]::GetFullPath($candidate) }
    }
    throw "PostgreSQL server tools were not found$(if ($requiredMajor) { " for cluster version $requiredMajor" }). Install PostgreSQL, add its bin directory to PATH, or set POSTGRES_BIN to that directory. The installer service is not used by this script."
}

function Get-DevDatabasePort {
    param($Runtime, [int]$RequestedPort, [bool]$ExplicitPort)
    if (Test-Path -LiteralPath $Runtime.MetadataFile) {
        $metadata = Get-Content -LiteralPath $Runtime.MetadataFile -Raw | ConvertFrom-Json
        $storedPort = [int]$metadata.databasePort
        if ($storedPort -lt 1024 -or $storedPort -gt 65535) { throw 'Invalid databasePort in dev-runtime.json.' }
        if ($ExplicitPort -and $RequestedPort -ne $storedPort) {
            throw "This runtime is prepared for port $storedPort. Use that port, or a different -DatabaseRuntimeDirectory for a new cluster."
        }
        return $storedPort
    }
    return $RequestedPort
}

function Test-DevPortOpen {
    param([int]$Port)
    $client = New-Object Net.Sockets.TcpClient
    try { return $client.ConnectAsync('127.0.0.1', $Port).Wait(500) -and $client.Connected }
    catch { return $false }
    finally { $client.Dispose() }
}

function Test-DevClusterRunning {
    param($Runtime, [string]$PostgresBin, [int]$Port)
    & (Join-Path $PostgresBin 'pg_ctl.exe') status -D $Runtime.DatabaseDirectory *> $null
    if ($LASTEXITCODE -ne 0) { return $false }
    $state = @(Get-Content -LiteralPath (Join-Path $Runtime.DatabaseDirectory 'postmaster.pid'))
    if ($state.Count -lt 4 -or
        [IO.Path]::GetFullPath($state[1]).TrimEnd('\', '/') -ne $Runtime.DatabaseDirectory.TrimEnd('\', '/')) {
        throw 'PostgreSQL reports an unexpected data directory; no process was changed.'
    }
    if ($Port -and [int]$state[3] -ne $Port) {
        throw "The selected cluster is already running on port $($state[3]), not $Port. Use its actual port."
    }
    return $true
}

function Write-NewDevFile {
    param([string]$Path, [string]$Content)
    $stream = [IO.File]::Open($Path, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
    try {
        $writer = New-Object IO.StreamWriter($stream, (New-Object Text.UTF8Encoding($false)))
        try { $writer.Write($Content) } finally { $writer.Dispose() }
    } finally { $stream.Dispose() }
}

function New-DevPassword {
    $bytes = New-Object byte[] 24
    $random = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $random.GetBytes($bytes) } finally { $random.Dispose() }
    return 'Av-' + [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
}

function Get-DevSecrets {
    param($Runtime, [switch]$Create)
    $exists = Test-Path -LiteralPath $Runtime.SecretsFile
    if (-not $exists) {
        if (-not $Create -or (Test-Path -LiteralPath (Join-Path $Runtime.DatabaseDirectory 'PG_VERSION'))) {
            throw 'dev-secrets.json is missing for this runtime. Restore its existing credentials; the script will not reset a database password.'
        }
        $secrets = [pscustomobject]@{ databasePassword = (New-DevPassword) }
    } else { $secrets = Get-Content -LiteralPath $Runtime.SecretsFile -Raw | ConvertFrom-Json }
    if ([string]::IsNullOrWhiteSpace([string]$secrets.databasePassword) -or [string]$secrets.databasePassword -match '[\r\n]') {
        throw 'dev-secrets.json must contain its original, nonempty, single-line databasePassword.'
    }
    $changed = -not $exists
    if ($Create) {
        foreach ($pair in @(@('adminPassword', 'SEED_ADMIN_PASSWORD'), @('instructorPassword', 'SEED_INSTRUCTOR_PASSWORD'))) {
            $key = $pair[0]
            if ([string]::IsNullOrWhiteSpace([string]$secrets.$key)) {
                $override = [Environment]::GetEnvironmentVariable($pair[1], 'Process')
                $value = if ($override) { $override } else { New-DevPassword }
                if ([Text.Encoding]::UTF8.GetByteCount($value) -gt 72 -or $value.Length -lt 10 -or $value -match '[\r\n]') {
                    throw "$($pair[1]) must have at least 10 characters, at most 72 UTF-8 bytes, and no line breaks."
                }
                $secrets | Add-Member -NotePropertyName $key -NotePropertyValue $value -Force
                $changed = $true
            }
        }
        if ($changed) {
            $json = $secrets | ConvertTo-Json -Depth 10
            if ($exists) {
                $temporary = $Runtime.SecretsFile + '.' + [guid]::NewGuid().ToString('N') + '.tmp'
                Write-NewDevFile $temporary $json
                [IO.File]::Replace($temporary, $Runtime.SecretsFile, $null)
            } else { Write-NewDevFile $Runtime.SecretsFile $json }
        }
    }
    return $secrets
}

function Invoke-DevPsql {
    param([string]$PostgresBin, [int]$Port, $Secrets, [string]$Sql)
    $oldPassword = $env:PGPASSWORD
    $oldTimeout = $env:PGCONNECT_TIMEOUT
    try {
        $env:PGPASSWORD = [string]$Secrets.databasePassword
        $env:PGCONNECT_TIMEOUT = '5'
        $result = & (Join-Path $PostgresBin 'psql.exe') -X -h 127.0.0.1 -p $Port -U algoventure -d postgres -v ON_ERROR_STOP=1 -tA -c $Sql
        if ($LASTEXITCODE -ne 0) { throw 'Cannot access the selected local PostgreSQL cluster. Check its logs and retained credentials.' }
        return $result
    } finally {
        [Environment]::SetEnvironmentVariable('PGPASSWORD', $oldPassword, 'Process')
        [Environment]::SetEnvironmentVariable('PGCONNECT_TIMEOUT', $oldTimeout, 'Process')
    }
}

function Initialize-DevDatabase {
    param($Runtime, [string]$PostgresBin, [int]$Port, $Secrets, [ValidateSet('algoventure', 'algoventure_test')][string]$DatabaseName, [string]$Jdk)
    if (Test-Path -LiteralPath (Join-Path $PostgresBin 'psql.exe')) {
        $actualDirectory = [string](Invoke-DevPsql $PostgresBin $Port $Secrets 'SHOW data_directory')
        if ([IO.Path]::GetFullPath($actualDirectory.Trim()).TrimEnd('\', '/') -ne $Runtime.DatabaseDirectory.TrimEnd('\', '/')) {
            throw 'The database connection points to a different data directory. No database was created.'
        }
        $exists = Invoke-DevPsql $PostgresBin $Port $Secrets "SELECT 1 FROM pg_database WHERE datname='$DatabaseName'"
        if ([string]$exists -ne '1') { Invoke-DevPsql $PostgresBin $Port $Secrets "CREATE DATABASE $DatabaseName" | Out-Null }
        return
    }
    $jarPath = Join-Path $Runtime.ProjectRoot 'target\algoventure-api-0.1.0.jar'
    if (-not (Test-Path -LiteralPath $jarPath)) {
        throw 'This PostgreSQL distribution has no psql.exe. Install PostgreSQL command-line tools, or run .\mvnw.cmd -DskipTests package to enable the JDBC fallback.'
    }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $jar = [IO.Compression.ZipFile]::OpenRead($jarPath)
    $driverJar = Join-Path $Runtime.Directory 'postgresql-driver.jar'
    try {
        $entry = $jar.Entries | Where-Object { $_.FullName -like 'BOOT-INF/lib/postgresql-*.jar' } | Select-Object -First 1
        if (-not $entry) { throw 'The backend jar does not contain its PostgreSQL JDBC driver. Rebuild it.' }
        [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $driverJar, $true)
    } finally { $jar.Dispose() }
    $saved = Save-DevEnvironment @('DB_PASSWORD', 'DEV_DB_PORT', 'DEV_DB_DIRECTORY', 'DEV_DB_NAME')
    try {
        $env:DB_PASSWORD = [string]$Secrets.databasePassword
        $env:DEV_DB_PORT = [string]$Port
        $env:DEV_DB_DIRECTORY = $Runtime.DatabaseDirectory
        $env:DEV_DB_NAME = $DatabaseName
        & (Join-Path $Jdk 'bin\java.exe') -cp $driverJar (Join-Path $PSScriptRoot 'EnsureDevDatabase.java')
        if ($LASTEXITCODE -ne 0) { throw 'Could not prepare the database through JDBC.' }
    } finally { Restore-DevEnvironment $saved }
}

function Save-DevEnvironment {
    param([string[]]$Names)
    $saved = @{}
    foreach ($name in $Names) { $saved[$name] = [Environment]::GetEnvironmentVariable($name, 'Process') }
    return $saved
}

function Restore-DevEnvironment {
    param($Saved)
    foreach ($name in $Saved.Keys) {
        if ($null -eq $Saved[$name]) {
            Remove-Item -LiteralPath "Env:$name" -ErrorAction SilentlyContinue
        } else {
            [Environment]::SetEnvironmentVariable($name, $Saved[$name], 'Process')
        }
    }
}

function ConvertTo-DevProperty {
    param([string]$Value)
    $encoded = New-Object Text.StringBuilder
    foreach ($character in $Value.ToCharArray()) {
        $code = [int]$character
        if ($character -eq '\') { [void]$encoded.Append('\\') }
        elseif ($character -eq ' ') { [void]$encoded.Append('\ ') }
        elseif ($code -lt 32 -or $code -gt 126) { [void]$encoded.Append(('\u{0:x4}' -f $code)) }
        else { [void]$encoded.Append($character) }
    }
    return $encoded.ToString()
}
