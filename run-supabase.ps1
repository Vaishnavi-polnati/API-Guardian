# Starts the server against Supabase. Asks for the values; nothing is saved to disk.
Set-Location $PSScriptRoot
$dbHost = (Read-Host 'Session pooler host (ends with .pooler.supabase.com)').Trim()
$dbUser = (Read-Host 'Session pooler user (starts with postgres.)').Trim()
$secret = Read-Host 'Database password (hidden)' -AsSecureString
if ($dbHost -notmatch '^[a-z0-9.-]+\.supabase\.com$') { Write-Host 'Host is wrong. Copy only the host, like aws-0-ap-south-1.pooler.supabase.com'; exit 1 }
if ($dbUser -notmatch '^postgres\.[a-z0-9]+$') { Write-Host 'User is wrong. It looks like postgres.abcdefgh'; exit 1 }

$env:DB_URL = "jdbc:postgresql://${dbHost}:5432/postgres?sslmode=require&currentSchema=apiguardian"
$env:DB_USER = $dbUser
$env:DB_PASSWORD = (New-Object System.Net.NetworkCredential('', $secret)).Password
$env:SPRING_FLYWAY_DEFAULT_SCHEMA = 'apiguardian'

$bytes = New-Object byte[] 24
[System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
$env:APIGUARDIAN_ADMIN_KEY = [Convert]::ToBase64String($bytes)
Write-Host "Your admin key (new on every start): $env:APIGUARDIAN_ADMIN_KEY"

java -jar server\target\api-guardian-server-0.1.0-SNAPSHOT.jar
