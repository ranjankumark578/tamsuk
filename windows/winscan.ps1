# Scans one page with WIA and writes a JPEG to $Out.
# With -DeviceId the chosen scanner is used directly; without it the Windows scanner dialog opens.
param([Parameter(Mandatory=$true)][string]$Out, [int]$Dpi = 200, [string]$DeviceId = '')
$ErrorActionPreference = 'Stop'
if (Test-Path $Out) { Remove-Item $Out -Force }
$jpeg = '{B96B3CAE-0728-11D3-9D7B-0000F81EF32E}'
if ($DeviceId) {
  $dm = New-Object -ComObject WIA.DeviceManager
  $info = $dm.DeviceInfos | Where-Object { $_.DeviceID -eq $DeviceId } | Select-Object -First 1
  if (-not $info) { Write-Error 'Scanner not connected'; exit 3 }
  $item = $info.Connect().Items(1)
  foreach ($id in 6147, 6148) { try { $item.Properties.Item("$id").Value = $Dpi } catch {} }
  try { $item.Properties.Item('6146').Value = 1 } catch {}   # colour
  $img = $item.Transfer($jpeg)
} else {
  $dlg = New-Object -ComObject WIA.CommonDialog
  $img = $dlg.ShowAcquireImage(1, 1, 0x20000, $jpeg, $false, $true, $false)
}
if ($img -eq $null) { exit 2 }   # cancelled
$img.SaveFile($Out)
