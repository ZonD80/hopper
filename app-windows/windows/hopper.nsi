!include "MUI2.nsh"
!include "x64.nsh"

Name "Hopper"
OutFile "../dist/Hopper-Setup.exe"
Unicode True
InstallDir "$PROGRAMFILES64\Hopper"
InstallDirRegKey HKLM "Software\AENGIX\Hopper" "InstallDir"
RequestExecutionLevel admin
SetCompressor /SOLID lzma

!define MUI_ICON "../build/windows-package/hopper.ico"
!define MUI_UNICON "../build/windows-package/hopper.ico"
!define MUI_ABORTWARNING

!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "English"

Function .onInit
  SetRegView 64
  ${If} ${IsNativeARM64}
  ${OrIf} ${IsNativeAMD64}
    ReadRegStr $0 HKLM "Software\Microsoft\Windows\CurrentVersion" "ProgramFilesDir"
    ${If} $0 == ""
      StrCpy $0 "$PROGRAMFILES64"
    ${EndIf}
    StrCpy $INSTDIR "$0\Hopper"
  ${Else}
    MessageBox MB_ICONSTOP "Hopper requires 64-bit Windows (x64 or ARM64)."
    Abort
  ${EndIf}
FunctionEnd

Function un.onInit
  SetRegView 64
FunctionEnd

Section "Hopper"
  SetShellVarContext all
  SetRegView 64
  SetOutPath "$INSTDIR"
  ${If} ${IsNativeARM64}
    File /r "../build/windows-package/stage-arm64/*.*"
  ${ElseIf} ${IsNativeAMD64}
    File /r "../build/windows-package/stage-x64/*.*"
  ${Else}
    Abort "Hopper requires 64-bit Windows (x64 or ARM64)."
  ${EndIf}

  WriteRegStr HKLM "Software\AENGIX\Hopper" "InstallDir" "$INSTDIR"
  WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\Hopper" "DisplayName" "Hopper"
  WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\Hopper" "DisplayVersion" "3.1.1"
  WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\Hopper" "Publisher" "AENGIX"
  WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\Hopper" "UninstallString" "$\"$INSTDIR\Uninstall.exe$\""
  WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\Hopper" "InstallLocation" "$INSTDIR"
  WriteRegDWORD HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\Hopper" "NoModify" 1
  WriteRegDWORD HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\Hopper" "NoRepair" 1

  WriteRegStr HKLM "Software\Classes\.hopperconf" "" "Hopper.Config"
  WriteRegStr HKLM "Software\Classes\Hopper.Config" "" "Hopper configuration"
  WriteRegStr HKLM "Software\Classes\Hopper.Config\DefaultIcon" "" "$INSTDIR\Hopper.exe,0"
  WriteRegStr HKLM "Software\Classes\Hopper.Config\shell\open\command" "" "$\"$INSTDIR\Hopper.exe$\" $\"%1$\""

  CreateDirectory "$SMPROGRAMS\Hopper"
  CreateShortcut "$SMPROGRAMS\Hopper\Hopper.lnk" "$INSTDIR\Hopper.exe"
  CreateShortcut "$DESKTOP\Hopper.lnk" "$INSTDIR\Hopper.exe"
  WriteUninstaller "$INSTDIR\Uninstall.exe"
SectionEnd

Section "Uninstall"
  SetShellVarContext all
  SetRegView 64
  RMDir /r "$INSTDIR"
  Delete "$DESKTOP\Hopper.lnk"
  Delete "$SMPROGRAMS\Hopper\Hopper.lnk"
  RMDir "$SMPROGRAMS\Hopper"
  DeleteRegKey HKLM "Software\AENGIX\Hopper"
  DeleteRegKey HKLM "Software\Microsoft\Windows\CurrentVersion\Uninstall\Hopper"
  DeleteRegKey HKLM "Software\Classes\Hopper.Config"
  DeleteRegValue HKLM "Software\Classes\.hopperconf" ""
SectionEnd
