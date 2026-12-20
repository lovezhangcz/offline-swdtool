"""APP 升级回归测试。模拟串口，不连接实物。"""
import io
import queue
import struct
import unittest
import zlib
from contextlib import redirect_stdout
from types import SimpleNamespace
from unittest.mock import Mock, patch

import boot_flash as bf
import gui_flash
import online_prog


class UpgradeTests(unittest.TestCase):
    def setUp(self):
        self.data = bytearray(1500)
        struct.pack_into("<II", self.data, 0, 0x20005000, bf.APP_BASE + 1201)
        struct.pack_into("<II", self.data, 0x100, bf.APP_FW_MAGIC, 10149)
        self.old, self.new, self.boot = Mock(), Mock(), Mock()
        self.old.info.return_value = dict(fw_magic=bf.APP_FW_MAGIC, fw_version=10148)
        self.new.info.return_value = dict(fw_magic=bf.APP_FW_MAGIC, fw_version=10149,
                                          capacity=95 * 1024)
        self.boot.cmd.return_value = "OK"
        self.info = "INFO app=1 base=0x08002000 cap=22528"
        self.ports = [SimpleNamespace(device="COM10", location="1-2", vid=bf.VID,
                                      pid=bf.PID_CDC)]
        self.enterContext(patch.object(bf.list_ports, "comports", return_value=self.ports))
        self.enterContext(patch.object(bf, "load_image", return_value=(bf.APP_BASE, self.data)))
        self.enterContext(patch.object(bf.time, "sleep"))
        self.enterContext(redirect_stdout(io.StringIO()))
        self.app = self.enterContext(patch.object(bf, "try_app", side_effect=[self.old, self.new]))
        self.wait = self.enterContext(patch.object(bf, "wait_boot",
                                                  return_value=(self.boot, self.info)))

    def flash(self):
        return bf.do_flash("COM10", "app_cdc_128k.bin")

    def test_gcc_reset_outside_first_page(self):
        self.assertEqual(self.flash(), "1.1.49")
        self.wait.assert_called_once_with("COM10", location="1-2")
        chunks = self.boot.write_chunk.call_args_list
        self.assertEqual([c.args[0] for c in chunks], [bf.APP_BASE + i for i in (0, 512, 1024)])
        self.assertEqual(b"".join(c.args[1] for c in chunks), self.data)
        self.assertEqual([c.args[0] for c in self.boot.cmd.call_args_list],
                         ["ERASE 1500", "F 1500 0x%08X" % zlib.crc32(self.data), "RUN"])
        self.new.close.assert_called_once()

    def test_strict_version(self):
        for version in (10148, 10147, 0, 0xFFFFFFFF):
            with self.subTest(version=version):
                struct.pack_into("<I", self.data, 0x104, version)
                self.app.side_effect = [self.old]
                with self.assertRaises(RuntimeError):
                    self.flash()
        self.old.reboot_to_boot.assert_not_called()
        self.wait.assert_not_called()

    def test_unknown_current_version(self):
        self.old.info.return_value = {}
        with self.assertRaises(RuntimeError):
            self.flash()
        self.old.reboot_to_boot.assert_not_called()

    def test_bad_vectors_and_magic(self):
        for rv in (0x08000101, bf.APP_BASE + 8, bf.APP_BASE + 1501):
            struct.pack_into("<I", self.data, 4, rv)
            with self.assertRaises(RuntimeError):
                self.flash()
        struct.pack_into("<I", self.data, 4, bf.APP_BASE + 0x129)
        struct.pack_into("<I", self.data, 0x100, 0)
        with self.assertRaises(RuntimeError):
            self.flash()
        self.app.assert_not_called()

    def test_valid_boot_cannot_skip_version(self):
        self.app.side_effect = [None]
        with self.assertRaises(RuntimeError):
            self.flash()
        self.boot.cmd.assert_not_called()
        self.boot.close.assert_called_once()

    def test_recover_missing_app(self):
        self.app.side_effect = [None, self.new]
        self.wait.return_value = self.boot, self.info.replace("app=1", "app=0")
        self.assertEqual(self.flash(), "1.1.49")

    def test_layout_checked_before_erase(self):
        self.wait.return_value = self.boot, self.info.replace("22528", "16384")
        with self.assertRaises(RuntimeError):
            self.flash()
        self.boot.cmd.assert_not_called()

    def test_wrong_version_after_restart(self):
        self.new.info.return_value["fw_version"] = 10148
        with self.assertRaisesRegex(RuntimeError, "重启后"):
            self.flash()
        self.new.close.assert_called_once()

    def test_no_ping_after_restart_is_not_success(self):
        self.app.side_effect = [self.old, None]
        with patch.object(bf.time, "monotonic", side_effect=[0, 1, 14]):
            with self.assertRaisesRegex(RuntimeError, "未收到 PING"):
                self.flash()
        self.boot.close.assert_called_once()

    def test_wrong_hex_base_before_open(self):
        with patch.object(bf, "load_image", return_value=(0x08000000, self.data)):
            with self.assertRaisesRegex(RuntimeError, "HEX 起始地址"):
                bf.do_flash("COM10", "boot_and_app.hex")
        self.app.assert_not_called()

    def test_crc_failure_closes_port(self):
        self.boot.cmd.side_effect = ["OK", "ERR 9"]
        with self.assertRaisesRegex(RuntimeError, "CRC"):
            self.flash()
        self.boot.close.assert_called_once()

    def test_reenumeration_follows_physical_port(self):
        self.ports[0].location = "1-1"
        self.assertIsNone(bf._upgrade_port("COM10", "1-2"))
        self.ports.append(SimpleNamespace(device="COM15", location="1-2:1.0",
                                          vid=bf.VID, pid=bf.PID_COMP))
        self.assertEqual(bf._upgrade_port("COM10", "1-2"), "COM15")

    def test_gui_task_returns_success_code(self):
        gui = Mock()
        gui._dev.return_value = "COM10"
        with patch.object(gui_flash, "confirm_app", return_value=True):
            gui_flash.FlashGui._upgrade_app(gui, "app.bin")
        self.assertEqual(gui.run_task.call_args.args[1](), 0)

    def test_worker_drops_request_after_port_change(self):
        worker = online_prog.Worker(queue.Queue())
        worker.request_upgrade("COM10", "app.bin")
        worker.port = "COM3"
        self.assertIsNone(worker.take_upgrade())

    def test_worker_success_after_readback(self):
        worker = online_prog.Worker(queue.Queue())
        worker.port = "COM10"
        worker.request_upgrade("COM10", "app.bin")
        worker.run_upgrade(worker.take_upgrade())
        messages = list(worker.q.queue)
        self.assertIn("1.1.49", messages[-1][1]["text"])
        self.new.info.assert_called_once()
