@echo off
where pyw >nul 2>&1 && (start "" pyw "%~dp0n3_joystick.py" & exit /b 0)
where pythonw >nul 2>&1 && (start "" pythonw "%~dp0n3_joystick.py" & exit /b 0)
where python >nul 2>&1 && (start "" python "%~dp0n3_joystick.py" & exit /b 0)
echo Python was not found in PATH. Please install Python 3 and try again.
pause
