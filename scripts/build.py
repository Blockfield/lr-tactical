"""Rebuild the pinned LR Tactical patch with the native JDK."""

import os
from pathlib import Path
import sys
import tempfile

sys.path.insert(0, str(Path(__file__).resolve().parent))
from toolchain import call, download, ROOT

jars = [
    download(
        "asm-9.8.jar",
        "https://repo.maven.apache.org/maven2/org/ow2/asm/asm/9.8/asm-9.8.jar",
        "876eab6a83daecad5ca67eb9fcabb063c97b5aeb8cf1fca7a989ecde17522051",
    ),
    download(
        "asm-tree-9.8.jar",
        "https://repo.maven.apache.org/maven2/org/ow2/asm/asm-tree/9.8/asm-tree-9.8.jar",
        "14b7880cb7c85eed101e2710432fc3ffb83275532a6a894dc4c4095d49ad59f1",
    ),
]
upstream = download(
    "lrtactical-1.21.1-0.4.1.jar",
    "https://cdn.modrinth.com/data/8hZjfq1y/versions/cTxYuDdW/lrtactical-1.21.1-0.4.1.jar",
    "94ac509a1f327fcc5f3a72b4972fd0fe06717b03e337a55ada00a914b7e3bc9f",
)
output = ROOT / "files/mods/lrtactical-1.21.1-0.4.1-bf1.jar"
output.parent.mkdir(parents=True, exist_ok=True)
with tempfile.TemporaryDirectory() as temporary:
    classpath = os.pathsep.join(map(str, jars))
    call(
        "javac",
        "-cp",
        classpath,
        "-d",
        temporary,
        ROOT / "scripts/PatchLrTactical.java",
    )
    call(
        "java",
        "-cp",
        classpath + os.pathsep + temporary,
        "PatchLrTactical",
        upstream,
        output,
    )
