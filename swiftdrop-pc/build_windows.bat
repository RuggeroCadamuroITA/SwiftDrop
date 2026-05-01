@echo off
:: ═══════════════════════════════════════════════════════
::  SwiftDrop - Build script per Windows (.exe)
::  Esegui questo file da una cmd/PowerShell con Python
:: ═══════════════════════════════════════════════════════
echo.
echo  ⚡ SwiftDrop - Build EXE
echo  ─────────────────────────────────────────
echo.

:: Installa dipendenze
echo [1/3] Installazione dipendenze...
pip install customtkinter Pillow "qrcode[pil]" pyinstaller
:: Decommentare per Bluetooth:
:: pip install pybluez

echo.
echo [2/3] Build eseguibile...
pyinstaller ^
  --onefile ^
  --windowed ^
  --name "SwiftDrop" ^
  --add-data "swiftdrop.py;." ^
  --hidden-import customtkinter ^
  --hidden-import PIL ^
  --hidden-import qrcode ^
  swiftdrop.py

echo.
echo [3/3] ✅ Fatto!
echo  L'eseguibile si trova in: dist\SwiftDrop.exe
echo.
pause
