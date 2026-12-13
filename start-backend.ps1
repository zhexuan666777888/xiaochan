$ErrorActionPreference = "Continue"
$OutputEncoding = [System.Text.Encoding]::UTF8
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch {}

$Host.UI.RawUI.WindowTitle = "小蚕惠生活 - 后端服务 (10234)"

$Root   = $PSScriptRoot
$LogDir = Join-Path $Root "logs"
if (-not (Test-Path $LogDir)) { New-Item -ItemType Directory -Path $LogDir -Force | Out-Null }

$BackendLog = Join-Path $LogDir "backend-console.log"
$BackendErr = Join-Path $LogDir "backend-console.err.log"

Write-Host "==========================================" -ForegroundColor Cyan
Write-Host "      小蚕惠生活 - 启动后端 (10234) ...    " -ForegroundColor Cyan
Write-Host "==========================================" -ForegroundColor Cyan
Write-Host ""

function Test-PortOpen {
    param([int]$Port, [int]$TimeoutMs = 800)
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $iar = $client.BeginConnect("127.0.0.1", $Port, $null, $null)
        if (-not $iar.AsyncWaitHandle.WaitOne($TimeoutMs, $false)) { return $false }
        $client.EndConnect($iar)
        return $true
    } catch { return $false } finally { $client.Close() }
}

if (Test-PortOpen -Port 10234) {
    Write-Host "后端已在运行（10234 已监听），无需重复启动。" -ForegroundColor Yellow
    Start-Sleep -Seconds 2
    exit 0
}

$javaHome = "C:\Program Files\Java\jdk-17"
if (-not (Test-Path (Join-Path $javaHome "bin\java.exe"))) { $javaHome = $env:JAVA_HOME }

$mvn = (Get-Command mvn.cmd -ErrorAction SilentlyContinue | Select-Object -First 1).Source
if (-not $mvn) {
    $mvn = (Get-ChildItem -Path "E:\", "C:\" -Filter "mvn.cmd" -Recurse -Depth 5 -ErrorAction SilentlyContinue | Select-Object -First 1).FullName
}

if (-not $mvn) {
    Write-Host "[错误] 找不到 mvn.cmd，请先安装 Maven 或把它加入 PATH。" -ForegroundColor Red
    Read-Host "按回车退出"
    exit 1
}

Write-Host "[信息] Maven     : $mvn" -ForegroundColor Green
Write-Host "[信息] JAVA_HOME : $javaHome" -ForegroundColor Green
Write-Host "[信息] 控制台输出会写入 logs\backend-console.log" -ForegroundColor Gray
Write-Host ""

$env:JAVA_HOME = $javaHome
$env:PATH = (Join-Path $javaHome "bin") + ";" + $env:PATH

# 前台运行，本窗口即是后端控制台；关掉窗口 = 停掉后端
& $mvn -f (Join-Path $Root "backend\pom.xml") spring-boot:run
