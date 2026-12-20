import ctypes
from ctypes import wintypes

kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
GENERIC_READ = 0x80000000
GENERIC_WRITE = 0x40000000
OPEN_EXISTING = 3
PURGE_RXCLEAR = 0x0008
SETDTR = 5
CBR_115200 = 115200

class DCB(ctypes.Structure):
    _fields_ = [
        ("DCBlength", wintypes.DWORD), ("BaudRate", wintypes.DWORD),
        ("Flags", wintypes.DWORD), ("wReserved", wintypes.WORD),
        ("XonLim", wintypes.WORD), ("XoffLim", wintypes.WORD),
        ("ByteSize", wintypes.BYTE), ("Parity", wintypes.BYTE),
        ("StopBits", wintypes.BYTE), ("XonChar", ctypes.c_char),
        ("XoffChar", ctypes.c_char), ("ErrorChar", ctypes.c_char),
        ("EofChar", ctypes.c_char), ("EvtChar", ctypes.c_char),
        ("wReserved1", wintypes.WORD),
    ]

class COMMTIMEOUTS(ctypes.Structure):
    _fields_ = [
        ("ReadIntervalTimeout", wintypes.DWORD),
        ("ReadTotalTimeoutMultiplier", wintypes.DWORD),
        ("ReadTotalTimeoutConstant", wintypes.DWORD),
        ("WriteTotalTimeoutMultiplier", wintypes.DWORD),
        ("WriteTotalTimeoutConstant", wintypes.DWORD),
    ]

kernel32.CreateFileW.restype = wintypes.HANDLE
kernel32.CreateFileW.argtypes = [wintypes.LPCWSTR, wintypes.DWORD, wintypes.DWORD,
                                 ctypes.c_void_p, wintypes.DWORD, wintypes.DWORD, wintypes.HANDLE]
kernel32.WriteFile.argtypes = [wintypes.HANDLE, ctypes.c_void_p, wintypes.DWORD,
                               ctypes.POINTER(wintypes.DWORD), ctypes.c_void_p]
kernel32.ReadFile.argtypes = [wintypes.HANDLE, ctypes.c_void_p, wintypes.DWORD,
                              ctypes.POINTER(wintypes.DWORD), ctypes.c_void_p]
kernel32.GetCommState.argtypes = [wintypes.HANDLE, ctypes.POINTER(DCB)]
kernel32.SetCommState.argtypes = [wintypes.HANDLE, ctypes.POINTER(DCB)]
kernel32.SetCommTimeouts.argtypes = [wintypes.HANDLE, ctypes.POINTER(COMMTIMEOUTS)]
kernel32.EscapeCommFunction.argtypes = [wintypes.HANDLE, wintypes.DWORD]
kernel32.PurgeComm.argtypes = [wintypes.HANDLE, wintypes.DWORD]
kernel32.CloseHandle.argtypes = [wintypes.HANDLE]

port = __import__("sys").argv[1] if len(__import__("sys").argv) > 1 else "COM10"
h = kernel32.CreateFileW("\\\\.\\" + port, GENERIC_READ | GENERIC_WRITE, 0, None,
                         OPEN_EXISTING, 0, None)
if h == wintypes.HANDLE(-1).value:
    raise ctypes.WinError(ctypes.get_last_error())
print("CreateFile OK", port)

try:
    dcb = DCB()
    dcb.DCBlength = ctypes.sizeof(dcb)
    if not kernel32.GetCommState(h, ctypes.byref(dcb)):
        raise ctypes.WinError(ctypes.get_last_error())
    dcb.BaudRate = CBR_115200
    dcb.ByteSize = 8
    dcb.Parity = 0
    dcb.StopBits = 0
    dcb.Flags = 1
    if not kernel32.SetCommState(h, ctypes.byref(dcb)):
        raise ctypes.WinError(ctypes.get_last_error())
    timeouts = COMMTIMEOUTS(50, 10, 6000, 0, 6000)
    if not kernel32.SetCommTimeouts(h, ctypes.byref(timeouts)):
        raise ctypes.WinError(ctypes.get_last_error())
    kernel32.EscapeCommFunction(h, SETDTR)
    kernel32.PurgeComm(h, PURGE_RXCLEAR)

    tx = bytes.fromhex("aa55010000acfb")
    n = wintypes.DWORD()
    if not kernel32.WriteFile(h, tx, len(tx), ctypes.byref(n), None):
        raise ctypes.WinError(ctypes.get_last_error())
    print("WriteFile:", n.value, tx.hex())

    rx = ctypes.create_string_buffer(64)
    if not kernel32.ReadFile(h, rx, len(rx), ctypes.byref(n), None):
        raise ctypes.WinError(ctypes.get_last_error())
    print("ReadFile:", n.value, rx.raw[:n.value].hex())
finally:
    kernel32.CloseHandle(h)
