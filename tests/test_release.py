"""Run with python3 -B -m unittest discover -s tests -p test_release.py."""
import runpy
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
import project_version

release = runpy.run_path(str(ROOT / "tools/package-source.py"))
scan = release["scan"]


class SourceTests(unittest.TestCase):
    def test_release_version(self):
        version, code = project_version.NAME, project_version.CODE
        self.assertIn(f"开源版 {version}（{code}）", (ROOT / "README.md").read_text())
        self.assertIn(f"release {version} ({code})", (ROOT / "README.en.md").read_text())
        self.assertIn(f"## {version}\n", (ROOT / "CHANGELOG.md").read_text())
        for doc in ("README.md", "docs/BUILD.md"):
            with self.subTest(doc=doc):
                self.assertIn(release["NAME"], (ROOT / doc).read_text())

    def test_absolute_checkout(self):
        with tempfile.TemporaryDirectory() as parent:
            folder = Path(parent) / "work/my-repo/my-repo"
            (folder / "work").mkdir(parents=True)
            (folder / "README.md").write_text("PocketCode")
            (folder / "work/result.txt").write_text("local build")
            self.assertEqual(scan(folder)["entries"], 1)
            (folder / "temp.pass").write_text("dummy")
            self.assertEqual(scan(folder)["blockedFilenames"], 1)

    def test_empty_scan_fails(self):
        with tempfile.TemporaryDirectory() as parent:
            with self.assertRaisesRegex(ValueError, "No files"):
                scan(Path(parent))

    def test_distribution(self):
        entries = dict(release["sources"]())
        self.assertTrue(release["REQUIRED"] <= entries.keys())
        self.assertFalse(any(n.endswith((".apk", ".jar", ".so", ".zip")) for n in entries))
        release["third_party"]()
