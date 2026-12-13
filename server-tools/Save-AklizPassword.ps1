# Saves your Akliz SFTP password on this PC, encrypted with your Windows login (DPAPI).
# Only your Windows account on this PC can decrypt it. Run it yourself; never paste the password in chat.
$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$config = Get-Content (Join-Path $here 'akliz-config.json') -Raw | ConvertFrom-Json
$secure = Read-Host "Akliz SFTP password for $($config.UserName) (typing is hidden)" -AsSecureString
if ($secure.Length -eq 0) { throw 'No password entered. Nothing saved.' }
$cred = New-Object System.Management.Automation.PSCredential($config.UserName, $secure)
$cred | Export-Clixml -Path (Join-Path $here 'akliz-credential.xml')
Write-Host 'Saved. Testing the login with a read-only listing...'
& (Join-Path $here 'akliz.ps1') list /
