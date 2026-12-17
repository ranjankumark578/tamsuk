# Lists installed printers (with USB / network type) and connected WIA scanners as JSON
$ErrorActionPreference = 'SilentlyContinue'
$ports = @{}; Get-PrinterPort | ForEach-Object { $ports[$_.Name] = $_ }
$default = (Get-CimInstance Win32_Printer | Where-Object Default).Name
$printers = @(Get-Printer | ForEach-Object {
  $p = $ports[$_.PortName]; $n = $_.PortName
  $type = if ($n -match '^(USB|DOT4|BTH)') { 'USB (wire)' }
          elseif ($p -and $p.PrinterHostAddress) { 'Network (Wi-Fi/LAN)' }
          elseif ($n -match '^(WSD|IP_|\d+\.\d+)') { 'Network (Wi-Fi/LAN)' }
          elseif ($n -match '^(LPT|COM)') { 'Cable (' + $n + ')' }
          elseif ($n -match '^(PORTPROMPT|FILE|nul)') { 'Virtual (PDF/file)' }
          else { 'Other' }
  [pscustomobject]@{ name = $_.Name; port = $n; type = $type; status = [string]$_.PrinterStatus; isDefault = ($_.Name -eq $default) }
})
$scanners = @()
$dm = New-Object -ComObject WIA.DeviceManager
foreach ($d in $dm.DeviceInfos) {
  if ($d.Type -eq 1) { $scanners += [pscustomobject]@{ id = $d.DeviceID; name = [string]$d.Properties.Item('Name').Value } }
}
[pscustomobject]@{ printers = $printers; scanners = $scanners } | ConvertTo-Json -Depth 4 -Compress
