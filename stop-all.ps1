$ErrorActionPreference = "Continue"
$OutputEncoding = [System.Text.Encoding]::UTF8
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch {}

$Host.UI.RawUI.WindowTitle = "小蚕惠生活 - 一键停止"

$Root    = $PSScriptRoot
$LogDir  = Join-Path $Root "logs"
$PidFile = Join-Path $LogDir "services.pid"

Write-Host "========================================================" -ForegroundColor Yellow
Write-Host "        小蚕惠生活 - 停止全部服务                        " -ForegroundColor Yellow
Write-Host "========================================================" -ForegroundColor Yellow
Write-Host ""

# 停一个进程树（含所有后代：cmd -> java / node）
# 注意：参数名不能叫 procId/PID —— PowerShell 变量大小写不敏感，$PID 是只读自动变量
function Stop-Tree {
    param([int]$TargetPid, [string]$Label)
    try {
        $children = Get-CimInstance Win32_Process -Filter "ParentProcessId=$TargetPid" -ErrorAction SilentlyContinue
        foreach ($child in $children) {
            Stop-Tree -TargetPid ([int]$child.ProcessId) -Label "$Label (child)"
        }
        $proc = Get-Process -Id $TargetPid -ErrorAction SilentlyContinue
        if ($proc) {
            Stop-Process -Id $TargetPid -Force -ErrorAction SilentlyContinue
            Write-Host "  已停止 $Label -> PID $TargetPid ($($proc.ProcessName))" -ForegroundColor Green
        }
    } catch {
        # 进程可能已退出
    }
}

function Get-PortOwner {
    param([int]$Port)
    $conns = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
    if (-not $conns) {
        $conns = Get-NetTCPConnection -LocalPort $Port -ErrorAction SilentlyContinue
    }
    if (-not $conns) { return @() }
    return ($conns | Select-Object -ExpandProperty OwningProcess -Unique | Where-Object { $_ -and $_ -ne 0 })
}

# 1) 先按 PID 文件停进程树（最干净）
if (Test-Path $PidFile) {
    $saved = Get-Content $PidFile -ErrorAction SilentlyContinue | Where-Object { $_ -match '^\d+$' }
    if ($saved) {
        Write-Host "  读取钉住的 PID: $($saved -join ', ')" -ForegroundColor Gray
        foreach ($id in $saved) {
            Stop-Tree -TargetPid ([int]$id) -Label "服务进程"
        }
    }
    Remove-Item $PidFile -Force -ErrorAction SilentlyContinue
} else {
    Write-Host "  未找到 PID 文件，改用端口扫描。" -ForegroundColor Gray
}

Start-Sleep -Milliseconds 800

# 2) 再按端口兜底，杀掉仍然占着 10234/5173 的进程
foreach ($port in @(10234, 5173)) {
    $owners = Get-PortOwner -Port $port
    if ($owners.Count -gt 0) {
        Write-Host "  端口 $port 仍被占用，正在清理 ..." -ForegroundColor Yellow
        foreach ($owner in $owners) {
            Stop-Tree -TargetPid ([int]$owner) -Label "占用端口 $port"
        }
    } else {
        Write-Host "  端口 $port 已释放。" -ForegroundColor Gray
    }
}

Start-Sleep -Milliseconds 800

# 3) 复核
$still = @()
foreach ($port in @(10234, 5173)) {
    if ((Get-PortOwner -Port $port).Count -gt 0) { $still += $port }
}
Write-Host ""
if ($still.Count -eq 0) {
    Write-Host "全部服务已停止，端口 10234 / 5173 均已释放。" -ForegroundColor Green
} else {
    Write-Host "以下端口仍被占用：$($still -join ', ')  可稍等几秒后重试。" -ForegroundColor Red
}
Write-Host ""
Start-Sleep -Seconds 2
