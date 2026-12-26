<#
.SYNOPSIS
    Kiem thu tu dong toan bo REST API va ma tran phan quyen RBAC (ADMIN / OPERATOR / VIEWER)
    cho CDN_Nhom30 Server (Phu trach: Vo Hoang Phuc).
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File .\scripts\test-backend-api.ps1
    powershell -ExecutionPolicy Bypass -File .\scripts\test-backend-api.ps1 -BaseUrl "http://localhost:8080/Server"
#>
param(
    [string]$BaseUrl = "http://localhost:8080/Server"
)

$ErrorActionPreference = "Continue"
$passed = 0
$failed = 0

function Invoke-Api {
    param(
        [string]$Method,
        [string]$Path,
        [object]$Body = $null,
        [Microsoft.PowerShell.Commands.WebRequestSession]$Session = $null
    )
    $uri = "$BaseUrl$Path"
    $params = @{
        Uri         = $uri
        Method      = $Method
        ErrorAction = "Stop"
    }
    if ($Session) { $params["WebSession"] = $Session }
    if ($null -ne $Body) {
        $params["ContentType"] = "application/json; charset=utf-8"
        $params["Body"] = ([System.Text.Encoding]::UTF8.GetBytes(($Body | ConvertTo-Json -Depth 5)))
    }
    try {
        $resp = Invoke-WebRequest @params
        $json = $null
        try { $json = $resp.Content | ConvertFrom-Json } catch {}
        return @{ Status = [int]$resp.StatusCode; Json = $json; Raw = $resp.Content }
    } catch {
        $status = 0
        $raw = ""
        if ($_.Exception.Response) {
            $status = [int]$_.Exception.Response.StatusCode
            try {
                $stream = $_.Exception.Response.GetResponseStream()
                $reader = New-Object System.IO.StreamReader($stream, [System.Text.Encoding]::UTF8)
                $raw = $reader.ReadToEnd()
                $reader.Close()
            } catch {}
        }
        $json = $null
        try { $json = $raw | ConvertFrom-Json } catch {}
        return @{ Status = $status; Json = $json; Raw = $raw }
    }
}

function Assert-Status {
    param([string]$Name, [int]$Actual, [int]$Expected)
    if ($Actual -eq $Expected) {
        Write-Host "[PASS] $Name (HTTP $Actual)" -ForegroundColor Green
        $script:passed++
    } else {
        Write-Host "[FAIL] $Name -> Expected HTTP $Expected, got HTTP $Actual" -ForegroundColor Red
        $script:failed++
    }
}

Write-Host "============================================================" -ForegroundColor Cyan
Write-Host " KIEM THU BACKEND & PHAN QUYEN RBAC - $BaseUrl" -ForegroundColor Cyan
Write-Host "============================================================" -ForegroundColor Cyan

# 1. Chua dang nhap -> 401
$r = Invoke-Api -Method GET -Path "/api/nodes"
Assert-Status "Chua dang nhap goi GET /api/nodes -> 401" $r.Status 401

# 2. Sai mat khau -> 401
$r = Invoke-Api -Method POST -Path "/api/auth/login" -Body @{ username = "admin"; password = "wrong" }
Assert-Status "Dang nhap sai mat khau -> 401" $r.Status 401

# 3. Kiem thu quyen VIEWER
$viewerSession = New-Object Microsoft.PowerShell.Commands.WebRequestSession
$r = Invoke-Api -Method POST -Path "/api/auth/login" -Body @{ username = "viewer"; password = "123456" } -Session $viewerSession
Assert-Status "Dang nhap VIEWER -> 200" $r.Status 200

Assert-Status "VIEWER GET /api/auth/me -> 200" (Invoke-Api -Method GET -Path "/api/auth/me" -Session $viewerSession).Status 200
Assert-Status "VIEWER GET /api/nodes -> 200" (Invoke-Api -Method GET -Path "/api/nodes" -Session $viewerSession).Status 200
Assert-Status "VIEWER GET /api/regions -> 200" (Invoke-Api -Method GET -Path "/api/regions" -Session $viewerSession).Status 200
Assert-Status "VIEWER GET /api/roles -> 200" (Invoke-Api -Method GET -Path "/api/roles" -Session $viewerSession).Status 200
Assert-Status "VIEWER GET /api/contents -> 200" (Invoke-Api -Method GET -Path "/api/contents" -Session $viewerSession).Status 200
Assert-Status "VIEWER GET /api/alerts -> 200" (Invoke-Api -Method GET -Path "/api/alerts" -Session $viewerSession).Status 200
Assert-Status "VIEWER GET /api/reports/summary -> 200" (Invoke-Api -Method GET -Path "/api/reports/summary" -Session $viewerSession).Status 200
Assert-Status "VIEWER GET /api/reports/traffic-by-region -> 200" (Invoke-Api -Method GET -Path "/api/reports/traffic-by-region" -Session $viewerSession).Status 200
Assert-Status "VIEWER GET /api/reports/metrics?nodeId=1&limit=5 -> 200" (Invoke-Api -Method GET -Path "/api/reports/metrics?nodeId=1&limit=5" -Session $viewerSession).Status 200

