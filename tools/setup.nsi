Unicode true
RequestExecutionLevel user
!include MUI2.nsh
!include x64.nsh
Name "Hostia"
OutFile "${OUTPUT}"
InstallDir "$LOCALAPPDATA\Programs\Hostia"
Icon "${ICON}"
UninstallIcon "${ICON}"
SetCompressor /SOLID lzma
!define KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\Hostia"
!define MUI_ICON "${ICON}"
!define MUI_UNICON "${ICON}"
!define MUI_WELCOMEPAGE_TITLE "Install Hostia ${VER}"
!define MUI_WELCOMEPAGE_TEXT "Hostia will be installed for your Windows account. Close any older hub first.$\r$\n$\r$\nOpen Hostia from Start or the desktop. The server runs in the background. Use the H beside the clock to reopen or stop it.$\r$\n$\r$\nExisting personal data stays in its original folder."
!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_LICENSE "Hostia-${VER}\LICENSE"
!insertmacro MUI_PAGE_INSTFILES
!define MUI_FINISHPAGE_RUN "$INSTDIR\Hostia.exe"
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "English"

Function .onInit
  ${IfNot} ${RunningX64}
    MessageBox MB_ICONSTOP "Hostia needs 64-bit Windows." /SD IDOK
    Abort
  ${EndIf}
FunctionEnd

!macro CheckStopped file
  ${If} ${FileExists} "$INSTDIR\${file}"
    ClearErrors
    FileOpen $0 "$INSTDIR\${file}" a
    ${If} ${Errors}
      MessageBox MB_ICONSTOP "Stop Hostia from the H beside the clock and close the dashboard first." /SD IDOK
      Abort
    ${EndIf}
    FileClose $0
  ${EndIf}
!macroend

Section
  !insertmacro CheckStopped "hostia-hub.exe"
  !insertmacro CheckStopped "hostia-desktop.exe"
  SetOutPath "$INSTDIR"
  File /r "Hostia-${VER}\*.*"
  WriteUninstaller "$INSTDIR\Uninstall.exe"
  CreateShortcut "$SMPROGRAMS\Hostia.lnk" "$INSTDIR\Hostia.exe"
  ${IfNot} ${FileExists} "$DESKTOP\Hostia.lnk"
    CreateShortcut "$DESKTOP\Hostia.lnk" "$INSTDIR\Hostia.exe"
    WriteRegDWORD HKCU "${KEY}" "DesktopShortcut" 1
  ${EndIf}
  WriteRegStr HKCU "${KEY}" "DisplayName" "Hostia"
  WriteRegStr HKCU "${KEY}" "DisplayVersion" "${VER}"
  WriteRegStr HKCU "${KEY}" "DisplayIcon" "$INSTDIR\Hostia.exe"
  WriteRegStr HKCU "${KEY}" "UninstallString" '"$INSTDIR\Uninstall.exe"'
  WriteRegDWORD HKCU "${KEY}" "NoModify" 1
  WriteRegDWORD HKCU "${KEY}" "NoRepair" 1
SectionEnd

Section "Uninstall"
  !insertmacro CheckStopped "hostia-hub.exe"
  !insertmacro CheckStopped "hostia-desktop.exe"
  ReadRegDWORD $0 HKCU "${KEY}" "DesktopShortcut"
  ${If} $0 == 1
    Delete "$DESKTOP\Hostia.lnk"
  ${EndIf}
  Delete "$SMPROGRAMS\Hostia.lnk"
  DeleteRegKey HKCU "${KEY}"
  !include "remove.nsh"
  Delete "$INSTDIR\Uninstall.exe"
  RMDir "$INSTDIR"
SectionEnd
