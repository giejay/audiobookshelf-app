# Creates a release signing key for this fork and stores it as GitHub
# repository secrets, so the "Build APK" workflow makes signed release APKs
# that install as updates over each other. The password is random and is
# never printed. Needs the GitHub CLI (gh, logged in) and a JDK (keytool).
#
#   .\scripts\create-release-key.ps1 -Repo giejay/audiobookshelf-app
#
# Keep the keystore it writes (and the password it saves next to it) if you
# ever want to sign builds yourself; CI only needs the secrets.
param(
  [Parameter(Mandatory = $true)][string]$Repo,
  [string]$OutDir = (Join-Path $HOME ".audiobookshelf-signing"),
  [string]$Alias = "audiobookshelf"
)
$ErrorActionPreference = "Stop"

$keytool = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin\keytool.exe" } else { "keytool" }
$keystore = Join-Path $OutDir "release.keystore"
if (Test-Path $keystore) { throw "$keystore already exists; remove it first to start over" }
New-Item -ItemType Directory -Force $OutDir | Out-Null

# 32 random characters; keystore and key share it (PKCS12 needs that anyway)
$bytes = New-Object byte[] 24
[System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
$password = [Convert]::ToBase64String($bytes) -replace '[+/=]', 'x'

& $keytool -genkeypair -v -keystore $keystore -storetype PKCS12 -alias $Alias -keyalg RSA -keysize 4096 -validity 10000 `
  -dname "CN=Audiobookshelf fork" -storepass $password -keypass $password | Out-Null
if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
Set-Content -Path (Join-Path $OutDir "password.txt") -Value $password -NoNewline -Encoding ascii

# --body, not a pipe: Windows PowerShell adds CRLF to piped text, which ends
# up in the secret and breaks base64 -d and the passwords
$secrets = [ordered]@{
  RELEASE_KEYSTORE_BASE64   = [Convert]::ToBase64String([IO.File]::ReadAllBytes($keystore))
  RELEASE_KEYSTORE_PASSWORD = $password
  RELEASE_KEY_PASSWORD      = $password
  RELEASE_KEY_ALIAS         = $Alias
}
foreach ($name in $secrets.Keys) {
  gh secret set $name --repo $Repo --body $secrets[$name]
  if ($LASTEXITCODE -ne 0) { throw "setting $name failed" }
}

"Keystore written to $keystore (password in password.txt next to it)"
"Secrets set on $Repo; the next Build APK run makes a signed release APK"
