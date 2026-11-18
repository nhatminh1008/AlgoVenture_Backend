param(
    [switch]$SkipBuild,
    [switch]$PrepareOnly,
    [switch]$AutoSelectDatabasePort,
    [switch]$ExperimentalAi,
    [switch]$Background,
    [ValidateRange(1024,65535)][int]$DatabasePort = 55433,
    [string]$DatabaseRuntimeDirectory
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'dev-runtime.ps1')
$runtime = Get-DevRuntime $DatabaseRuntimeDirectory
$jdk = Resolve-DevJdk
$backendJar = Join-Path $runtime.ProjectRoot 'target\algoventure-api-0.1.0.jar'
$socketDirectory = Join-Path $runtime.Directory 'tcp-loopback-only\unavailable'
$envFile = Join-Path $runtime.ProjectRoot '.env'
$sharedSettings = @(if (Test-Path -LiteralPath $envFile -PathType Leaf) { Get-Content -LiteralPath $envFile })
$sharedPort = $sharedSettings -match '^\s*PORT\s*=\s*\d+\s*$' | Select-Object -Last 1
$backendPort = if ($env:SERVER_PORT) { [int]$env:SERVER_PORT } elseif ($env:PORT) { [int]$env:PORT }
    elseif ($sharedPort) { [int]($sharedPort -split '=', 2)[1] } else { 8081 }
$backendUrl = "http://127.0.0.1:$backendPort"

function Test-BackendHealth {
    try { (Invoke-RestMethod "$backendUrl/api/health" -TimeoutSec 2).status -eq 'UP' }
    catch { $false }
}

if (-not $PrepareOnly -and (Test-DevPortOpen $backendPort)) {
    if ($Background) {
        $listener = Get-NetTCPConnection -State Listen -LocalPort $backendPort -ErrorAction SilentlyContinue |
            Where-Object { $_.LocalAddress -in '127.0.0.1', '0.0.0.0' } | Select-Object -First 1
        if ($listener) {
            $owner = Get-CimInstance Win32_Process -Filter "ProcessId = $($listener.OwningProcess)"
            if ($owner.Name -eq 'java.exe' -and $owner.CommandLine -like "*$backendJar*" -and (Test-BackendHealth)) {
                Write-Host "Backend already healthy at $backendUrl (PID $($owner.ProcessId)). The existing process was kept."
                return
            }
        }
    }
    throw "Backend port $backendPort is occupied. Check the existing listener or set SERVER_PORT to a free port."
}

function Build-BackendJar {
    if ($SkipBuild) { return }
    Push-Location $runtime.ProjectRoot
    try {
        & '.\mvnw.cmd' -B -ntp '-DskipTests' clean package
        if ($LASTEXITCODE -ne 0) { throw 'Backend packaging failed. No test database is needed for this bootstrap build.' }
    } finally { Pop-Location }
}

