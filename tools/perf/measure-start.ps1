# Copyright 2026 The EditorCut Desktop authors. Apache-2.0.
# Measures how long an installed or unpacked copy of the app takes to start, and the memory it uses on Home.
#   powershell -ExecutionPolicy Bypass -File tools\perf\measure-start.ps1 -App "C:\...\EditorCut Desktop.exe" -Runs 7
# For each start: time until the window is on screen, time until the window shows the finished Home screen
# (the picture stops changing), and memory after 6 seconds. Uses its own empty settings folder and closes
# only the programs it started itself. With -Compare "other.exe" both are started in turns, so a busy
# computer slows both down equally.
param([Parameter(Mandatory)][string]$App, [string]$Compare = "", [int]$Runs = 7, [string]$Arguments = "", [string]$Picture = "")

Add-Type -AssemblyName System.Drawing
Add-Type -ReferencedAssemblies System.Drawing @"
using System; using System.Collections.Generic; using System.Drawing; using System.Runtime.InteropServices; using System.Text;
public static class Win {
  delegate bool Cb(IntPtr h, IntPtr l);
  [DllImport("user32.dll")] static extern bool EnumWindows(Cb cb, IntPtr l);
  [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr h);
  [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
  [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetWindowText(IntPtr h, StringBuilder s, int n);
  [DllImport("user32.dll")] static extern bool GetWindowRect(IntPtr h, out RECT r);
  [DllImport("user32.dll")] static extern bool PrintWindow(IntPtr h, IntPtr dc, uint flags);
  [DllImport("user32.dll")] public static extern bool PostMessage(IntPtr h, uint m, IntPtr w, IntPtr l);
  [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
  public struct RECT { public int L, T, R, B; }
  public static IntPtr Find(HashSet<uint> pids, string title) {
    IntPtr found = IntPtr.Zero;
    EnumWindows((h, l) => {
      uint p; GetWindowThreadProcessId(h, out p);
      if (pids.Contains(p) && IsWindowVisible(h)) {
        var s = new StringBuilder(200); GetWindowText(h, s, 200);
        if (s.ToString().Contains(title)) { found = h; return false; }
      }
      return true;
    }, IntPtr.Zero);
    return found;
  }
  // Number of different colours in the left third: 1-3 for an empty window or the logo, many for the Home screen.
  public static int Colours(IntPtr h, string save) {
    RECT r; GetWindowRect(h, out r); int w = r.R - r.L, t = r.B - r.T; if (w < 50 || t < 50) return 0;
    using (var b = new Bitmap(w, t)) {
      using (var g = Graphics.FromImage(b)) { var dc = g.GetHdc(); PrintWindow(h, dc, 2); g.ReleaseHdc(dc); }
      var set = new HashSet<int>();
      for (int y = t / 8; y < t - 10; y += 7) for (int x = 10; x < w / 3; x += 5) set.Add(b.GetPixel(x, y).ToArgb());
      if (!String.IsNullOrEmpty(save)) b.Save(save);
      return set.Count;
    }
  }
}
"@
[void][Win]::SetProcessDPIAware()

function Family([int]$root) {
  $set = New-Object 'System.Collections.Generic.HashSet[uint32]'
  [void]$set.Add([uint32]$root)
  Get-CimInstance Win32_Process -Filter "ParentProcessId=$root" | ForEach-Object { [void]$set.Add([uint32]$_.ProcessId) }
  , $set
}

$data = Join-Path $env:TEMP ("ec-perf-" + [guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory $data | Out-Null
$env:APPDATA = "$data\roaming"; $env:LOCALAPPDATA = "$data\local"
New-Item -ItemType Directory $env:APPDATA, $env:LOCALAPPDATA | Out-Null

function Measure-Start([string]$exe, [string]$shot) {
  $name = [IO.Path]::GetFileNameWithoutExtension($exe)
  $clock = [Diagnostics.Stopwatch]::StartNew()
  $p = if ($Arguments) { Start-Process $exe -ArgumentList $Arguments -PassThru } else { Start-Process $exe -PassThru }
  $h = [IntPtr]::Zero
  while ($h -eq [IntPtr]::Zero -and $clock.ElapsedMilliseconds -lt 20000) {
    $ids = New-Object 'System.Collections.Generic.HashSet[uint32]'
    [Diagnostics.Process]::GetProcessesByName($name) | ForEach-Object { [void]$ids.Add([uint32]$_.Id) }
    $h = [Win]::Find($ids, "EditorCut"); if ($h -eq [IntPtr]::Zero) { Start-Sleep -Milliseconds 8 }
  }
  $window = $clock.ElapsedMilliseconds; $content = -1
  while ($clock.ElapsedMilliseconds -lt 20000) { if ([Win]::Colours($h, $null) -ge 25) { $content = $clock.ElapsedMilliseconds; break }; Start-Sleep -Milliseconds 5 }
  Start-Sleep -Milliseconds 2500
  if ($shot) { [void][Win]::Colours($h, $shot) }
  $ids = Family $p.Id
  $procs = Get-Process -Id ([int[]]@($ids)) -ErrorAction SilentlyContinue
  $ws = ($procs | Measure-Object WorkingSet64 -Sum).Sum / 1MB; $priv = ($procs | Measure-Object PrivateMemorySize64 -Sum).Sum / 1MB
  [void][Win]::PostMessage($h, 0x10, [IntPtr]::Zero, [IntPtr]::Zero)
  if (-not $p.WaitForExit(4000)) { $procs | Stop-Process -Force -ErrorAction SilentlyContinue }
  [pscustomobject]@{ WindowMs = $window; HomeMs = $content; RamMB = [int]$ws; PrivateMB = [int]$priv }
}

function Median($v) { $s = @($v | Sort-Object); $s[[int][Math]::Floor(($s.Count - 1) / 2)] }
$apps = @($App); if ($Compare) { $apps += $Compare }
$rows = @{}; $apps | ForEach-Object { $rows[$_] = @() }
for ($i = 0; $i -lt $Runs; $i++) { foreach ($a in $apps) { $rows[$a] += Measure-Start $a $(if ($i -eq 0 -and $a -eq $App) { $Picture } else { "" }) } }
foreach ($a in $apps) {
  "`n$a"
  ($rows[$a] | Format-Table -AutoSize | Out-String).Trim()
  # The first start reads the files from disk and is not counted.
  $rest = if ($Runs -gt 2) { $rows[$a] | Select-Object -Skip 1 } else { $rows[$a] }
  "median: window $(Median $rest.WindowMs) ms, Home $(Median $rest.HomeMs) ms, RAM $(Median $rest.RamMB) MB, private $(Median $rest.PrivateMB) MB"
}
Remove-Item -Recurse -Force $data -ErrorAction SilentlyContinue
