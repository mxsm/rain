"""Verify the signed Rain reactor bundle locally, using an existing trusted GnuPG keyring."""
import argparse
import hashlib
import io
from pathlib import Path, PurePosixPath
import subprocess
import tempfile
import xml.etree.ElementTree as ET
from zipfile import ZipFile


def verify(bundle, version, gpg):
    modules = {"rain", "distribution", "rain-uidgenerator-core", "rain-uidgenerator-client",
               "rain-uidgenerator-server", "rain-uidgenerator-jmh"}
    expected = set()
    for module in modules:
        suffixes = [".pom"]
        if module not in {"rain", "distribution"}:
            suffixes += [".jar", "-sources.jar", "-javadoc.jar"]
        for suffix in suffixes:
            expected.add(f"com/github/mxsm/{module}/{version}/{module}-{version}{suffix}")

    with ZipFile(bundle) as archive, tempfile.TemporaryDirectory() as temp:
        payloads = {name for name in archive.namelist() if name.endswith((".jar", ".pom"))}
        if payloads != expected:
            raise ValueError(f"Artifact mismatch: missing={expected - payloads}, unexpected={payloads - expected}")
        for name in sorted(payloads):
            data = archive.read(name)
            if name.endswith(".pom"):
                pom = ET.fromstring(data)
                module = PurePosixPath(name).parts[-3]
                artifact = pom.findtext("{*}artifactId")
                artifact_version = pom.findtext("{*}version") or pom.findtext("{*}parent/{*}version")
                group = pom.findtext("{*}groupId") or pom.findtext("{*}parent/{*}groupId")
                if (group, artifact, artifact_version) != ("com.github.mxsm", module, version):
                    raise ValueError(f"Unexpected POM coordinates in {name}")
            else:
                with ZipFile(io.BytesIO(data)) as jar:
                    suffix = ".java" if name.endswith("-sources.jar") else ".class"
                    if name.endswith("-javadoc.jar"):
                        if "index.html" not in jar.namelist():
                            raise ValueError(f"Missing Javadoc index in {name}")
                    elif not any(entry.endswith(suffix) for entry in jar.namelist()):
                        raise ValueError(f"Missing {suffix} payload in {name}")
            for algorithm in ("md5", "sha1", "sha256", "sha512"):
                actual = hashlib.new(algorithm, data).hexdigest()
                if archive.read(name + "." + algorithm).decode("ascii").strip().lower() != actual:
                    raise ValueError(f"{algorithm} mismatch for {name}")

            # Only write controlled local filenames. GnuPG verifies the detached signature
            # against the exact bytes already checked above, without fetching any public keys.
            Path(temp, "artifact").write_bytes(data)
            Path(temp, "artifact.asc").write_bytes(archive.read(name + ".asc"))
            result = subprocess.run([gpg, "--batch", "--no-auto-key-retrieve", "--verify", "artifact.asc", "artifact"],
                                    cwd=temp, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
            if result.returncode:
                raise ValueError(f"Signature failed for {name}: {result.stderr.decode(errors='replace')}")
            print(f"Verified {name}")
    print(f"Verified {len(expected)} signed artifacts across {len(modules)} modules.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bundle", type=Path)
    parser.add_argument("version", help="Expected reactor version")
    parser.add_argument("--gpg", default="gpg", help="Path to GnuPG")
    args = parser.parse_args()
    verify(args.bundle, args.version, args.gpg)
