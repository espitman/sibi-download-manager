"""macOS only. Exercise the copy engine on two freshly created virtual filesystems."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET


def run(*args, **kwargs):
    subprocess.run(args, check=True, **kwargs)


def main():
    if shutil.disk_usage(tempfile.gettempdir()).free < 12 * 2**30:
        raise RuntimeError("Need at least 12 GiB free for disposable image files")
    root = Path(tempfile.mkdtemp(prefix="sdm-f015-")).resolve()
    mounts = []
    try:
        for folder, fs in (("fat", "MS-DOS FAT32"), ("ex", "ExFAT")):
            mount = root / folder
            mount.mkdir()
            image = root / (folder + ".sparseimage")
            run("hdiutil", "create", "-size", "6g", "-type", "SPARSE", "-fs", fs,
                "-volname", "SDM015" + folder.upper(), str(image))
            run("hdiutil", "attach", "-nobrowse", "-mountpoint", str(mount), str(image))
            mounts.append(mount)
        run("./gradlew", "--offline", ":app:testDebugUnitTest", "--rerun", "--tests",
            "*DurablePublicationTest.filesystemCopyAndRecovery",
            env=dict(os.environ, SDM_TEST_FAT32=str(root / "fat"), SDM_TEST_EXFAT=str(root / "ex")))
        report = next(Path("app/build/test-results/testDebugUnitTest").glob("*DurablePublicationTest.xml"))
        log = ET.parse(report).findtext("system-out") or ""
        if "FAT32 bytes=" not in log or "bytes=4294967313 " not in log:
            raise RuntimeError("Missing large-file evidence")
        print(log)
    finally:
        for mount in reversed(mounts):
            run("hdiutil", "detach", str(mount))
        for image in root.glob("*.sparseimage"):
            image.unlink()
        for folder in ("fat", "ex"):
            if (root / folder).exists():
                (root / folder).rmdir()
        root.rmdir()


if __name__ == "__main__":
    main()
