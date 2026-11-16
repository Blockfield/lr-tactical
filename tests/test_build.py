import importlib.util
import json
import re
import subprocess
import sys
import tempfile
import unittest
import zipfile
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
            output = root / "files/mods" / build.OUTPUT_JAR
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
            output = root / "files/mods" / build.OUTPUT_JAR
            self.assertEqual(b"verified transformed archive", output.read_bytes())
            self.assertEqual([output], list(output.parent.iterdir()))


class AnimationMolangTests(unittest.TestCase):
    NUMBER = re.compile(r"^-?(?:\d+(?:\.\d+)?|\.\d+)(?:[eE][+-]?\d+)?$")
    DANGLING = re.compile(r"[-+*/^]\s*$")

    @classmethod
    def keyframe_string_ok(cls, value):
        text = value.strip()
        return bool(cls.NUMBER.match(text)) or not cls.DANGLING.search(text)

    @classmethod
    def vectors(cls, node):
        if isinstance(node, dict):
            for value in node.values():
                yield from cls.vectors(value)
        elif isinstance(node, list):
            if any(isinstance(value, (int, float)) for value in node):
                yield node
            for value in node:
                if isinstance(value, (dict, list)):
                    yield from cls.vectors(value)

    @classmethod
    def problems(cls, document):
        bad = []
        for vector in cls.vectors(document.get("animations", {})):
            bad.extend(
                value
                for value in vector
                if isinstance(value, str) and not cls.keyframe_string_ok(value)
            )
        return bad

    def test_dangling_operators_rejected(self):
        document = {
            "animations": {
                "melee_3": {
                    "bones": {
                        "camera": {
                            "rotation": {
                                "1.0": {"post": [4.69, 0, "0-"]},
                                "1.2083": {"post": [-0.935, 0, "-"]},
                            }
                        }
                    }
                }
            }
        }
        self.assertEqual(["0-", "-"], self.problems(document))

    def test_numbers_and_molang_accepted(self):
        document = {
            "animations": {
                "idle": {
                    "bones": {
                        "arm": {
                            "rotation": {
                                "0.0": {
                                    "pre": [0, "query.x * 2", -1.845],
                                    "post": [0, 0, 0],
                                    "lerp_mode": "catmullrom",
                                }
                            }
                        }
                    }
                }
            }
        }
        self.assertEqual([], self.problems(document))

    def test_built_jar_animation_jsons_parse(self):
        jar = ROOT / "files/mods" / build.OUTPUT_JAR
        if not jar.is_file():
            self.skipTest("built jar missing; run just build first")
        with zipfile.ZipFile(jar) as archive:
            names = [n for n in archive.namelist() if n.endswith(".animation.json")]
            self.assertNotEqual([], names)
            bad = {
                name: self.problems(json.loads(archive.read(name).decode("utf-8")))
                for name in names
            }
        self.assertEqual(
            {name: [] for name in names},
            bad,
            f"GeckoLib would reject keyframe strings: {bad}",
        )


class M67FailClosedTests(unittest.TestCase):
    M67 = "data/lrtactical/index/throwable/m67.json"

    @classmethod
    def setUpClass(cls):
        cls._temporary = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls._temporary.cleanup)
        cls.classpath = build.compile_transformer(cls._temporary.name)

    def run_patch(self, mutate):
        upstream = build.download(
            build.UPSTREAM_JAR, build.UPSTREAM_URL, build.UPSTREAM_SHA256
        )
        mutated = Path(self._temporary.name) / "upstream.jar"
        with zipfile.ZipFile(upstream) as zin, zipfile.ZipFile(mutated, "w") as zout:
            for item in zin.infolist():
                data = zin.read(item.filename)
                if item.filename == self.M67:
                    data = mutate(data)
                    if data is None:
                        continue
                zout.writestr(item, data)
        with self.assertRaises(subprocess.CalledProcessError):
            build.call(
                "java",
                "-Xmx128m",
                "-Xverify:all",
                "-cp",
                self.classpath,
                "PatchLrTactical",
                mutated,
                Path(self._temporary.name) / "out.jar",
            )

    def test_missing_m67_entry_fails(self):
        self.run_patch(lambda data: None)

    def test_extended_m67_numbers_fail(self):
        def widen(data):
            text = data.decode("utf-8")
            for old, new in (
                ('"prepare_time": 16', '"prepare_time": 160'),
                ('"life_time": 75', '"life_time": 750'),
                ('"radius": 5.5', '"radius": 5.55'),
            ):
                self.assertIn(old, text)
                text = text.replace(old, new)
            return text.encode("utf-8")

        self.run_patch(widen)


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
