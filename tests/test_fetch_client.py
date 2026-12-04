import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))

import fetch_client


class ApkNameTest(unittest.TestCase):
    def test_telegram(self):
        self.assertEqual(fetch_client.apk_name("telegram", "13.4.2", 7403), "tg_13.4.2-7403.apk")

    def test_nekogram(self):
        self.assertEqual(
            fetch_client.apk_name("nekogram", "13.4.1", 7382),
            "Nekogram-13.4.1-7382-arm64-v8a.apk",
        )


class LocalApkTest(unittest.TestCase):
    def setUp(self):
        self.tempdir = tempfile.TemporaryDirectory()
        self.addCleanup(self.tempdir.cleanup)
        self.addCleanup(setattr, fetch_client, "APKS", fetch_client.APKS)
        fetch_client.APKS = Path(self.tempdir.name)

    def test_finds_matching_apk(self):
        folder = Path(self.tempdir.name) / "tg"
        folder.mkdir()
        apk = folder / "tg_13.4.2-7403.apk"
        apk.write_bytes(b"")
        self.assertEqual(fetch_client.find_local_apk("telegram", "13.4.2"), apk)

    def test_ignores_other_version(self):
        folder = Path(self.tempdir.name) / "tg"
        folder.mkdir()
        (folder / "tg_13.4.1-7390.apk").write_bytes(b"")
        self.assertIsNone(fetch_client.find_local_apk("telegram", "13.4.2"))


if __name__ == "__main__":
    unittest.main()
