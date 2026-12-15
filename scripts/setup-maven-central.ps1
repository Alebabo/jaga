# One-time setup for publishing JAGA to Maven Central. Run it yourself in PowerShell:
#   powershell -ExecutionPolicy Bypass -File scripts\setup-maven-central.ps1
# It asks for the Sonatype user token, creates a GPG signing key, uploads the public key and writes everything to
# ~/.gradle/gradle.properties. Nothing is printed or stored in the repository.
$ErrorActionPreference = "Stop"

$gpg = (Get-Command gpg -ErrorAction SilentlyContinue).Source
if (-not $gpg) { $gpg = "C:\Program Files\Git\usr\bin\gpg.exe" }
if (-not (Test-Path $gpg)) { throw "gpg not found. Install Git for Windows or Gpg4win." }

$props = Join-Path $env:USERPROFILE ".gradle\gradle.properties"
if ((Test-Path $props) -and (Select-String -Path $props -Pattern "^mavenCentralUsername=" -Quiet)) {
    throw "$props already contains Maven Central settings. Remove them first to start over."
}

$user = Read-Host "Sonatype token username"
$secure = Read-Host "Sonatype token password" -AsSecureString
$pass = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure))
$name = Read-Host "Name for the signing key"
$email = Read-Host "E-mail for the signing key"

# Random passphrase for the key; it only lives in gradle.properties.
$keyPass = [Convert]::ToBase64String((1..32 | ForEach-Object { [byte](Get-Random -Maximum 256) }))
$batch = New-TemporaryFile
@"
%echo Generating JAGA signing key
Key-Type: EDDSA
Key-Curve: ed25519
Key-Usage: sign
Name-Real: $name
Name-Email: $email
Expire-Date: 3y
Passphrase: $keyPass
%commit
"@ | Set-Content -Path $batch -Encoding ascii
& $gpg --batch --pinentry-mode loopback --generate-key $batch
Remove-Item $batch

$keyId = (& $gpg --list-secret-keys --with-colons $email | Select-String "^sec" | Select-Object -Last 1).ToString().Split(":")[4]
& $gpg --keyserver hkps://keyserver.ubuntu.com --send-keys $keyId
& $gpg --keyserver hkps://keys.openpgp.org --send-keys $keyId

$armored = (& $gpg --batch --pinentry-mode loopback --passphrase $keyPass --export-secret-keys --armor $keyId) -join "\n"

New-Item -ItemType Directory -Force (Split-Path $props) | Out-Null
@"

# Maven Central (JAGA) - created by scripts/setup-maven-central.ps1
mavenCentralUsername=$user
mavenCentralPassword=$pass
signingInMemoryKey=$armored
signingInMemoryKeyPassword=$keyPass
"@ | Add-Content -Path $props -Encoding ascii

Write-Host "Done. Signing key $keyId created and uploaded; settings written to $props."
Write-Host "keys.openpgp.org sends a verification mail to $email - confirm it so the key is findable."
