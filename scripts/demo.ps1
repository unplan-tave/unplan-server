# Run from any directory. Uses only the isolated demo Compose project and profile.
$ErrorActionPreference = "Stop"
Set-Location (Split-Path $PSScriptRoot -Parent)
$demoEnv = if (Test-Path .env.demo) { ".env.demo" } else { ".env.example" }
docker compose --env-file $demoEnv -f compose.demo.yml up -d --wait
if ($LASTEXITCODE -ne 0) { throw "Demo PostgreSQL failed to start" }
.\gradlew.bat bootRun '--args=--spring.profiles.active=demo --spring.config.import=optional:file:.env.demo[.properties]'
