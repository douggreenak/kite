# Waits for Splatter to close, installs the new version and opens it again.
param([int]$First, [int]$Second, [string]$Installer, [string]$App, [string]$Then)
foreach ($p in @($First, $Second)) { if ($p -gt 0) { Wait-Process -Id $p -Timeout 60 -ErrorAction SilentlyContinue } }
$r = Start-Process msiexec.exe -ArgumentList "/i `"$Installer`" /passive /norestart" -Wait -PassThru
Write-Output "The installer ended with $($r.ExitCode)"
if ($Then) { Start-Process -FilePath $App -ArgumentList "--$Then" } else { Start-Process -FilePath $App }
