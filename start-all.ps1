$ErrorActionPreference = "Continue"
$OutputEncoding = [System.Text.Encoding]::UTF8
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch {}

$Host.UI.RawUI.WindowTitle = "小蚕惠生活 - 一键启动"

$Root        = $PSScriptRoot
$LogDir      = Join-Path $Root "logs"
$BackendLog  = Join-Path $LogDir "backend-console.log"
$BackendErr  = Join-Path $LogDir "backend-console.err.log"
$FrontendLog = Join-Path $LogDir "frontend-console.log"
$FrontendErr = Join-Path $LogDir "frontend-console.err.log"
$PidFile     = Join-Path $LogDir "services.pid"

if (-not (Test-Path $LogDir)) { New-Item -ItemType Directory -Path $LogDir -Force | Out-Null }

Write-Host "========================================================" -ForegroundColor Cyan
Write-Host "        小蚕惠生活 - 一键启动（后端 10234 / 前端 5173）  " -ForegroundColor Cyan
Write-Host "========================================================" -ForegroundColor Cyan
Write-Host ""

# ---------------------------------------------------------------
# 工具函数
# ---------------------------------------------------------------
function Test-PortOpen {
    param([int]$Port, [int]$TimeoutMs = 800)
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $iar = $client.BeginConnect("127.0.0.1", $Port, $null, $null)
        if (-not $iar.AsyncWaitHandle.WaitOne($TimeoutMs, $false)) { return $false }
        $client.EndConnect($iar)
        return $true
    } catch {
        return $false
    } finally {
        $client.Close()
    }
}

function Wait-Port {
    param([int]$Port, [int]$TimeoutSec = 120)
    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    while ((Get-Date) -lt $deadline) {
        if (Test-PortOpen -Port $Port) { return $true }
        Start-Sleep -Milliseconds 700
    }
    return $false
}

