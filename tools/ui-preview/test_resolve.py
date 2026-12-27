"""Проверки разрешения зависимостей без обращения в Maven."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


class ResolveTest(unittest.TestCase):
    def setUp(self):
        cache = tempfile.TemporaryDirectory()
        self.addCleanup(cache.cleanup)
        self.root = Path(cache.name)
        self.http = self.root / "http"
        self.http.mkdir()

    def fixture(self, group, data):
        stem = f"{group.replace('.', '_')}_runtime_1.0_runtime-1.0"
        jar = "runtime-1.0.jar"
        entry = {"name": jar, "url": jar, "sha256": hashlib.sha256(data).hexdigest()}
        module = {"variants": [{"attributes": {"org.gradle.usage": "java-runtime"}, "files": [entry]}]}
        (self.http / f"{stem}.module").write_text(json.dumps(module))
        path = self.http / f"{stem}.jar"
        path.write_bytes(data)
        return path

    def resolve(self, *groups):
        return subprocess.run(
            [sys.executable, Path(__file__).with_name("resolve.py"), *(f"{g}:runtime:1.0" for g in groups)],
            text=True, capture_output=True, env=dict(os.environ, UI_PREVIEW_CACHE=str(self.root)),
        )

    def test_equal_filenames_do_not_alias(self):
        self.fixture("one.runtime", b"first")
        self.fixture("two.runtime", b"second")
        for groups in [("one.runtime", "two.runtime"), ("two.runtime", "one.runtime")]:
            result = self.resolve(*groups)
            self.assertEqual(0, result.returncode, result.stderr)
            jars = [Path(p) for p in result.stdout.splitlines()]
            self.assertEqual(2, len(set(jars)))
            self.assertEqual([b"first", b"second"], [p.read_bytes() for p in jars])

    def test_wrong_digest_prevents_publication(self):
        data = self.fixture("one.runtime", b"expected")
        data.write_bytes(b"partial")
        result = self.resolve("one.runtime")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("Контрольная сумма", result.stderr)
        self.assertFalse(any((self.root / "libs").rglob("*.jar")))


if __name__ == "__main__":
    unittest.main()
