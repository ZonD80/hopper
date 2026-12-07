#include <windows.h>
#include <shellapi.h>
#include <stdio.h>

static void fail(const wchar_t *message) {
    MessageBoxW(NULL, message, L"Hopper", MB_OK | MB_ICONERROR);
}

int WINAPI wWinMain(HINSTANCE instance, HINSTANCE previous, PWSTR command, int show) {
    (void)instance;
    (void)previous;
    (void)command;
    (void)show;

    wchar_t exeDir[MAX_PATH];
    DWORD length = GetModuleFileNameW(NULL, exeDir, MAX_PATH);
    if (length == 0 || length >= MAX_PATH) {
        fail(L"Could not locate Hopper.exe.");
        return 1;
    }
    wchar_t *slash = wcsrchr(exeDir, L'\\');
    if (slash == NULL) {
        fail(L"Could not locate Hopper.exe.");
        return 1;
    }
    *slash = 0;

    wchar_t javaw[MAX_PATH];
    wchar_t jar[MAX_PATH];
    _snwprintf(javaw, MAX_PATH, L"%s\\runtime\\bin\\javaw.exe", exeDir);
    _snwprintf(jar, MAX_PATH, L"%s\\hopper.jar", exeDir);
    javaw[MAX_PATH - 1] = 0;
    jar[MAX_PATH - 1] = 0;

    wchar_t cmdline[32768];
    int used = _snwprintf(cmdline, 32768, L"\"%s\" -jar \"%s\"", javaw, jar);
    if (used < 0 || used >= 32768) {
        fail(L"Command line is too long.");
        return 1;
    }

    int argc = 0;
    wchar_t **argv = CommandLineToArgvW(GetCommandLineW(), &argc);
    for (int i = 1; argv != NULL && i < argc; i++) {
        int room = 32767 - used;
        int added = _snwprintf(cmdline + used, (size_t)room, L" \"%s\"", argv[i]);
        if (added < 0 || added >= room) {
            LocalFree(argv);
            fail(L"Command line is too long.");
            return 1;
        }
        used += added;
    }
    if (argv != NULL) {
        LocalFree(argv);
    }

    STARTUPINFOW startup;
    PROCESS_INFORMATION process;
    ZeroMemory(&startup, sizeof(startup));
    startup.cb = sizeof(startup);
    ZeroMemory(&process, sizeof(process));
    if (!CreateProcessW(javaw, cmdline, NULL, NULL, FALSE, 0, NULL, exeDir, &startup, &process)) {
        fail(L"Could not start the Hopper runtime. Reinstall Hopper.");
        return 1;
    }

    WaitForSingleObject(process.hProcess, INFINITE);
    DWORD code = 1;
    GetExitCodeProcess(process.hProcess, &code);
    CloseHandle(process.hProcess);
    CloseHandle(process.hThread);
    return (int)code;
}