Assert-Status "VIEWER bi chan GET /api/users -> 403" (Invoke-Api -Method GET -Path "/api/users" -Session $viewerSession).Status 403
Assert-Status "VIEWER bi chan POST /api/nodes -> 403" (Invoke-Api -Method POST -Path "/api/nodes" -Body @{ nodeName = "X"; ipAddress = "127.0.0.1"; port = 9199; regionId = 1 } -Session $viewerSession).Status 403
Assert-Status "VIEWER bi chan POST /api/alerts/resolve -> 403" (Invoke-Api -Method POST -Path "/api/alerts/resolve" -Body @{ alertId = 1 } -Session $viewerSession).Status 403
Assert-Status "VIEWER bi chan DELETE /api/contents?id=999 -> 403" (Invoke-Api -Method DELETE -Path "/api/contents?id=999" -Session $viewerSession).Status 403

# 4. Kiem thu quyen OPERATOR
$opSession = New-Object Microsoft.PowerShell.Commands.WebRequestSession
$r = Invoke-Api -Method POST -Path "/api/auth/login" -Body @{ username = "operator"; password = "123456" } -Session $opSession
Assert-Status "Dang nhap OPERATOR -> 200" $r.Status 200
Assert-Status "OPERATOR bi chan GET /api/users -> 403" (Invoke-Api -Method GET -Path "/api/users" -Session $opSession).Status 403
Assert-Status "OPERATOR bi chan POST /api/nodes -> 403" (Invoke-Api -Method POST -Path "/api/nodes" -Body @{ nodeName = "X"; ipAddress = "127.0.0.1"; port = 9199; regionId = 1 } -Session $opSession).Status 403
Assert-Status "OPERATOR duoc goi DELETE /api/contents?id=999999 -> 404 (khong 403)" (Invoke-Api -Method DELETE -Path "/api/contents?id=999999" -Session $opSession).Status 404

# 5. Kiem thu quyen ADMIN & CRUD sach se (tu don du lieu test)
$adminSession = New-Object Microsoft.PowerShell.Commands.WebRequestSession
$r = Invoke-Api -Method POST -Path "/api/auth/login" -Body @{ username = "admin"; password = "123456" } -Session $adminSession
Assert-Status "Dang nhap ADMIN -> 200" $r.Status 200
$adminId = $r.Json.data.userId

Assert-Status "ADMIN GET /api/users -> 200" (Invoke-Api -Method GET -Path "/api/users" -Session $adminSession).Status 200
Assert-Status "ADMIN khong the tu xoa chinh minh -> 400" (Invoke-Api -Method DELETE -Path "/api/users?id=$adminId" -Session $adminSession).Status 400

$tmpUser = "test_u_" + (Get-Random -Minimum 1000 -Maximum 9999)
$cu = Invoke-Api -Method POST -Path "/api/users" -Body @{ username = $tmpUser; password = "123456"; fullName = "Tai Khoan Test"; role = "VIEWER" } -Session $adminSession
Assert-Status "ADMIN POST /api/users tao user moi -> 200" $cu.Status 200
Assert-Status "ADMIN POST /api/users trung username -> 409" (Invoke-Api -Method POST -Path "/api/users" -Body @{ username = $tmpUser; password = "123456"; fullName = "Dup"; role = "VIEWER" } -Session $adminSession).Status 409
if ($cu.Json -and $cu.Json.data.userId) {
    Assert-Status "ADMIN DELETE /api/users xoa user test -> 200" (Invoke-Api -Method DELETE -Path "/api/users?id=$($cu.Json.data.userId)" -Session $adminSession).Status 200
}

$tmpPort = Get-Random -Minimum 19200 -Maximum 19900
$cn = Invoke-Api -Method POST -Path "/api/nodes" -Body @{ nodeName = "Edge-Test-Auto"; ipAddress = "127.0.0.99"; port = $tmpPort; regionId = 1 } -Session $adminSession
Assert-Status "ADMIN POST /api/nodes tao node moi -> 200" $cn.Status 200
Assert-Status "ADMIN POST /api/nodes trung IP:Port -> 409" (Invoke-Api -Method POST -Path "/api/nodes" -Body @{ nodeName = "Edge-Dup"; ipAddress = "127.0.0.99"; port = $tmpPort; regionId = 1 } -Session $adminSession).Status 409
if ($cn.Json -and $cn.Json.data.nodeId) {
    Assert-Status "ADMIN DELETE /api/nodes xoa node test -> 200" (Invoke-Api -Method DELETE -Path "/api/nodes?id=$($cn.Json.data.nodeId)" -Session $adminSession).Status 200
}

Write-Host "============================================================" -ForegroundColor Cyan
Write-Host " KET QUA: $passed PASS / $failed FAIL" -ForegroundColor $(if ($failed -eq 0) { "Green" } else { "Red" })
Write-Host "============================================================" -ForegroundColor Cyan
if ($failed -gt 0) { exit 1 }
