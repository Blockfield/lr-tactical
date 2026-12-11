"""Rebuild the pinned LR Tactical patch with the native JDK."""

import os
from pathlib import Path
import sys
import tempfile

sys.path.insert(0, str(Path(__file__).resolve().parent))
from toolchain import call, download, ROOT  # noqa: E402

ASM = (
    ("asm-9.8.jar", "876eab6a83daecad5ca67eb9fcabb063c97b5aeb8cf1fca7a989ecde17522051"),
    (
        "asm-tree-9.8.jar",
        "14b7880cb7c85eed101e2710432fc3ffb83275532a6a894dc4c4095d49ad59f1",
    ),
)
JAVAC_FLAGS = ("-J-Xmx128m", "--release", "21", "-proc:none", "-Xlint:all", "-Werror")

OUTPUT_JAR = "lrtactical-1.21.1-0.4.1-bf8.jar"
UPSTREAM_JAR = "lrtactical-1.21.1-0.4.1.jar"
UPSTREAM_URL = "https://cdn.modrinth.com/data/8hZjfq1y/versions/cTxYuDdW/lrtactical-1.21.1-0.4.1.jar"
UPSTREAM_SHA256 = "94ac509a1f327fcc5f3a72b4972fd0fe06717b03e337a55ada00a914b7e3bc9f"


def compile_transformer(output):
    jars = [
        download(
            name,
            f"https://repo.maven.apache.org/maven2/org/ow2/asm/{name.removesuffix('-9.8.jar')}/9.8/{name}",
            checksum,
        )
        for name, checksum in ASM
    ]
    classpath = os.pathsep.join(map(str, jars))
    call(
        "javac",
        *JAVAC_FLAGS,
        "-cp",
        classpath,
        "-d",
        output,
        ROOT / "scripts/PatchLrTactical.java",
    )
    return classpath + os.pathsep + str(output)


def main():
    upstream = download(UPSTREAM_JAR, UPSTREAM_URL, UPSTREAM_SHA256)
    output = ROOT / "files/mods" / OUTPUT_JAR
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as temporary:
        classpath = compile_transformer(temporary)
        candidate = Path(temporary) / "candidate.jar"
        call(
            "java",
            "-Xmx128m",
            "-Xverify:all",
            "-cp",
            classpath,
            "PatchLrTactical",
            upstream,
            candidate,
        )
        candidate.replace(output)


if __name__ == "__main__":
    main()
