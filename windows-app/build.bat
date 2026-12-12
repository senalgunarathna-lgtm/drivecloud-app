@echo off
REM Builds DriveCloud.exe (one file, no Python needed to run it).
REM Run this from the windows-app folder.
cd /d "%~dp0"
python -m pip install -r requirements.txt || goto :error
python -m PyInstaller --noconfirm --onefile --windowed --name DriveCloud --icon drivecloud_icon.ico --add-data "ui.html;." --add-data "drivecloud_icon.png;." --add-data "drivecloud_icon.ico;." drivecloud_app.py || goto :error
echo.
echo Done. The program is at: %~dp0dist\DriveCloud.exe
pause
exit /b 0

:error
echo.
echo Build failed. Read the messages above.
pause
exit /b 1