# 定位 Maven
function Find-Maven {
    $onPath = Get-Command mvn.cmd -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($onPath -and (Test-Path $onPath.Source)) { return $onPath.Source }

    # 优先检测本机已知与常见 Maven 路径，0.01秒直达，避免全盘递归扫描耗时数十秒
    $knownPaths = @(
        "E:\apache-maven-3.9.16\bin\mvn.cmd",
        "C:\Program Files\apache-maven-3.9.16\bin\mvn.cmd",
        "C:\apache-maven-3.9.16\bin\mvn.cmd"
    )
    foreach ($kp in $knownPaths) {
        if ($kp -and (Test-Path $kp)) { return $kp }
    }

    # 快速通配已知层级
    $fastSearch = @(
        (Get-ChildItem -Path "E:\*\apache-maven*\bin\mvn.cmd" -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName),
        (Get-ChildItem -Path "E:\apache-maven*\bin\mvn.cmd" -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName),
        (Get-ChildItem -Path "C:\Program Files\apache-maven*\bin\mvn.cmd" -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName),
        (Get-ChildItem -Path "C:\apache-maven*\bin\mvn.cmd" -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName)
    )
    foreach ($c in $fastSearch) { if ($c -and (Test-Path $c)) { return $c } }

    # 兜底浅层搜索（限制深度为 3）
    $fallback = (Get-ChildItem -Path "E:\", "C:\" -Filter "mvn.cmd" -Recurse -Depth 3 -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName)
    foreach ($c in $fallback) { if ($c -and (Test-Path $c)) { return $c } }
    return $null
}

# 定位 JDK（17 优先）
function Find-JavaHome {
    $cands = @(
        "C:\Program Files\Java\jdk-17",
        "C:\Program Files\Java\jdk-21",
        (Join-Path $env:LOCALAPPDATA "Programs\Eclipse Adoptium\jdk-17"),
        $env:JAVA_HOME
    )
    foreach ($c in $cands) {
        if ($c -and (Test-Path (Join-Path $c "bin\java.exe"))) { return $c }
    }
    return $null
}

# 定位 Node/npm
function Find-Npm {
    $cands = @()
    $onPath = Get-Command npm.cmd -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($onPath) { $cands += $onPath.Source }
    foreach ($c in $cands) { if ($c -and (Test-Path $c)) { return $c } }
    return $null
}

# 用「cmd /s /c 包一层」启动，服务脱离本窗口，关窗不会被杀
#
# 这条命令的写法踩了不少坑，全部记在这里：
#
# 1) 引号：必须用  '/s /c "' + $CommandLine + '"'  —— 整条命令被一对引号包住，
#    cmd 会剥掉最外层那对，内部的 " 原样保留。这是唯一能可靠传递
#    「带空格/中文的路径 + && 串联 + 重定向」的写法。反面教材：
#      '/c "' + $cmd + '"'  -> .NET 把内部引号转义成 \"，cmd 报
#                              '\"E:\...\mvn.cmd\"' 不是内部或外部命令
#      '/c ' + $cmd         -> 多段带引号命令被拆坏，报「文件名、目录名或卷标语法不正确」
#
# 2) 日志重定向：交给 cmd 自己用 `> file 2>&1`。
#    不要用 Start-Process -RedirectStandardOutput（会因 env 字典 Path/PATH 大小写冲突抛
#      "Item has already been added. Key in dictionary: 'Path'"），
#    也不要用 PowerShell 的 OutputDataReceived 委托或 BackgroundWorker + StreamWriter
#    （脚本结束即失效 / 拿不到输出，日志恒为 0 字节）。
#    cmd 自己的重定向最简单、最稳，且服务脱离本脚本后照常写盘。
#
# 3) PATH：命令里显式把 JDK / node 目录前置，避免依赖父进程 PATH。
#
# 4) 关于「脱离父进程」：
#    曾经试过 CREATE_BREAKAWAY_FROM_JOB 想彻底脱离宿主 Job，但实测在某些宿主
#    （如 WorkBuddy 的 Job Object）里系统会直接拒绝，CreateProcess 返回
#      err=5 (ERROR_ACCESS_DENIED)
#    因为那个 Job 没有设置 JOB_OBJECT_LIMIT_BREAKAWAY_OK，这是 OS 层硬限制，
#    脚本无法绕过。好在**双击 .bat 时父进程是 explorer.exe，根本不在 Job 里**，
#    所以正常使用不受影响；只有从带 Job 的宿主里调用时才会被连带回收。
#    结论：保持普通 CreateProcess 即可，不要再加 breakaway。
# ------------------------------------------------------------------

function Start-HiddenService {
    param(
        [string]$CommandLine,
        [string]$WorkDir,
        [string]$StdOutFile,
        [string]$StdErrFile
    )

    $full = $CommandLine +
            ' > "' + $StdOutFile + '"' +
            ' 2> "' + $StdErrFile + '"'

    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName         = "cmd.exe"
    $psi.Arguments        = '/s /c "' + $full + '"'
    $psi.WorkingDirectory = $WorkDir
    $psi.UseShellExecute  = $false
    $psi.CreateNoWindow   = $true
    # 刻意 *不* 重定向：让子进程自己写文件，脱离本脚本后也能继续写
    $psi.RedirectStandardOutput = $false
    $psi.RedirectStandardError  = $false

    $proc = New-Object System.Diagnostics.Process
    $proc.StartInfo = $psi
    [void]$proc.Start()
    return $proc
}

# 取某个进程「带着自己启动的全部后代进程」（用于写 PID 文件）
function Get-DescendantPids {
    param([int]$RootPid)
    $all = @()
    $queue = New-Object System.Collections.Queue
    $queue.Enqueue($RootPid)
    $seen = @{}
    while ($queue.Count -gt 0) {
        $cur = [int]$queue.Dequeue()
        if ($seen.ContainsKey($cur)) { continue }
        $seen[$cur] = $true
        $all += $cur
        $kids = Get-CimInstance Win32_Process -Filter "ParentProcessId=$cur" -ErrorAction SilentlyContinue
        foreach ($k in $kids) { $queue.Enqueue([int]$k.ProcessId) }
    }
    return $all
}

$startedPids = @()

# ---------------------------------------------------------------
# 1. 后端
# ---------------------------------------------------------------
Write-Host "[1/3] 后端（端口 10234）..." -ForegroundColor Green
if (Test-PortOpen -Port 10234) {
    Write-Host "      已在运行，跳过。" -ForegroundColor Yellow
} else {
    $mvn = Find-Maven
    $javaHome = Find-JavaHome

    if (-not $mvn) {
        Write-Host "      [错误] 找不到 mvn.cmd，请先安装 Maven 或把它加入 PATH。" -ForegroundColor Red
    } elseif (-not $javaHome) {
        Write-Host "      [错误] 找不到 JDK（需要 bin\java.exe），请检查 JAVA_HOME。" -ForegroundColor Red
    } else {
        Write-Host "      Maven     : $mvn" -ForegroundColor DarkGray
        Write-Host "      JAVA_HOME : $javaHome" -ForegroundColor DarkGray

        # 清掉旧日志，避免把上次的输出看成本次结果
        foreach ($f in @($BackendLog, $BackendErr)) {
            if (Test-Path $f) { Remove-Item $f -Force -ErrorAction SilentlyContinue }
        }

        # 关键：必须屏蔽 SERVER__PORT / SERVER_PORT 这类环境变量！
        #
        # 坑：WorkBuddy / IDE 会话会往子进程注入 SERVER__PORT=55677（那是 WorkBuddy 自己
        # 的监听端口）。Spring Boot 的「宽松绑定」会把 SERVER__PORT 当成 server.port，
        # 于是后端跑去绑 55677 —— 结果既要和 WorkBuddy 抢端口，报
        #   APPLICATION FAILED TO START: Web server failed to start. Port 55677 was already in use.
        # 又不会监听 10234，一键启动就永远等不到后端。
        #
        # 处理：① 用 set 清空这两个变量；② 再用 --server.port=10234 显式指定，
        # 命令行参数优先级最高，双重保险。
        $backendCmd = 'set "JAVA_HOME=' + $javaHome + '"' +
                      ' && set SERVER__PORT=' +
                      ' && set SERVER_PORT=' +
                      ' && set "PATH=' + $javaHome + '\bin;%PATH%"' +
                      ' && cd /d "' + (Join-Path $Root "backend") + '"' +
                      ' && "' + $mvn + '" spring-boot:run -Dspring-boot.run.arguments=--server.port=10234'

        $bp = Start-HiddenService -CommandLine $backendCmd `
                                  -WorkDir (Join-Path $Root "backend") `
                                  -StdOutFile $BackendLog `
                                  -StdErrFile $BackendErr
        Write-Host "      已启动（引导进程 PID $($bp.Id)），等待端口 10234 就绪 ..." -ForegroundColor DarkGray

        if (Wait-Port -Port 10234 -TimeoutSec 240) {
            Write-Host "      后端已就绪：http://127.0.0.1:10234" -ForegroundColor Green
            $startedPids += (Get-DescendantPids -RootPid $bp.Id)
        } else {
            Write-Host "      [警告] 240 秒内端口 10234 未就绪，请看 logs\backend-console.log" -ForegroundColor Red
            $startedPids += $bp.Id
        }
    }
}

# ---------------------------------------------------------------
# 2. 前端
# ---------------------------------------------------------------
Write-Host "[2/3] 前端（端口 5173）..." -ForegroundColor Green
if (Test-PortOpen -Port 5173) {
    Write-Host "      已在运行，跳过。" -ForegroundColor Yellow
} else {
    $npm = Find-Npm
    $viteCmd = Join-Path $Root "frontend\node_modules\.bin\vite.cmd"
    $nodeDir = if ($npm) { Split-Path $npm -Parent } else { $null }

    if (-not (Test-Path $viteCmd)) {
        Write-Host "      [错误] 找不到 frontend\node_modules\.bin\vite.cmd，请先在 frontend 目录执行 npm install。" -ForegroundColor Red
    } elseif (-not $npm) {
        Write-Host "      [错误] 找不到 npm.cmd，请先安装 Node.js 或把它加入 PATH。" -ForegroundColor Red
    } else {
        Write-Host "      npm       : $npm" -ForegroundColor DarkGray
        Write-Host "      vite      : $viteCmd" -ForegroundColor DarkGray

        foreach ($f in @($FrontendLog, $FrontendErr)) {
            if (Test-Path $f) { Remove-Item $f -Force -ErrorAction SilentlyContinue }
        }

        # 同样：清掉 SERVER__PORT，并把 node 目录塞进 PATH，避免 cmd 里调不到 node
        $frontendCmd = 'set SERVER__PORT=' +
                       ' && set SERVER_PORT=' +
                       ' && set "PATH=' + $nodeDir + ';%PATH%"' +
                       ' && cd /d "' + (Join-Path $Root "frontend") + '"' +
                       ' && "' + $viteCmd + '" --host 127.0.0.1 --port 5173'

        $fp = Start-HiddenService -CommandLine $frontendCmd `
                                  -WorkDir (Join-Path $Root "frontend") `
                                  -StdOutFile $FrontendLog `
                                  -StdErrFile $FrontendErr
        Write-Host "      已启动（引导进程 PID $($fp.Id)），等待端口 5173 就绪 ..." -ForegroundColor DarkGray

        if (Wait-Port -Port 5173 -TimeoutSec 120) {
            Write-Host "      前端已就绪：http://localhost:5173" -ForegroundColor Green
            $startedPids += (Get-DescendantPids -RootPid $fp.Id)
        } else {
            Write-Host "      [警告] 120 秒内端口 5173 未就绪，请看 logs\frontend-console.log" -ForegroundColor Red
            $startedPids += $fp.Id
        }
    }
}

# ---------------------------------------------------------------
# 3. 写 PID 文件 + 打开浏览器
# ---------------------------------------------------------------
$startedPids = $startedPids | Where-Object { $_ } | Select-Object -Unique
if ($startedPids.Count -gt 0) {
    $startedPids | ForEach-Object { $_.ToString() } | Set-Content -Path $PidFile -Encoding ASCII
    Write-Host ""
    Write-Host "      已记录 PID（$($startedPids.Count) 个）-> logs\services.pid" -ForegroundColor DarkGray
}

Write-Host ""
Write-Host "[3/3] 打开浏览器 ..." -ForegroundColor Cyan
$backendOk  = Test-PortOpen -Port 10234
$frontendOk = Test-PortOpen -Port 5173

if ($frontendOk) {
    Start-Process "http://localhost:5173"
    Write-Host "      已打开 http://localhost:5173" -ForegroundColor Green
} elseif ($backendOk) {
    Write-Host "      前端还没起来，未自动打开；稍后手动访问 http://localhost:5173" -ForegroundColor Yellow
} else {
    Write-Host "      两个服务都没响应，请检查 logs 目录下的日志。" -ForegroundColor Red
}

Write-Host ""
Write-Host "========================================================" -ForegroundColor Green
Write-Host "  访问地址 :  http://localhost:5173" -ForegroundColor Green
Write-Host "  监控管理 :  http://localhost:5173/monitor" -ForegroundColor Green
Write-Host "  日志目录 :  $LogDir" -ForegroundColor Green
Write-Host "========================================================" -ForegroundColor Green
Write-Host ""
Write-Host "服务已在后台常驻，可以直接关掉这个窗口，不影响运行。" -ForegroundColor DarkGray
Write-Host "停止服务请双击：一键停止系统.bat" -ForegroundColor DarkGray
Write-Host ""
Start-Sleep -Seconds 3
