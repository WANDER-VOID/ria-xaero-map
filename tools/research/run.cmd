@echo off
rem tools/research/run.cmd -- run a Node script with DSH Desktop's embedded Node.
rem cmd.exe waits for GUI-subsystem executables, PowerShell's "&" does not,
rem so always invoke research scripts through this wrapper.
setlocal
set "ELECTRON_RUN_AS_NODE=1"
if not defined RIA_ELECTRON set "RIA_ELECTRON=D:\dsh\DSH Desktop\DSH Desktop.exe"
"%RIA_ELECTRON%" %*
exit /b %ERRORLEVEL%