function Start-BackendJar {
    param([string[]]$ConfigArguments)
    $java = Join-Path $jdk 'bin\java.exe'
    if ($Background) {
        New-Item -ItemType Directory -Force -Path $runtime.Directory | Out-Null
        $stamp = Get-Date -Format 'yyyyMMdd-HHmmss-fff'
        $stdout = Join-Path $runtime.Directory "backend-$stamp.out.log"
        $stderr = Join-Path $runtime.Directory "backend-$stamp.err.log"
        $arguments = @('"-Djdk.net.unixdomain.tmpdir={0}"' -f $socketDirectory) + @('-jar', ('"{0}"' -f $backendJar))
        $arguments += @($ConfigArguments | ForEach-Object { '"{0}"' -f $_ })
        $process = Start-Process -FilePath $java -ArgumentList $arguments -WorkingDirectory $runtime.ProjectRoot `
            -WindowStyle Hidden -RedirectStandardOutput $stdout -RedirectStandardError $stderr -PassThru
        $metadata = [ordered]@{
            servicePid = $process.Id; url = $backendUrl; stdout = $stdout; stderr = $stderr
            startedAt = (Get-Date).ToString('o')
        }
        $metadataFile = Join-Path $runtime.Directory 'backend-background.json'
        $metadata | ConvertTo-Json | Set-Content -LiteralPath $metadataFile -Encoding UTF8
        $deadline = (Get-Date).AddSeconds(90)
        while ((Get-Date) -lt $deadline) {
            if ($process.HasExited) { throw "Backend exited with code $($process.ExitCode). See $stdout and $stderr." }
            if (Test-BackendHealth) {
                $listener = Get-NetTCPConnection -LocalPort $backendPort -State Listen -OwningProcess $process.Id -ErrorAction SilentlyContinue
                if ($listener) {
                    $metadata.verifiedAt = (Get-Date).ToString('o')
                    $metadata | ConvertTo-Json | Set-Content -LiteralPath $metadataFile -Encoding UTF8
                    Write-Host "Backend ready at $backendUrl (PID $($process.Id)). Logs: $stdout and $stderr."
                    return
                }
            }
            Start-Sleep -Milliseconds 500
        }
        throw "Backend PID $($process.Id) did not become ready at $backendUrl within 90 seconds. See $stdout and $stderr."
    }
    Push-Location $runtime.ProjectRoot
    try {
        & $java "-Djdk.net.unixdomain.tmpdir=$socketDirectory" -jar $backendJar @ConfigArguments
        if ($LASTEXITCODE -ne 0) { throw 'Backend stopped with an error; see the output above.' }
    } finally { Pop-Location }
}

if (-not $PrepareOnly -and $SkipBuild -and -not (Test-Path -LiteralPath $backendJar)) {
    throw '-SkipBuild requires an existing target\algoventure-api-0.1.0.jar. Omit -SkipBuild for the first run.'
}
$configuredDatabase = $env:DB_URL -or ($sharedSettings -match '^\s*DB_URL\s*=\s*\S')
if ($configuredDatabase -and -not $PrepareOnly -and -not $DatabaseRuntimeDirectory -and
    -not $PSBoundParameters.ContainsKey('DatabasePort')) {
    $savedEnvironment = Save-DevEnvironment @('JAVA_HOME', 'MAVEN_OPTS', 'AI_SERVICE_URL')
    try {
        $env:JAVA_HOME = $jdk
        $env:MAVEN_OPTS = ($env:MAVEN_OPTS + ' -Djdk.net.unixdomain.tmpdir=.runtime/tcp-loopback-only/unavailable').Trim()
        if ($ExperimentalAi -and -not $env:AI_SERVICE_URL -and -not ($sharedSettings -match '^\s*AI_SERVICE_URL\s*=\s*\S')) {
            $env:AI_SERVICE_URL = 'http://127.0.0.1:8000'
        }
        Build-BackendJar
        Start-BackendJar
    } finally { Restore-DevEnvironment $savedEnvironment }
    return
}
$postgresBin = Resolve-DevPostgres $runtime
$DatabasePort = Get-DevDatabasePort $runtime $DatabasePort $PSBoundParameters.ContainsKey('DatabasePort')
if ($AutoSelectDatabasePort -and -not $PSBoundParameters.ContainsKey('DatabasePort') -and
    -not (Test-Path -LiteralPath $runtime.MetadataFile) -and
    -not (Test-Path -LiteralPath (Join-Path $runtime.DatabaseDirectory 'PG_VERSION'))) {
    # IDE first Run may share this machine with another checkout. Never reuse its cluster.
    $firstPort = $DatabasePort
    while (Test-DevPortOpen $DatabasePort) {
        $DatabasePort++
        if ($DatabasePort -gt [Math]::Min(65535, $firstPort + 100)) {
            throw 'No free local database port was found. Prepare a runtime with an explicit -DatabasePort.'
        }
    }
}
if ($PrepareOnly -and -not (Test-Path -LiteralPath (Join-Path $postgresBin 'psql.exe')) -and -not (Test-Path -LiteralPath $backendJar)) {
    throw '-PrepareOnly needs PostgreSQL psql.exe, or an existing backend jar for the JDBC fallback. Install PostgreSQL command-line tools or first run .\mvnw.cmd -DskipTests package.'
}
$clusterRunning = $false
if (Test-Path -LiteralPath (Join-Path $runtime.DatabaseDirectory 'PG_VERSION')) {
    $clusterRunning = Test-DevClusterRunning $runtime $postgresBin $DatabasePort
}
if (-not $clusterRunning -and (Test-DevPortOpen $DatabasePort)) {
    throw "Database port $DatabasePort is occupied by a different process. Choose a free -DatabasePort and a separate -DatabaseRuntimeDirectory."
}
New-Item -ItemType Directory -Force -Path $runtime.Directory | Out-Null
$savedEnvironment = Save-DevEnvironment @('JAVA_HOME', 'MAVEN_OPTS', 'SPRING_DATASOURCE_URL', 'SPRING_DATASOURCE_USERNAME',
    'SPRING_DATASOURCE_PASSWORD', 'APP_LOCAL_POSTGRES_ENABLED', 'APP_SEED_ENABLED', 'APP_SEED_ADMIN_PASSWORD',
    'APP_SEED_INSTRUCTOR_PASSWORD', 'AI_SERVICE_URL', 'SERVER_PORT')
try {
    $env:JAVA_HOME = $jdk
    # Keep the JDK selector's Windows TCP fallback scoped to this runtime.
    $env:MAVEN_OPTS = ($env:MAVEN_OPTS + ' -Djdk.net.unixdomain.tmpdir=.runtime/tcp-loopback-only/unavailable').Trim()
    if (-not $PrepareOnly) { Build-BackendJar }
    $secrets = Get-DevSecrets $runtime -Create
    if (-not (Test-Path -LiteralPath (Join-Path $runtime.DatabaseDirectory 'PG_VERSION'))) {
        if (Test-Path -LiteralPath $runtime.DatabaseDirectory) {
            if (@(Get-ChildItem -LiteralPath $runtime.DatabaseDirectory -Force).Count -gt 0) {
                throw 'The postgres directory is nonempty but is not an initialized cluster. Inspect it or choose another runtime directory; nothing was deleted.'
            }
        }
        $passwordFile = Join-Path $runtime.Directory ('initdb-password-' + [guid]::NewGuid().ToString('N') + '.txt')
        Write-NewDevFile $passwordFile ([string]$secrets.databasePassword)
        try {
            & (Join-Path $postgresBin 'initdb.exe') -D $runtime.DatabaseDirectory -U algoventure -A scram-sha-256 --encoding=UTF8 --locale=C "--pwfile=$passwordFile"
            if ($LASTEXITCODE -ne 0) { throw 'Could not initialize the isolated PostgreSQL cluster.' }
        } finally { Remove-Item -LiteralPath $passwordFile -ErrorAction SilentlyContinue }
    }
    # Persist the selected port before starting PostgreSQL so an interrupted first Run
    # can resume the same cluster even when IDE bootstrap selected a non-default port.
    if (-not (Test-Path -LiteralPath $runtime.MetadataFile)) {
        Write-NewDevFile $runtime.MetadataFile (@{ databasePort = $DatabasePort; databaseDirectory = $runtime.DatabaseDirectory; postgresBin = $postgresBin } | ConvertTo-Json)
    }
    if (-not $clusterRunning) {
        $emptyInput = Join-Path $runtime.Directory 'pg-start-input.txt'
        if (-not (Test-Path -LiteralPath $emptyInput)) { Write-NewDevFile $emptyInput '' }
        $start = Start-Process -FilePath (Join-Path $postgresBin 'pg_ctl.exe') -WindowStyle Hidden -PassThru `
            -ArgumentList @('-D', ('"{0}"' -f $runtime.DatabaseDirectory), '-l', ('"{0}"' -f (Join-Path $runtime.Directory 'postgres.log')),
                '-o', ('"-h 127.0.0.1 -p {0}"' -f $DatabasePort), '-w', 'start') `
            -RedirectStandardOutput (Join-Path $runtime.Directory 'pg-start.log') `
            -RedirectStandardError (Join-Path $runtime.Directory 'pg-start-error.log') `
            -RedirectStandardInput $emptyInput
        if (-not $start.WaitForExit(30000) -or -not (Test-DevClusterRunning $runtime $postgresBin $DatabasePort)) {
            throw "PostgreSQL did not start. See logs in $($runtime.Directory)."
        }
    }
    Initialize-DevDatabase $runtime $postgresBin $DatabasePort $secrets 'algoventure' $jdk
    if (-not (Test-Path -LiteralPath $runtime.ConfigFile)) {
        $configuration = @(
            '# Generated for this portable development instance. Keep this file out of Git.'
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:$DatabasePort/algoventure"
            'spring.datasource.username=algoventure'
            ('spring.datasource.password=' + (ConvertTo-DevProperty $secrets.databasePassword))
            'spring.datasource.hikari.maximum-pool-size=${DB_POOL_MAX_SIZE:5}'
            'spring.datasource.hikari.minimum-idle=${DB_POOL_MIN_IDLE:0}'
            'app.local-postgres.enabled=${LOCAL_POSTGRES_ENABLED:true}'
            ('app.local-postgres.pg-ctl=' + (ConvertTo-DevProperty ((Join-Path $postgresBin 'pg_ctl.exe').Replace('\', '/'))))
            ('app.local-postgres.data-directory=' + (ConvertTo-DevProperty $runtime.DatabaseDirectory.Replace('\', '/')))
            'app.seed.enabled=${SEED_ENABLED:true}'
            ('app.seed.admin-password=' + (ConvertTo-DevProperty $secrets.adminPassword))
            ('app.seed.instructor-password=' + (ConvertTo-DevProperty $secrets.instructorPassword))
        ) -join [Environment]::NewLine
        Write-NewDevFile $runtime.ConfigFile $configuration
    } else { Write-Host "Existing local configuration retained: $($runtime.ConfigFile)" }
    Write-Host "Portable database ready on 127.0.0.1:$DatabasePort. Configuration: $($runtime.ConfigFile)"
    Write-Host "Initial seed credentials are stored in $($runtime.SecretsFile). Existing accounts keep their current passwords."
    if ($PrepareOnly) {
        if ($DatabaseRuntimeDirectory) { Write-Host 'For IDE Run with a custom runtime, import the configuration path printed above explicitly.' }
        else { Write-Host 'Run AlgoVentureApplication.main() in your IDE, or run this script without -PrepareOnly.' }
        return
    }
    $env:SPRING_DATASOURCE_URL = "jdbc:postgresql://127.0.0.1:$DatabasePort/algoventure"
    $env:SPRING_DATASOURCE_USERNAME = 'algoventure'
    $env:SPRING_DATASOURCE_PASSWORD = [string]$secrets.databasePassword
    $env:APP_LOCAL_POSTGRES_ENABLED = 'false'
    # Generated configuration enables the first seed. Later local edits and explicit
    # Spring environment overrides remain authoritative; existing accounts are never reset.
    if (-not $env:APP_SEED_ENABLED -and $env:SEED_ENABLED) { $env:APP_SEED_ENABLED = $env:SEED_ENABLED }
    if (-not $env:APP_SEED_ADMIN_PASSWORD -and $env:SEED_ADMIN_PASSWORD) { $env:APP_SEED_ADMIN_PASSWORD = $env:SEED_ADMIN_PASSWORD }
    if (-not $env:APP_SEED_INSTRUCTOR_PASSWORD -and $env:SEED_INSTRUCTOR_PASSWORD) { $env:APP_SEED_INSTRUCTOR_PASSWORD = $env:SEED_INSTRUCTOR_PASSWORD }
    $env:SERVER_PORT = [string]$backendPort
    if ($ExperimentalAi -and -not $env:AI_SERVICE_URL -and -not ($sharedSettings -match '^\s*AI_SERVICE_URL\s*=\s*\S')) {
        $env:AI_SERVICE_URL = 'http://127.0.0.1:8000'
    }
    $localConfig = 'optional:file:' + $runtime.ConfigFile.Replace('\', '/')
    Start-BackendJar @("--spring.config.additional-location=$localConfig")
} finally { Restore-DevEnvironment $savedEnvironment }
