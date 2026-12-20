"""两个上位机共用的烧录器 APP 选择和确认窗口。"""
import os
from tkinter import filedialog, messagebox

import boot_flash as bf


def choose_app(parent):
    return filedialog.askopenfilename(
        parent=parent, title="选择烧录器 APP（不含 Boot）",
        filetypes=[("烧录器 APP", "*.bin *.hex *.ihx")])


def confirm_app(parent, dev, path):
    try:
        data, base = bf.load_app_image(path)
    except (OSError, ValueError, RuntimeError) as exc:
        messagebox.showerror("APP 文件无效", str(exc), parent=parent)
        return False
    _, version = bf.image_fw_info(data)
    return messagebox.askyesno(
            "确认写入烧录器 APP",
            "烧录器 %s\n%s\n版本 %s　%d 字节　地址 0x%08X\n\n"
            "请核对主板容量规格。已有应用时只允许升级到更高版本。\n"
            "写入期间请勿断开 USB。继续吗？"
            % (dev, os.path.basename(path), bf.fmt_fw_version(version), len(data), base),
            parent=parent)
