# Compatibility targets

| | RGSS1 | RGSS2 | RGSS3 |
| --- | --- | --- | --- |
| Editor | RPG Maker XP | RPG Maker VX | RPG Maker VX Ace |
| Original Ruby | 1.8.1 | 1.8.1 | 1.9.2 |
| Default resolution | 640x480 | 544x416 | 544x416 |
| Default frame rate | 40 FPS | 60 FPS | 60 FPS |
| Script/data files | `Data/*.rxdata` | `Data/*.rvdata` | `Data/*.rvdata2` |
| Encrypted archive | `Game.rgssad` | `Game.rgss2a` | `Game.rgss3a` |
| Text encoding | untagged (Shift-JIS or UTF-8) | untagged | UTF-8 tagged |

Core compatibility is exercised end to end by the self-authored
synthetic sample game in `samples/synthetic-game/` (title, tile map
with events, message window with choices, switches/variables,
transfer between two maps, menu, turn-based battle, save/load,
`RPG::*` database files, RTP picture lookup, and
shop/equip/status scenes, looping BGM/BGS audio state,
weather/fog/screen effects, an autonomous event move route with
conditional branch, a show/move/erase picture, a battle
animation with damage/blink, a parallel common event gated
by a switch, a balloon icon with a countdown timer HUD, party
followers trailing the leader and boarding a boat vehicle,
screen shake with colour-tone change and map scroll,
a name-input window driven by held-key repeat and diagonal
input, a freeze/transition with a window opening and closing
over gradient/blit contents, a wave/bush sprite over
hue-shifted and blurred bitmaps, an `RPG::Cache` identity/
clear/refetch scene, an `RPG::*` database save/load round-trip
with dup independence, a scrolling parallax `Plane` in
its own `Viewport`, `Font` defaults inherited by new fonts
with a resized `Table`, a `Tilemap` with autotiles/
priorities scrolling in its own `Viewport`, `Color`/`Tone`/
`Rect` value objects, a transformed `Sprite` with cropped
`src_rect`/flash/dup, window metrics with windowskin
text colours, direct `Audio` play/fade/stop with a
screen snapshot, and an 1800-frame soak scene),
packaged as a
Scripts bundle and booted through the real boot path for each RGSS
generation on host and Android emulator. New `Win32API` functions
are added only when that game, or a real user-supplied game,
proves one missing; stub expansion is paused.

Data and save files are Ruby Marshal streams. `Scripts.*` is a Marshal array
of `[id, name, zlib-compressed source]` entries, evaluated in order.

Known hard parts, in rough order of pain: exact `Tilemap` autotile behavior,
`Bitmap` text rendering and font fallback, frame timing/`Graphics.update`
semantics, audio loop points and MIDI, `Win32API`-dependent scripts (stubbed,
some games will not fully work), and Ruby 1.8/1.9 script quirks on a modern
interpreter.

Marshal binary types (publicly documented data-file format,
XP .rxdata research report, SerifeusStudio/rpgmaker-xp-mcp,
June 2026): `Color`/`Tone` serialize as 32 bytes, four
little-endian float64 channels; `Table` as a five-uint32
little-endian header (dim, x, y, z, items) followed by signed
int16 little-endian cells. Implemented locally 2027-01-02 with
synthetic round-trip asserts; not yet verified against real
game data. `Rect` has no such binary form in that documentation.

