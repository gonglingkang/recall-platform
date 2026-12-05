# 停止本项目的前后端与企微长连接服务（按端口找监听进程，连子进程一起结束）
param([int[]]$Ports = @(20020, 5173, 20100))
foreach ($p in $Ports) {
    $conns = Get-NetTCPConnection -State Listen -LocalPort $p -ErrorAction SilentlyContinue
    foreach ($c in $conns) {
        Write-Host "停止端口 $p 上的进程 $($c.OwningProcess)"
        taskkill /PID $c.OwningProcess /T /F 2>&1 | Out-Null
    }
}
