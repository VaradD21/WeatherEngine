param(
    [string]$BaseUrl = $env:BASE_URL,
    [switch]$Full
)

if (-not $BaseUrl) {
    $BaseUrl = "https://weatherengine-backend.onrender.com"
}

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$argsList = @("$scriptDir\run_api_tests.js", "--base-url", $BaseUrl)
if ($Full) {
    $argsList += "--full"
}

Write-Host "Running WeatherEngine API Tests via Node.js..." -ForegroundColor Cyan
& node $argsList
exit $LASTEXITCODE
