param([Parameter(Mandatory=$true)][string]$Cmd)
$log = "d:\myself\pkqb\vm-send.log"
function L([string]$m){ Add-Content -Path $log -Value ("{0}  {1}" -f (Get-Date -Format "HH:mm:ss.fff"), $m) }

function Send-ViaKeybd([string]$text) {
  $count = 0
  foreach ($ch in $text.ToCharArray()) {
    $vk = [W3]::VkKeyScan($ch)
    $vkc = $vk -band 0xFF
    $shift = ($vk -band 0x100) -ne 0
    if ($shift) { [W3]::keybd_event(0x10, 0, 0, [IntPtr]::Zero) }
    [W3]::keybd_event($vkc, 0, 0, [IntPtr]::Zero)
    [W3]::keybd_event($vkc, 0, 0x0002, [IntPtr]::Zero)
    if ($shift) { [W3]::keybd_event(0x10, 0, 0x0002, [IntPtr]::Zero) }
    Start-Sleep -Milliseconds 15
    $count++
  }
  [W3]::keybd_event(0x0D, 0, 0, [IntPtr]::Zero)
  Start-Sleep -Milliseconds 50
  [W3]::keybd_event(0x0D, 0, 0x0002, [IntPtr]::Zero)
  L "keybd sent $count chars"
}

L "start Cmd=$Cmd"
try {
  Add-Type @"
using System;
using System.Runtime.InteropServices;
public class W3 {
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern bool BringWindowToTop(IntPtr h);
  [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int n);
  [DllImport("user32.dll")] public static extern void SwitchToThisWindow(IntPtr h, bool f);
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void mouse_event(uint f, int x, int y, uint d, IntPtr e);
  [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out RECT r);
  [DllImport("user32.dll")] public static extern bool IsIconic(IntPtr h);
  [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
  [DllImport("user32.dll")] public static extern short VkKeyScan(char c);
  [DllImport("user32.dll")] public static extern void keybd_event(byte bVk, byte bScan, uint dwFlags, IntPtr dwExtraInfo);
  [StructLayout(LayoutKind.Sequential)] public struct RECT { public int L,T,R,B; }
}
"@
  $p = Get-Process -Name vmware -ErrorAction Stop | Where-Object { $_.MainWindowTitle -like "*jenkins*" } | Select-Object -First 1
  if (-not $p) { L "no vmware window"; exit 1 }
  $h = [IntPtr]$p.MainWindowHandle
  L "hwnd=$h"
  if ([W3]::IsIconic($h)) { [void][W3]::ShowWindow($h, 9) }
  [void][W3]::SwitchToThisWindow($h, $true)
  Start-Sleep -Milliseconds 300
  [void][W3]::BringWindowToTop($h)
  [void][W3]::SetForegroundWindow($h)
  Start-Sleep -Milliseconds 900
  $fg = [W3]::GetForegroundWindow()
  L "foreground hwnd=$fg (target=$h) match=$($fg -eq $h)"
  # Ctrl+G grabs keyboard input into the VM (VMware official shortcut, no coordinate needed)
  [W3]::keybd_event(0x11, 0, 0, [IntPtr]::Zero)
  [W3]::keybd_event(0x47, 0, 0, [IntPtr]::Zero)
  Start-Sleep -Milliseconds 80
  [W3]::keybd_event(0x47, 0, 0x0002, [IntPtr]::Zero)
  [W3]::keybd_event(0x11, 0, 0x0002, [IntPtr]::Zero)
  L "sent Ctrl+G"
  Start-Sleep -Milliseconds 1100
  Send-ViaKeybd $Cmd
  Start-Sleep -Milliseconds 1300
  L "DONE"
} catch { L "ERR: $($_.Exception.Message)" }
