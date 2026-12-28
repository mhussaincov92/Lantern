# One-time setup for the persistent Lantern Dev CI signing key.
# This creates a development-only Android signing key outside the repository,
# then either uploads its values with GitHub CLI or writes a local secrets file.
# Never commit the keystore or github-actions-secrets.txt.

$ErrorActionPreference = "Stop"
$repository = "mhussaincov92/Lantern"
$root = Join-Path $HOME ".lantern-dev-signing"
$keystore = Join-Path $root "lantern-dev.keystore"
$secretsFile = Join-Path $root "github-actions-secrets.txt"

New-Item -ItemType Directory -Force -Path $root | Out-Null
if (Test-Path $keystore) {
    throw "A Lantern Dev keystore already exists at $keystore. It will not be overwritten; preserve this key for future updates."
}

$keytool = $null
$command = Get-Command "keytool.exe" -ErrorAction SilentlyContinue
if ($command) { $keytool = $command.Source }
if (-not $keytool -and $env:JAVA_HOME) {
    $candidate = Join-Path $env:JAVA_HOME "bin\keytool.exe"
    if (Test-Path $candidate) { $keytool = $candidate }
}
if (-not $keytool -and $env:ProgramFiles) {
    $candidate = Join-Path $env:ProgramFiles "Android\Android Studio\jbr\bin\keytool.exe"
    if (Test-Path $candidate) { $keytool = $candidate }
}
if (-not $keytool) {
    throw "keytool.exe was not found. Install/use a JDK (Android Studio's bundled JBR is suitable), then run this script again."
}

$alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
$randomBytes = New-Object byte[] 48
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try { $rng.GetBytes($randomBytes) } finally { $rng.Dispose() }
$password = -join ($randomBytes | ForEach-Object { $alphabet[[int]($_ % $alphabet.Length)] })
$alias = "lantern-dev"

$keytoolArgs = @(
    "-genkeypair", "-noprompt",
    "-storetype", "PKCS12",
    "-keystore", $keystore,
    "-storepass", $password,
    "-keypass", $password,
    "-alias", $alias,
    "-keyalg", "RSA",
    "-keysize", "3072",
    "-validity", "10000",
    "-dname", "CN=Lantern Dev CI"
)
& $keytool @keytoolArgs
if ($LASTEXITCODE -ne 0 -or -not (Test-Path $keystore)) {
    throw "keytool failed to create the Lantern Dev keystore."
}

$base64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($keystore))
$secretLines = @(
    "LANTERN_DEV_KEYSTORE_BASE64=$base64",
    "LANTERN_DEV_STORE_PASSWORD=$password",
    "LANTERN_DEV_KEY_ALIAS=$alias",
    "LANTERN_DEV_KEY_PASSWORD=$password"
)
$secretLines | Set-Content -Path $secretsFile -Encoding ascii

Write-Host ""
Write-Host "Lantern Dev signing key created."
Write-Host "Keystore (keep this safe): $keystore"
Write-Host "GitHub secrets file: $secretsFile"
Write-Host ""
Write-Host "The key is development-only. Keep the keystore and secrets file private and never commit them."

$gh = Get-Command "gh.exe" -ErrorAction SilentlyContinue
if (-not $gh) { $gh = Get-Command "gh" -ErrorAction SilentlyContinue }
$ghAuthenticated = $false
if ($gh) {
    & $gh.Source auth status --hostname github.com *> $null
    $ghAuthenticated = ($LASTEXITCODE -eq 0)
}
if ($ghAuthenticated) {
    $values = [ordered]@{
        LANTERN_DEV_KEYSTORE_BASE64 = $base64
        LANTERN_DEV_STORE_PASSWORD = $password
        LANTERN_DEV_KEY_ALIAS = $alias
        LANTERN_DEV_KEY_PASSWORD = $password
    }
    foreach ($name in $values.Keys) {
        & $gh.Source secret set $name --repo $repository --body $values[$name]
        if ($LASTEXITCODE -ne 0) {
            throw "GitHub CLI failed while setting $name. The local secrets file has been retained so you can finish manually."
        }
    }
    Write-Host "All four GitHub Actions repository secrets were configured successfully."
    Write-Host "The local secrets file is retained as a recovery copy: $secretsFile"
}
else {
    Write-Host "GitHub CLI is not installed/authenticated."
    Write-Host "Open https://github.com/$repository/settings/secrets/actions"
    Write-Host "Create four repository secrets using the names and values in:"
    Write-Host $secretsFile
}
