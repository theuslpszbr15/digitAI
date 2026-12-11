@echo off
rem Digit PC: deixe esta janela aberta enquanto usa "Controlar o PC" no celular. Feche para desligar.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0DigitPC.ps1"
pause
