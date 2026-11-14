param(
    [ValidateRange(1024,65535)][int]$DatabasePort = 55433,
    [string]$DatabaseRuntimeDirectory
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'dev-runtime.ps1')
$runtime = Get-DevRuntime $DatabaseRuntimeDirectory
if (-not (Test-Path -LiteralPath (Join-Path $runtime.DatabaseDirectory 'PG_VERSION'))) {
    throw 'Prepare the local cluster first: .\scripts\start-backend.ps1 -PrepareOnly (include the same -DatabaseRuntimeDirectory if using one).'
}
$jdk = Resolve-DevJdk
$postgresBin = Resolve-DevPostgres $runtime
$DatabasePort = Get-DevDatabasePort $runtime $DatabasePort $PSBoundParameters.ContainsKey('DatabasePort')
if (-not (Test-DevClusterRunning $runtime $postgresBin $DatabasePort)) {
    throw 'The selected cluster is stopped. Run .\scripts\start-backend.ps1 -PrepareOnly with the same runtime to start it.'
}
$secrets = Get-DevSecrets $runtime
Initialize-DevDatabase $runtime $postgresBin $DatabasePort $secrets 'algoventure_test' $jdk
$savedEnvironment = Save-DevEnvironment @('JAVA_HOME', 'MAVEN_OPTS', 'TEST_DB_URL', 'TEST_DB_USER', 'TEST_DB_PASSWORD',
    'CONSOLIDATION_TEST_DB_URL', 'SPRING_DATASOURCE_URL', 'SPRING_DATASOURCE_USERNAME', 'SPRING_DATASOURCE_PASSWORD',
    'SPRING_MAIL_HOST', 'APP_LOCAL_POSTGRES_ENABLED', 'APP_SEED_ENABLED', 'APP_SEED_ADMIN_PASSWORD', 'APP_SEED_INSTRUCTOR_PASSWORD',
    'SPRING_CONFIG_IMPORT')
try {
    $env:JAVA_HOME = $jdk
    $testUrl = "jdbc:postgresql://127.0.0.1:$DatabasePort/algoventure_test"
    $env:TEST_DB_URL = $testUrl
    $env:CONSOLIDATION_TEST_DB_URL = $testUrl
    $env:TEST_DB_USER = 'algoventure'
    $env:TEST_DB_PASSWORD = [string]$secrets.databasePassword
    $env:SPRING_DATASOURCE_URL = $testUrl
    $env:SPRING_DATASOURCE_USERNAME = 'algoventure'
    $env:SPRING_DATASOURCE_PASSWORD = [string]$secrets.databasePassword
    $env:APP_LOCAL_POSTGRES_ENABLED = 'false'
    $env:APP_SEED_ENABLED = 'true'
    $env:APP_SEED_ADMIN_PASSWORD = 'Admin@Test123'
    $env:APP_SEED_INSTRUCTOR_PASSWORD = 'Instructor@Test123'
    $env:SPRING_MAIL_HOST = ''
    $env:SPRING_CONFIG_IMPORT = ''
    # Maven runs from the project root. A relative path avoids nested .cmd/Surefire
    # quoting of Windows user-directory spaces; this directory is never created.
    $socketDirectory = '.runtime/tcp-loopback-only/unavailable'
    $env:MAVEN_OPTS = ($env:MAVEN_OPTS + ' -Djdk.net.unixdomain.tmpdir=' + $socketDirectory).Trim()
    Write-Host "Running tests against the dedicated database algoventure_test on port $DatabasePort."
    Push-Location $runtime.ProjectRoot
    try {
        & '.\mvnw.cmd' -B -ntp clean verify '-Dspring.config.import=' '-Dapp.local-postgres.enabled=false' `
            ('-DargLine=-Djdk.net.unixdomain.tmpdir=' + $socketDirectory)
        if ($LASTEXITCODE -ne 0) { throw 'Backend verification failed; see target\surefire-reports.' }
    } finally { Pop-Location }
} finally { Restore-DevEnvironment $savedEnvironment }
