@echo off
chcp 65001 >nul
cd /d "%~dp0"
title 네이버 블로그 복사기

rem ---- 파이썬 찾기 (py 런처 → python 순서) ----
set "PY="
py -3 --version >nul 2>nul && set "PY=py -3"
if not defined PY (
  python --version >nul 2>nul && set "PY=python"
)
if not defined PY goto nopython

rem ---- 처음 한 번만 필요한 부품 설치 ----
%PY% -c "import docx" >nul 2>nul
if errorlevel 1 (
  echo.
  echo 처음 한 번만 필요한 부품을 설치합니다. 1~2분 걸립니다...
  %PY% -m pip install --upgrade pip
  %PY% -m pip install -r requirements.txt
  echo 설치가 끝났습니다.
)

rem ---- 창 띄우기 (검은 콘솔 없이) ----
if "%PY%"=="py -3" (
  start "" pyw -3 app.py
) else (
  start "" pythonw app.py
)
exit /b 0

:nopython
echo.
echo 파이썬(Python)이 설치되어 있지 않습니다.
echo.
echo  1) 잠시 뒤 열리는 페이지에서 Python 3.12 를 내려받아 설치하세요.
echo     설치 화면의 "Add python.exe to PATH" 를 꼭 체크하세요.
echo  2) 설치가 끝나면 이 파일(run_windows.bat)을 다시 두 번 눌러 주세요.
echo.
start "" https://www.python.org/downloads/windows/
pause
exit /b 1
