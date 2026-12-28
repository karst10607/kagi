@echo off
chcp 65001 >nul
title Kagi 每日新聞清洗與出題工坊
cd /d "%~dp0"

set "PY_CMD="
if exist "%USERPROFILE%\miniconda3\python.exe" set "PY_CMD=%USERPROFILE%\miniconda3\python.exe"
if not defined PY_CMD if exist "%USERPROFILE%\anaconda3\python.exe" set "PY_CMD=%USERPROFILE%\anaconda3\python.exe"
if not defined PY_CMD where uv >nul 2>&1 && set "PY_CMD=uv run python"
if not defined PY_CMD where python3 >nul 2>&1 && set "PY_CMD=python3"
if not defined PY_CMD set "PY_CMD=python"

echo 使用 Python：%PY_CMD%
%PY_CMD% "%~dp0web_ui.py"
pause
