# Akliz server file access over SFTP, using WinSCP and the password saved by Save-AklizPassword.ps1.
#   .\akliz.ps1 list <remote-folder>
#   .\akliz.ps1 get  <remote-file> <local-folder-or-file>
#   .\akliz.ps1 put  <local-file>  <remote-folder-or-file>    (changes the server)
#   .\akliz.ps1 rm   <remote-file>                            (deletes one file; changes the server)
#   .\akliz.ps1 test                                          (read-only login check)
param(
    [Parameter(Mandatory, Position = 0)][ValidateSet('list', 'get', 'put', 'rm', 'test')][string]$Action,
    [Parameter(Position = 1)][string]$Path = '/',
    [Parameter(Position = 2)][string]$Target
)
$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$winscpDll = 'C:\Program Files (x86)\WinSCP\WinSCPnet.dll'
if (-not (Test-Path $winscpDll)) { throw "WinSCP not found at $winscpDll. Install it from winscp.net." }
$credFile = Join-Path $here 'akliz-credential.xml'
if (-not (Test-Path $credFile)) { throw 'No saved password yet. Run .\Save-AklizPassword.ps1 first.' }

Add-Type -Path $winscpDll
$config = Get-Content (Join-Path $here 'akliz-config.json') -Raw | ConvertFrom-Json
$cred = Import-Clixml $credFile

$options = New-Object WinSCP.SessionOptions -Property @{
    Protocol              = [WinSCP.Protocol]::Sftp
    HostName              = $config.HostName
    PortNumber            = $config.PortNumber
    UserName              = $config.UserName
    SecurePassword        = $cred.Password
    SshHostKeyFingerprint = $config.SshHostKeyFingerprint
}
$session = New-Object WinSCP.Session
try {
    $session.Open($options)
    switch ($Action) {
        'test' { Write-Host "Login OK. Home folder: $($session.HomePath)" }
        'list' {
            $session.ListDirectory($Path).Files |
                Where-Object { $_.Name -ne '..' } |
                Sort-Object @{ e = { -not $_.IsDirectory } }, Name |
                ForEach-Object {
                    $kind = if ($_.IsDirectory) { '<dir>' } else { '{0,10}' -f $_.Length }
                    '{0,-10} {1:yyyy-MM-dd HH:mm}  {2}' -f $kind, $_.LastWriteTime, $_.Name
                }
        }
        'get' {
            if (-not $Target) { $Target = (Get-Location).Path + '\' }
            $r = $session.GetFiles($session.EscapeFileMask($Path), $Target)
            $r.Check(); $r.Transfers | ForEach-Object { "Downloaded $($_.FileName) -> $($_.Destination)" }
        }
        'put' {
            if (-not $Target) { throw 'put needs a remote destination, e.g. /papermc/plugins/' }
            $r = $session.PutFiles($Path, $Target)
            $r.Check(); $r.Transfers | ForEach-Object { "Uploaded $($_.FileName) -> $($_.Destination)" }
        }
        'rm' {
            if ($Path -eq '/' -or $Path.EndsWith('/')) { throw 'rm needs one remote file, e.g. /papermc/plugins/Old.jar' }
            $info = $session.GetFileInfo($Path)
            if ($info.IsDirectory) { throw "$Path is a folder; rm only deletes single files." }
            $r = $session.RemoveFiles($session.EscapeFileMask($Path))
            $r.Check(); $r.Removals | ForEach-Object { "Deleted $($_.FileName)" }
        }
    }
}
finally { $session.Dispose() }
