; Installs for the current user only, so Windows does not ask for an administrator.
Unicode true
Name "DroidThings"
OutFile "${OUTPUT}"
Icon "${ICON}"
UninstallIcon "${ICON}"
RequestExecutionLevel user
InstallDir "$LOCALAPPDATA\Programs\DroidThings"
SetCompressor /SOLID lzma
ShowInstDetails nevershow

!define UNINSTALL "Software\Microsoft\Windows\CurrentVersion\Uninstall\DroidThings"

Page instfiles
UninstPage uninstConfirm
UninstPage instfiles

!macro RemoveProgram
  retry:
  ClearErrors
  Delete "$INSTDIR\DroidThings.exe"
  Delete "$INSTDIR\LICENSE.txt"
  IfErrors 0 closed
    MessageBox MB_RETRYCANCEL|MB_ICONEXCLAMATION "Close DroidThings and try again." /SD IDCANCEL IDRETRY retry
    Abort
  closed:
  RMDir /r "$INSTDIR\app"
  RMDir /r "$INSTDIR\runtime"
!macroend

Section
  !insertmacro RemoveProgram
  SetOutPath "$INSTDIR"
  File /r "${SOURCE}/*"
  WriteUninstaller "$INSTDIR\uninstall.exe"
  CreateShortcut "$SMPROGRAMS\DroidThings.lnk" "$INSTDIR\DroidThings.exe"
  CreateShortcut "$DESKTOP\DroidThings.lnk" "$INSTDIR\DroidThings.exe"
  WriteRegStr HKCU "${UNINSTALL}" "DisplayName" "DroidThings"
  WriteRegStr HKCU "${UNINSTALL}" "DisplayVersion" "${VERSION}"
  WriteRegStr HKCU "${UNINSTALL}" "DisplayIcon" "$INSTDIR\DroidThings.exe"
  WriteRegStr HKCU "${UNINSTALL}" "UninstallString" '"$INSTDIR\uninstall.exe"'
  WriteRegDWORD HKCU "${UNINSTALL}" "NoModify" 1
  WriteRegDWORD HKCU "${UNINSTALL}" "NoRepair" 1
SectionEnd

Function .onInstSuccess
  IfSilent +2
  Exec '"$INSTDIR\DroidThings.exe"'
FunctionEnd

; Settings and images in %APPDATA%\DroidThings stay.
Section "Uninstall"
  !insertmacro RemoveProgram
  Delete "$INSTDIR\uninstall.exe"
  RMDir "$INSTDIR"
  Delete "$SMPROGRAMS\DroidThings.lnk"
  Delete "$DESKTOP\DroidThings.lnk"
  DeleteRegKey HKCU "${UNINSTALL}"
SectionEnd
