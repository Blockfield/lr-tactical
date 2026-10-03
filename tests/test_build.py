import importlib.util
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
import build  # noqa: E402


class BuildSafetyTests(unittest.TestCase):
    def test_import_does_not_download_or_compile(self):
        spec = importlib.util.spec_from_file_location(
            "imported_build", ROOT / "scripts/build.py"
        )
        with patch("toolchain.download") as download, patch("toolchain.call") as call:
            spec.loader.exec_module(importlib.util.module_from_spec(spec))
            download.assert_not_called()
            call.assert_not_called()

    def test_failed_transform_preserves_previous_candidate(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            output = root / "files/mods/lrtactical-1.21.1-0.4.1-bf2.jar"
            output.parent.mkdir(parents=True)
            output.write_bytes(b"reviewed candidate")

            def failed_call(*args):
                Path(args[-1]).write_bytes(b"incomplete archive")
                raise subprocess.CalledProcessError(1, args)

            with (
                patch.object(build, "ROOT", root),
                patch.object(build, "download", return_value=root / "upstream.jar"),
                patch.object(build, "compile_transformer", return_value="fixture"),
                patch.object(build, "call", side_effect=failed_call),
            ):
                with self.assertRaises(subprocess.CalledProcessError):
                    build.main()
            self.assertEqual(b"reviewed candidate", output.read_bytes())
            self.assertEqual([output], list(output.parent.iterdir()))

    def test_success_replaces_candidate_after_transform(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)

            def successful_call(*args):
                Path(args[-1]).write_bytes(b"verified transformed archive")

            with (
                patch.object(build, "ROOT", root),
                patch.object(build, "download", return_value=root / "upstream.jar"),
                patch.object(build, "compile_transformer", return_value="fixture"),
                patch.object(build, "call", side_effect=successful_call),
            ):
                build.main()
            output = root / "files/mods/lrtactical-1.21.1-0.4.1-bf2.jar"
            self.assertEqual(b"verified transformed archive", output.read_bytes())
            self.assertEqual([output], list(output.parent.iterdir()))


class BytecodeBehaviorTests(unittest.TestCase):
    def test_fuse_client_annotations_hand_ownership_and_fail_closed_guards(self):
        with tempfile.TemporaryDirectory() as temporary:
            classpath = build.compile_transformer(temporary)
            build.call(
                "javac",
                *build.JAVAC_FLAGS,
                "-cp",
                classpath,
                "-d",
                temporary,
                ROOT / "tests/LrPatchChecks.java",
            )
            build.call(
                "java", "-Xmx128m", "-Xverify:all", "-cp", classpath, "LrPatchChecks"
            )


if __name__ == "__main__":
    unittest.main()
