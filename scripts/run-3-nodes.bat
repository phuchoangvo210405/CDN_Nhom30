@echo off
chcp 65001 >nul
setlocal

REM Script mo nhanh dong thoi 3 EdgeNode (HCM, HN, SG) de test & demo bao ve
REM Cach dung:
REM   scripts\run-3-nodes.bat                     (mac dinh: 127.0.0.1, che do --sim)
REM   scripts\run-3-nodes.bat 127.0.0.1 --real    (che do so lieu that --real)
REM   scripts\run-3-nodes.bat auto --real         (tu dong do Server LAN)

set HOST=%1
if "%HOST%"=="" set HOST=127.0.0.1

set MODE=%2
if "%MODE%"=="" set MODE=--sim

set ROOT=%~dp0..
set CLASSES=%ROOT%\EdgeNode\target\classes
set GSON=%USERPROFILE%\.m2\repository\com\google\code\gson\gson\2.11.0\gson-2.11.0.jar

if not exist "%CLASSES%\com\nhom30\cdn\node\EdgeNodeApp.class" (
    echo [LOI] Chua build project EdgeNode!
    echo Hay mo NetBeans, chuot phai CDN_Nhom30 - EdgeNode -> Clean and Build truoc khi chay script nay.
    pause
    exit /b 1
)

echo Dang khoi chay 3 EdgeNode toi Server %HOST% (che do %MODE%)...
start "Edge-HCM-01 (Node #1)" cmd /k "chcp 65001 >nul && cd /d %ROOT%\EdgeNode && java -cp \"%CLASSES%;%GSON%\" com.nhom30.cdn.node.EdgeNodeApp 1 Edge-HCM-01 %HOST% %MODE%"
start "Edge-HN-01 (Node #2)"  cmd /k "chcp 65001 >nul && cd /d %ROOT%\EdgeNode && java -cp \"%CLASSES%;%GSON%\" com.nhom30.cdn.node.EdgeNodeApp 2 Edge-HN-01 %HOST% %MODE%"
start "Edge-SG-01 (Node #3)"  cmd /k "chcp 65001 >nul && cd /d %ROOT%\EdgeNode && java -cp \"%CLASSES%;%GSON%\" com.nhom30.cdn.node.EdgeNodeApp 3 Edge-SG-01 %HOST% %MODE%"