`Win32API` subset implemented from public Win32 semantics (not a
general FFI): `GetTickCount`/`timeGetTime` monotonic milliseconds
(32-bit wrap), `GetPrivateProfileString(A/W)` and
`GetPrivateProfileInt(A/W)` INI reads (case-insensitive
section/key, default fallback, caller-buffer write), and
`WritePrivateProfileString(A/W)` INI writes preserving other
lines (nil value deletes the key, nil key deletes the section),
`GetSystemMetrics` for SM_CXSCREEN/SM_CYSCREEN (game screen size
stands in), and `GetAsyncKeyState`/`GetKeyState` for arrows,
Shift/Ctrl/Alt and F5-F9 via the Input state,
`GetCursorPos`/`SetCursorPos` (stored position, POINT buffer),
`ScreenToClient`/`ClientToScreen` (window origin is the screen
origin), and a nonzero pseudo-handle from
`GetForegroundWindow`/`GetActiveWindow`/`FindWindow(A/W)`,
and `MessageBox(A/W)` returning IDOK,
`GetWindowRect`/`GetClientRect` (RECT buffer at the origin with
the Graphics size), `ShowWindow`/`IsWindowVisible`/
`SetWindowText(A/W)` (title stored; `GetWindowText(A/W)` and
`GetWindowTextLength(A/W)` read it back), `SetWindowPos`/
`MoveWindow`/`InvalidateRect`/`UpdateWindow`/
`SetForegroundWindow`/`BringWindowToTop` accepted, `IsWindow`
true, pseudo-handles from `GetDesktopWindow`/`GetDC`
(`ReleaseDC` accepted), `GetWindowLong(A/W)`/
`SetWindowLong(A/W)` values stored per index (previous value
returned), a nonzero
pseudo-handle from `GetModuleHandle(A/W)`, and `Sleep`
(milliseconds, capped at 10 s), `QueryPerformanceCounter`/
`QueryPerformanceFrequency` (microsecond count, 1,000,000 Hz,
int64 buffer), `timeBeginPeriod`/`timeEndPeriod` (no-error 0),
`GetLocalTime`/`GetSystemTime` (SYSTEMTIME buffer),
`GetLastError`/`SetLastError` (stored code),
`GetCurrentProcessId`/`GetCurrentThreadId`, `GetVersion`
(major 10), `GetCurrentDirectory(A/W)`/`SetCurrentDirectory(A/W)`,
`GetModuleFileName(A/W)` (game root + `/Game.exe`),
`GetTempPath(A/W)`, and file operations
`CreateDirectory(A/W)`/`RemoveDirectory(A/W)`/`DeleteFile(A/W)`/
`CopyFile(A/W)` (fail-if-exists honoured)/`MoveFile(Ex)(A/W)`/
`GetFileAttributes(A/W)` (0x10 directory, 0x20 file, -1 missing)/
`SetFileAttributes(A/W)`, `Beep` accepted,
`GetEnvironmentVariable(A/W)`/`SetEnvironmentVariable(A/W)`,
`GetUserName(A/W)`/`GetComputerName(A/W)` (neutral names, no host
identity), `ShellExecute(A/W)` (success value, no host shell), and
an in-memory registry stand-in (`RegCreateKeyEx`/`RegOpenKeyEx`
pseudo-handle, `RegSetValueEx`/`RegQueryValueEx`/`RegDeleteValue`/
`RegCloseKey`/`RegDeleteKey`, process-local only), memory/string helpers
`RtlMoveMemory`/`memcpy`/`memmove` (buffer copy; integer source
zero-fills, integer destination unwritten), `memset`/`memcmp`,
`lstrlen`/`lstrcpy`/`lstrcat`/`lstrcmp`/`lstrcmpi` (A/W),
`GetACP`/`GetOEMCP` (932) with `IsDBCSLeadByte`, and
`MultiByteToWideChar`/`WideCharToMultiByte` (Shift_JIS or
UTF-8 for code page 65001, UTF-16LE wide side),
`GetDeviceCaps` (screen size, 32 bpp, 96 dpi),
`SystemParametersInfo` SPI_GETWORKAREA, `GetSystemDirectory`/
`GetWindowsDirectory` (`/system`), `GetDriveType`,
`GetDiskFreeSpaceEx` (fixed stand-in), `ClipCursor`/
`GetClipCursor`, `ShowCursor`, `SetCapture`/`GetCapture`/
`ReleaseCapture`, and pseudo GDI handles (`CreateFontIndirect`/
`CreateFont`/`CreatePen`/`CreateSolidBrush`/`CreateCompatibleDC`/
`CreateCompatibleBitmap`, `GetStockObject`, `SelectObject`,
`DeleteObject`/`DeleteDC`, text/background colour and mode
store), RECT helpers (`SetRect`/`SetRectEmpty`/`CopyRect`/
`EqualRect`/`IsRectEmpty`/`PtInRect`/`OffsetRect`/`InflateRect`/
`IntersectRect`/`UnionRect`), `GetFocus`/`SetFocus`/
`SetActiveWindow` store, `GetKeyboardState` (mapped keys),
and `MapVirtualKey`/`VkKeyScan` identity stand-ins, `ExpandEnvironmentStrings` (`%VAR%` from
the process environment), `GetLogicalDrives` (drive C bit),
`GetShortPathName`/`GetLongPathName` (identity), and
`GetDoubleClickTime`/`GetCaretBlinkTime` defaults, `CreateMutex(A/W)`/`OpenMutex(A/W)` (same handle for an existing
name, `GetLastError` 183), `ReleaseMutex`/`CloseHandle`,
`CreateEvent(A/W)`/`SetEvent`/`ResetEvent`/`PulseEvent`/
`WaitForSingleObject`/`WaitForMultipleObjects` (signalled 0),
`LoadLibrary(Ex)(A/W)`/`GetProcAddress`/`FreeLibrary` pseudo-handles
(no DLL loaded), `SetTimer`/`KillTimer`, `PostMessage(A/W)`/
`SendMessage(A/W)`/`DefWindowProc(A/W)` accepted,
`EnableWindow`/`IsWindowEnabled` store, pseudo-handles from
`GetParent`/`GetWindow`/`GetDlgItem`/`CreateWindowEx(A/W)`,
`DestroyWindow`/`AdjustWindowRect(Ex)` accepted, and
`GetUserDefaultLCID`/`GetSystemDefaultLCID`/`GetThreadLocale`
(1033 stand-in), and `FindFirstFile(A/W)`/`FindNextFile(A/W)`/
`FindClose` (WIN32_FIND_DATA snapshot, cFileName at offset 44,
-1 when nothing matches), file handles
`CreateFile(A/W)` (dispositions honoured, -1 on failure)/
`ReadFile`/`WriteFile` (caller buffer + bytes-transferred dword)/
`GetFileSize`/`SetFilePointer`/`FlushFileBuffers`/`SetEndOfFile`/
`CloseHandle` (closes the file stream), message-queue stand-ins
(`PeekMessage`/`GetMessage` report none, `TranslateMessage`/
`DispatchMessage` accepted), `RegisterClass(A/W)` atom,
`GetClassName(A/W)`, `GetWindowThreadProcessId`,
`IsWindowUnicode` (0) and `GetMessageTime`. clipboard text stand-in (`OpenClipboard`/`EmptyClipboard`/
`SetClipboardData`/`GetClipboardData` CF_TEXT/CF_UNICODETEXT,
process-local, no host clipboard), `GlobalAlloc`/`LocalAlloc`/
`HeapAlloc`/`VirtualAlloc` buffer handles with `GlobalLock`
(mutable buffer)/`GlobalUnlock`/`GlobalFree`/`GlobalSize`,
`GetFullPathName(A/W)`, `GetFileAttributesEx(A/W)`,
`SearchPath(A/W)`, `GetLogicalDriveStrings(A/W)` (drive C),
`GetVolumeInformation(A/W)` (neutral volume), `FormatMessage(A/W)`,
`IsDebuggerPresent` (0), `OutputDebugString(A/W)` accepted,
`GetSystemInfo`/`GlobalMemoryStatusEx` buffers, and process
stand-ins (`OpenProcess`, `DuplicateHandle`,
`GetExitCodeProcess` 259, `TerminateProcess`/`ExitProcess`
never terminate the host), `GetTickCount64`, pseudo-handles
`GetCurrentProcess` (-1)/`GetCurrentThread` (-2), priority
stand-ins, `CharUpper`/`CharLower` (+Buff), FILETIME
conversions (`GetSystemTimeAsFileTime`,
`SystemTimeToFileTime`/`FileTimeToSystemTime`),
`GetFileSizeEx`, semaphore store
(`CreateSemaphore`/`OpenSemaphore`/`ReleaseSemaphore`), and
neutral `GetDateFormat`/`GetTimeFormat`/`GetLocaleInfo`
buffers, `GetModuleHandle(Ex)`, `GetCommandLine`,
`GetVersionEx` (6.1.7601 stand-in), `GetComputerName`,
`GetWindowsDirectory`, `MulDiv`, `CompareFileTime`,
local/UTC FILETIME conversion, `GetTimeZoneInformation`,
`lstrcpyn`, `GetTempFileName`, `PathFileExists`/
`PathIsDirectory`, `GetFileTime`/`SetFileTime`,
DOS-date FILETIME conversion, `GetStdHandle`,
console stand-ins (`AllocConsole`/`FreeConsole`,
console title/code page), `GetStartupInfo`,
`GetEnvironmentStrings`, process/system time
buffers, and `CreateProcess` refused (never spawns
a host process), shlwapi path helpers
(`PathFindExtension`/`PathRemoveExtension`,
`PathFindFileName`/`PathStripPath`,
`PathRemoveFileSpec`, `PathCombine`/`PathAppend`),
`IsCharAlpha`/`IsCharAlphaNumeric`/`IsCharLower`/
`IsCharUpper`, `CharNext`/`CharPrev`,
`SetDoubleClickTime`/`SetCaretBlinkTime`,
`RegisterWindowMessage`, `GetMessageTime`/`Pos`,
`GetQueueStatus`, `SwapMouseButton`, caret
stand-ins, profile strings
(`GetProfileString`/`WriteProfileString`/
`GetProfileInt`), and private-profile sections
(`GetPrivateProfileSection`/
`WritePrivateProfileSection`),
`SetKeyboardState`, `GetSysColor` (neutral
palette), `GetUserDefaultLangID`/
`GetSystemDefaultLangID` (0x0409),
`CompareString` (1/2/3, ignore-case flag),
neutral `GetNumberFormat`/`GetCurrencyFormat`
buffers, `OpenEvent`, and
`InterlockedIncrement`/`Decrement`/`Exchange`/
`ExchangeAdd` on packed long buffers,
`EnumWindows` stand-in, `GetStringType`,
`wsprintf` (`%s`/`%d`), `SetLocalTime`/
`SetSystemTime` accepted without effect,
process-affinity/thread-priority stand-ins,
`CreateThread` refused, `GetExitCodeThread`,
`SleepEx`, `GetNativeSystemInfo`, shlwapi
`StrCmp`/`StrCmpI`/`StrCpy`/`StrCat`,
`GetConsoleMode`/`SetConsoleMode`,
`LoadCursor`/`LoadIcon`/`LoadImage`
stand-in handles, `GetKeyboardLayout`
(0x04090409) / `GetKeyboardLayoutName`,
`ToAscii`/`ToUnicode`, neutral
`GetTextExtentPoint32` estimate
(8 px/char, 16 px high), and GDI
stand-ins (`BitBlt`/`StretchBlt`/`PatBlt`,
`FillRect`/`FrameRect`/`InvertRect`,
`DrawText`, `TextOut`, `GetPixel`/
`SetPixel`, shapes, `MoveToEx`), network
calls refused (`URLDownloadToFile`,
WinINet `InternetOpen`/`InternetConnect`/
`HttpOpenRequest`/`HttpSendRequest`/
`InternetReadFile`/`InternetCloseHandle`),
`ShellExecuteEx`/`WinExec` refused,
`mciSendString`/`PlaySound`/`sndPlaySound`
accepted without effect, `joyGetPos`/
`joyGetPosEx` report no joystick (165),
`FindWindowEx`/`SetParent` neutral,
`MessageBoxEx`/`MessageBoxIndirect`
stand-in, common dialogs refused
(`GetOpenFileName`/`GetSaveFileName`/
`ChooseColor`/`ChooseFont`), and
`GetDiskFreeSpaceEx` stand-in values,
`RegisterClipboardFormat` stable id,
drag-and-drop stand-ins (`DragAcceptFiles`/
`DragQueryFile`/`DragFinish`), help
refused (`HtmlHelp`/`WinHelp`), printing
refused (`PrintDlg`/`PageSetupDlg`/
`EnumPrinters`/`OpenPrinter`/`StartDoc`
family, `CommDlgExtendedError` 0), file
mapping refused (`CreateFileMapping`/
`MapViewOfFile`, `UnmapViewOfFile`
accepted), and `VirtualProtect`/
`VirtualProtectEx` old-protect buffer,
`QueryDosDevice` stand-in target
(`DefineDosDevice` refused), network
shares refused (`WNetGetUser`/
`WNetAddConnection`/`WNetCancelConnection`
2250, adapter info 232), neutral
`GetComputerNameEx`/`GetUserNameEx`
(`SetComputerName` refused), and account/
token calls refused (`LookupAccountName`,
`ConvertSidToStringSid`, `OpenProcessToken`,
`DuplicateToken`, `AdjustTokenPrivileges`,
`LookupPrivilegeValue`, `GetTokenInformation`),
RAS/TAPI refused (`RasDial`/
`RasEnumConnections`/`lineInitialize`),
device setup refused (`SetupDiGetClassDevs`
-1, `CM_Get_DevNode_Status` error),
`GetSystemPowerStatus` AC/full stand-in
(suspend refused), terminal-services
refused (`WTSQuerySessionInformation`/
`WTSSendMessage`, console session 1),
NetAPI enumeration refused (`NetUserEnum`/
`NetShareEnum`/`NetServerEnum`), and
credential/LSA/SAM refused (`CredRead`/
`CredWrite`/`CredDelete`, `LsaOpenPolicy`,
`SamConnect`), crypto/certificate refused
(`CryptAcquireContext`/`CryptGenRandom`,
`BCryptOpenAlgorithmProvider`,
`CertOpenSystemStore`), WinHTTP refused
(`WinHttpOpen`/`WinHttpConnect`), DNS/
Winsock refused (`DnsQuery`, `WSAStartup`,
`getaddrinfo`, `socket` -1), and
`SHGetFolderPath`/`SHGetSpecialFolderPath`
stand-in `.` (`SHBrowseForFolder` refused,
`SHFileOperation` refused), COM/OLE
stand-ins (`CoInitialize`/`OleInitialize`
accepted, `CoCreateInstance` refused,
`CoTaskMemAlloc` store handles, drag-drop
and OLE clipboard refused), GUID/UUID
neutral buffers (`StringFromGUID2`,
`CLSIDFromString`, `UuidCreate`),
clipboard-format enumeration
(`EnumClipboardFormats`,
`GetPriorityClipboardFormat`,
`GetClipboardFormatName`), and memory
extras (`HeapCreate`/`HeapDestroy`,
`HeapReAlloc`, `GlobalReAlloc`,
`GlobalHandle`, `VirtualQuery` refused,
`IsBadReadPtr`/`IsBadWritePtr`), and
window-query stand-ins (`GetTopWindow`/
`GetNextWindow`/`GetAncestor` neutral,
`WindowFromPoint`, `GetClassLong`/
`SetClassLong`, `CallWindowProc`,
`GetWindowInfo`/`GetWindowPlacement`
refused, `AnimateWindow`/`FlashWindow`/
`RedrawWindow` accepted), menu
stand-ins (`CreateMenu`/`CreatePopupMenu`
handles, `AppendMenu`/`DestroyMenu`
accepted, `GetMenuItemCount`/
`GetMenuItemID` -1, `TrackPopupMenu`
refused), scroll stand-ins
(`GetScrollPos`/`SetScrollPos` 0,
`GetScrollInfo` refused, `ScrollWindow`
accepted), and dialog stand-ins
(`CreateDialogParam` refused,
`DialogBoxParam` -1, `EndDialog`/
`SetDlgItemText`/`CheckDlgButton`
accepted, `GetDlgItemText`/
`IsDlgButtonChecked` neutral,
`IsIconic`/`IsZoomed` 0), IME
refused (`ImmGetContext`/
`ImmGetCompositionString`/
`ImmSetOpenStatus`/`ImmNotifyIME`
neutral 0), accessibility/message-wait
refused (`SetWinEventHook`/
`AccessibleObjectFromWindow`/
`WaitMessage` 0,
`MsgWaitForMultipleObjects` -1), and
desktop/window-station/shutdown refused
(`CreateDesktop`/`SwitchDesktop`/
`LockWorkStation`/`ExitWindowsEx` 0),
shell tray/appbar/recycle-bin refused
(`Shell_NotifyIcon`/`SHAppBarMessage`/
`SHGetFileInfo`/`SHEmptyRecycleBin` 0,
`SHChangeNotify` accepted without
effect, PIDL helpers neutral),
application restart/recovery refused
(`RegisterApplicationRestart`
E_NOTIMPL), and DWM refused
(`DwmIsCompositionEnabled`/
`DwmSetWindowAttribute`/`DwmFlush`
E_NOTIMPL), file-version refused
(`GetFileVersionInfoSize`/
`GetFileVersionInfo`/`VerQueryValue` 0),
installer refused (`MsiOpenDatabase`/
`MsiCloseHandle` 1603), raw wave/mixer/
MIDI refused (`waveOutOpen`/`mixerOpen`/
`midiOutOpen` MMSYSERR_BADDEVICEID 2),
device/volume-label refused
(`DeviceIoControl`/`SetVolumeLabel` 0),
and URL-moniker download refused
(`UrlDownloadToFile`/`CoCreateGuid`
E_NOTIMPL), DirectX creation refused
(`DirectSoundCreate`/`DirectInput8Create`/
`D3D11CreateDevice` E_NOTIMPL), WGL
refused (`wglCreateContext`/
`ChoosePixelFormat` 0), XInput absent
(`XInputGetState` 1167), raw-input
refused (`GetRawInputData` -1,
`RegisterRawInputDevices` 0), Bluetooth
discovery refused
(`BluetoothFindFirstDevice` 0), and
firmware-table access refused
(`GetSystemFirmwareTable` 0,
`joyGetNumDevs` 0), printer spooler
refused (`StartDocPrinter`/`GetPrinter`/
`EnumJobs`/`GetDefaultPrinter` 0,
`DocumentProperties` -1), and scanner
TWAIN refused (`DSM_Entry` 1), smartcard
refused (`SCardEstablishContext`
SCARD_E_NO_SERVICE), biometric refused
(`WinBioOpenSession` E_NOTIMPL), WLAN
refused (`WlanOpenHandle` 5), FTP refused
(`FtpOpenFile` 0), domain-controller lookup
refused (`DsGetDcName` 1355), ICMP refused
(`IcmpCreateFile` -1, `GetBestRoute` 87),
WebSocket refused (`WebSocketCreateClient`
E_NOTIMPL), HTTP server refused
(`HttpInitialize` 5), sensor/location/NFC/
Bluetooth GATT refused (E_NOTIMPL), and
process-identity/logon refused
(`QueryFullProcessImageName`/`LogonUser`
0), COM class/storage/marshal refused
(`CoGetClassObject` REGDB_E_CLASSNOTREG,
`StgCreateDocfile`/`CoMarshalInterface`
E_NOTIMPL), type-library refused
(`LoadTypeLib` TYPE_E_CANTLOADLIBRARY),
Automation strings/variants/safe-arrays
neutral 0, and network-drive refused
(`WNetAddConnection2` ERROR_NO_NETWORK
1222, `NetUseAdd` 53), system-info refused
(`RtlGetVersion`/`VerifyVersionInfo`,
processor/NUMA/memory queries,
`SetTimeZoneInformation` 0), WinINet/IP-helper
refused (`InternetOpenUrl` 0, `GetIfTable`/
`GetIpAddrTable` 87, `WSAGetLastError` 10093,
`inet_addr` -1; `htons`/`ntohs`/`htonl`/`ntohl`
byte-swap for real), audio-device counts 0
(`waveOutGetNumDevs`/`midiOutGetNumDevs`/
`mixerGetNumDevs`, `MessageBeep`), bitmap/
console refused (`CreateBitmap`/`LoadBitmap`,
`WriteConsole`/`ReadConsole` 0), random/UUID
refused (`RtlGenRandom` 0, `RpcUuidCreate` 1739),
power-request refused, display/monitor refused
(`EnumDisplayDevices`/`MonitorFromWindow` 0,
`ChangeDisplaySettings` -1), hotkey/input-
injection refused (`RegisterHotKey`/`SendInput`/
`keybd_event` 0), `XInputEnable`/`Direct3DCreate9`/
`wglGetProcAddress` 0, network-account refused
(`NetUserGetInfo` 53), COM registration/storage
refused (`CoRegisterClassObject`/`OleCreate`
E_NOTIMPL), and type-library creation refused
(`CreateTypeLib` TYPE_E_CANTLOADLIBRARY),
crypto-key refused (`CryptGenKey`/
`CryptVerifySignature` 0, `BCryptEncrypt`/
`NCryptSignHash` STATUS_UNSUCCESSFUL),
certificate-encoding refused
(`CryptStringToBinary`/`CryptBinaryToString` 0),
WinINet/WinHTTP extras refused
(`HttpQueryInfo`/`WinHttpQueryHeaders` 0),
Winsock async refused (`WSAAsyncSelect` -1,
`gethostbyname` 0), DNS/IP-table/routing
refused (`DnsQueryEx` 9002, `GetTcpTable` 87),
WLAN profile refused (`WlanGetProfile` 5),
Bluetooth device refused, and SetupDi/HID/
WinUSB refused (`CM_Get_Device_ID` 19),
registry enumeration empty (`RegEnumKeyEx`/
`RegEnumValue` 259, save/load/connect 5),
service control refused (`OpenSCManager`/
`StartService` 0), named-pipe/mailslot refused,
job-object/IOCP refused, timer-queue/waitable-
timer refused, sync primitives neutral
(`InitializeCriticalSection` 0, `TlsAlloc` -1),
remote-thread/debug refused, heap-walk refused,
and file-link/stream refused (`CreateHardLink`
0, `FindFirstFileEx`/`FindFirstStream` -1), event-log refused
(`OpenEventLog`/`ReportEvent` 0), MAPI refused
(`MAPILogon`/`MAPISendMail` 2), ODBC refused
(`SQLAllocHandle`/`SQLExecDirect` -1), VFW/AVI refused
(`capCreateCaptureWindow`/`AVIFileOpen` 0), Media
Foundation/WASAPI refused (`MFStartup`/
`ActivateAudioInterfaceAsync` E_NOTIMPL), WinTrust
refused (`WinVerifyTrust` TRUST_E_NOSIGNATURE),
LSA/SAM refused (`LsaQueryInformationPolicy`
STATUS_UNSUCCESSFUL), PDH refused (`PdhOpenQuery`
PDH_CSTATUS_NO_MACHINE), ETW/WFP/WMI refused
(`EventRegister`/`FwpmEngineOpen0`/`WmiOpenBlock` 5),
and TAPI call refused (`lineMakeCall`
LINEERR_OPERATIONFAILED), graphics/audio factory
refused (`XAudio2Create`/`D2D1CreateFactory`/
`DWriteCreateFactory`/`D3D12CreateDevice` E_NOTIMPL),
Vulkan refused (`vkCreateInstance`
VK_ERROR_INITIALIZATION_FAILED), GDI+ refused
(`GdiplusStartup` GenericError), QoS/magnifier/UIA
refused 0, Restart Manager refused 5, and
transaction/threadpool/fiber/wait-chain refused
(`CreateTransaction` -1, rest 0), X3DAudio/XAPOFX/
Media Engine refused, WWAN/WLAN-set refused 5,
Bluetooth GATT flat refused 87, HID/WinUSB/SetupDi
interface refused 0, CM parent/child refused 19,
Winsock poll/datagram refused -1 (`getnameinfo`
11001), RPC server/binding refused 1722, COM
security refused E_NOTIMPL, and IP-helper interface
info refused 87,
WTS server/session extras refused 0, SetupDi class-installer refused 0, CM device-id-list/reenumerate refused 19, CryptProtect/message refused 0, and Internet connection/dial refused (`InternetAttemptConnect` 12029, rest 0),
WinINet HTTP end-request refused 0, DNS config/validate refused 87, IP statistics refused 87, WLAN memory/BSS refused (`WlanGetNetworkBssList` 5), Bluetooth radio-info refused 87, and HID preparsed-data refused 0 (`HidP_GetValueCaps` STATUS_UNSUCCESSFUL),
HID caps extras refused STATUS_UNSUCCESSFUL and WinUSB descriptor/setting refused 0,
smartcard transaction/status-change refused SCARD_E_NO_SERVICE, biometric locate/property refused E_NOTIMPL, FTP find/command refused 0, domain bind/crack-names refused 1355, ICMP parse-replies refused 0, and WebSocket action refused E_NOTIMPL,
HTTP-server handle/queue extras refused 5, Restart Manager list/restart refused 5, KTM enlistment/resource-manager refused 0, XAudio2/MF transcode refused E_NOTIMPL, Vulkan device/enumerate refused VK_ERROR_INITIALIZATION_FAILED, and GDI+ draw/graphics refused GenericError,
QoS tracking refused 0, magnifier window-transform refused 0, UIA provider refused 0, ETW activity/unregister refused 5, WFP sublayer/provider refused 5, and TAPI line open/close refused LINEERR_OPERATIONFAILED,
PDH counter-path/value refused PDH_CSTATUS_NO_MACHINE, LSA/SAM domain refused STATUS_UNSUCCESSFUL, MAPI address/read-mail refused 2, ODBC env/connect/statement refused -1, AVI stream-write/save refused 0, and MF device-source/PMP refused E_NOTIMPL,
DNS record/compare refused 0, IP interface/forward extras refused 87, WLAN profile-list refused 5, Bluetooth select/authenticate refused 0, HID report extras refused 0, and WinUSB pipe extras refused 0,
printer data/job extras refused 0, WTS process/session extras refused 0, SetupDi driver-info refused 0, CM class-key refused 19, Crypt message/certificate extras refused 0, and Internet cookie/cache extras refused 0,
smartcard reader-group refused SCARD_E_NO_SERVICE, biometric template/session extras refused E_NOTIMPL, FTP current-directory refused 0, domain trust extras refused 1355, ICMP handle extras refused 0, and WebSocket buffer refused E_NOTIMPL,
HTTP-server property extras refused 5, Restart Manager filter extras refused 5, KTM transaction-manager refused 0, MF sink/source extras refused E_NOTIMPL, Vulkan queue/command refused VK_ERROR_INITIALIZATION_FAILED, and GDI+ image extras refused GenericError,
QoS flow extras refused 0, magnifier color-effect refused 0, UIA event-handler refused E_NOTIMPL, ETW trace extras refused 5, WFP filter extras refused 5, and TAPI call extras refused LINEERR_OPERATIONFAILED,
PDH object/counter extras refused PDH_CSTATUS_NO_MACHINE, LSA account extras refused STATUS_UNSUCCESSFUL, MAPI folder extras refused 2, ODBC catalog extras refused -1, AVI stream-info refused E_NOTIMPL, and MF topology extras refused E_NOTIMPL,
printer form/port extras refused 0, WTS session extras refused 0, SetupDi device-info extras refused 0, CM devnode extras refused 19, Crypt store extras refused 0, and Internet cache extras refused 0,
DNS question/extract refused 0, IP address-entry extras refused 87, WLAN IHV/device-service refused 5, Bluetooth find-close refused 0, HID usage extras refused STATUS_UNSUCCESSFUL, and WinUSB pipe-query refused 0,
smartcard reader extras refused SCARD_E_NO_SERVICE, biometric async/framework refused E_NOTIMPL, FTP rename refused 0, domain site/subnet refused 1355, network connectivity-hint refused 87, and WebSocket server-handshake refused E_NOTIMPL,
HTTP flush/cancel refused 5, KTM enlistment extras refused 0, Vulkan swapchain refused VK_ERROR_INITIALIZATION_FAILED, MF renderer refused E_NOTIMPL, GDI+ path refused GenericError, and magnifier filter-list refused 0,
PDH version refused PDH_CSTATUS_NO_MACHINE, LSA/SAM domain-info refused STATUS_UNSUCCESSFUL, MAPI form-manager refused 2, ETW trace-message refused 5, WFP callout refused 5, and TAPI dev-config refused LINEERR_OPERATIONFAILED,
ODBC driver extras refused -1, AVI file-info refused E_NOTIMPL, MF byte-stream extras refused E_NOTIMPL, printer monitor extras refused 0, WTS virtual-channel refused 0, and SetupDi interface extras refused 0,
CM class extras refused 19, Crypt CRL extras refused 0, Internet cache-group refused 0, DNS server extras refused 87, IP route extras refused 87, and WLAN hosted-network refused 5,
Bluetooth authentication extras refused 0, HID device extras refused 0, WinUSB power extras refused 0, smartcard cache refused SCARD_E_NO_SERVICE, biometric credential refused E_NOTIMPL, and FTP session extras refused 0,
smartcard card/provider extras refused SCARD_E_NO_SERVICE, biometric database
extras refused E_NOTIMPL, domain DC extras refused 1355, KTM resource-manager
extras refused 0, Vulkan descriptor/layout extras refused
VK_ERROR_INITIALIZATION_FAILED, and GDI+ pen/brush extras refused GenericError,
magnifier fullscreen extras refused 0, UIA reserved-value extras refused
E_NOTIMPL, WFP sublayer extras refused 5, PDH counter extras refused
PDH_CSTATUS_NO_MACHINE, LSA rights extras refused STATUS_UNSUCCESSFUL, and
MAPI allocation extras refused 2, ODBC prepare extras refused -1, MF surface
extras refused E_NOTIMPL, Crypt enumeration extras refused 0, DNS cancel
extras refused 0, KTM information extras refused 0, and MF 2D-buffer extras
refused E_NOTIMPL, Vulkan image/buffer extras refused
VK_ERROR_INITIALIZATION_FAILED, GDI+ bitmap extras refused GenericError, UIA
non-client extras refused E_NOTIMPL, ETW control extras refused 5, AVI frame
extras refused E_NOTIMPL, and MF PMP extras refused E_NOTIMPL, Crypt store
extras refused 0, smartcard interface extras refused SCARD_E_NO_SERVICE,
domain coverage extras refused 1355, HTTP url-group extras refused 5, Restart
Manager shutdown extras refused 5, and MF activate extras refused E_NOTIMPL,
Vulkan sampler/pool extras refused VK_ERROR_INITIALIZATION_FAILED, GDI+
texture extras refused GenericError, UIA node extras refused E_NOTIMPL, ETW
flush extras refused 5, TAPI status extras refused LINEERR_OPERATIONFAILED,
and PDH browse extras refused PDH_CSTATUS_NO_MACHINE, LSA/SAM delete extras
refused STATUS_UNSUCCESSFUL, ODBC bind extras refused -1, MF sample extras
refused E_NOTIMPL, printer datatype extras refused 0, WTS notification extras
refused 0, and CM depth extras refused 19, Crypt CTL extras refused 0, WLAN
capability extras refused 5, Bluetooth service extras refused 0, HID report
extras refused STATUS_UNSUCCESSFUL, biometric control extras refused
E_NOTIMPL, and domain credential extras refused 1355, HTTP cache-fragment
extras refused 5, Vulkan memory extras refused
VK_ERROR_INITIALIZATION_FAILED, GDI+ brush extras refused GenericError, QoS
provider extras refused 0, magnifier fullscreen-effect extras refused 0, and
UIA event extras refused E_NOTIMPL, WFP session extras refused 5, TAPI
address-status extras refused LINEERR_OPERATIONFAILED, PDH raw-value extras
refused PDH_CSTATUS_NO_MACHINE, LSA/SAM query extras refused
STATUS_UNSUCCESSFUL, ODBC row extras refused -1, and AVI stream-create extras
refused E_NOTIMPL, MF sequencer extras refused E_NOTIMPL, CM registry extras
refused 19, Crypt usage extras refused 0, DNS record-list extras refused 0,
WLAN notification extras refused 5, and HID buffer extras refused 0,
smartcard reader-icon/device extras refused SCARD_E_NO_SERVICE, biometric
credential extras refused E_NOTIMPL, domain forest-trust extras refused 1355,
WebSocket buffer extras refused E_NOTIMPL, HTTP service-configuration extras
refused 5, and MF byte-stream source extras refused E_NOTIMPL, Vulkan
pool extras refused VK_ERROR_INITIALIZATION_FAILED, GDI+ font-family extras
refused GenericError, TAPI call-info extras refused
LINEERR_OPERATIONFAILED, PDH time extras refused PDH_CSTATUS_NO_MACHINE,
LSA/SAM lookup extras refused STATUS_UNSUCCESSFUL, and ODBC diagnostic extras
refused -1, printer port extras refused 0, Internet dialog extras refused 0,
DNS cache extras refused 0, HID button-caps extras refused
STATUS_UNSUCCESSFUL, WinUSB isoch extras refused 0, and biometric presence
extras refused E_NOTIMPL, FTP size extras refused 0, KTM id extras refused
0, Vulkan fence/semaphore extras refused VK_ERROR_INITIALIZATION_FAILED,
GDI+ font extras refused GenericError, UIA text extras refused E_NOTIMPL,
and WFP engine/net-event extras refused 5, TAPI translate extras refused
LINEERR_OPERATIONFAILED, PDH machine extras refused PDH_CSTATUS_NO_MACHINE,
LSA/SAM domain-enum extras refused STATUS_UNSUCCESSFUL, ODBC statement extras
refused -1, WTS remote-control extras refused 0, and SetupDi search extras
refused 0, Crypt RDN extras refused 0, Internet autodial extras refused 0,
DNS copy extras refused 0, IP table extras refused 87, Bluetooth select
extras refused 0, and WinUSB isoch-write extras refused 0, smartcard
attribute/dialog extras refused SCARD_E_NO_SERVICE, biometric callback extras
refused E_NOTIMPL, domain site extras refused 1355, HTTP certificate extras
refused 5, MF buffer extras refused E_NOTIMPL, and Vulkan render/framebuffer
extras refused VK_ERROR_INITIALIZATION_FAILED, GDI+ stream extras refused
GenericError, UIA lookup extras refused E_NOTIMPL, ETW query extras refused
5, WFP provider extras refused 5, TAPI id extras refused
LINEERR_OPERATIONFAILED, and MAPI open extras refused 2, SetupDi description
extras refused 0, DNS query extras refused 0, Vulkan view/module extras
refused VK_ERROR_INITIALIZATION_FAILED, ETW instance extras refused 5, and
MAPI init extras refused 2, smartcard event/locate extras refused
SCARD_E_NO_SERVICE, biometric async extras refused E_NOTIMPL, console attach
extras refused 0, common-dialog find/replace extras refused 0, window class
extras refused 0, and GDI brush/pen extras refused 0, GDI DIB extras refused
0, GDI device-context extras refused 0, GDI escape extras refused 0, GDI
object/metrics extras refused 0, GDI font-resource extras refused 0, and GDI
font-enum extras refused 0, GDI font-data/glyph extras refused 0, GDI width
extras refused 0, GDI mapping extras refused 0, GDI viewport extras refused
0, and GDI coordinate extras refused 0, WinMM wave/midi/aux/mixer extras
refused 2, MCI command extras refused 2, timer extras refused 2, joystick
capture extras refused 165, VFW capture extras refused 0, and AVI file/stream
extras refused 0, IC codec extras refused 0, and DrawDib extras refused 0.
All
other calls
return 0. Verified with synthetic fixtures only;
no real-game compatibility claimed.
