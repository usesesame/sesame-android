#!/usr/bin/env python3
import hashlib
import json
import re
import sys
from pathlib import Path

root = Path(__file__).resolve().parent
source = root / "privileged-browsers" / "google-privileged-apps.json"
digest_file = root / "privileged-browsers" / "google-privileged-apps.json.sha256"
target = (
    root.parent
    / "app/src/main/kotlin/app/usesesame/android/autofill/PrivilegedBrowsers.kt"
)

PACKAGE_NAME = re.compile(r"[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+")
FINGERPRINT = re.compile(r"[0-9A-F]{2}(:[0-9A-F]{2}){31}")


def main(argv: list[str]) -> int:
    if len(argv) == 1:
        output = target
    elif len(argv) == 3 and argv[1] == "--output":
        output = Path(argv[2])
    else:
        print("usage: generate-privileged-browsers.py [--output PATH]", file=sys.stderr)
        return 2
    raw = source.read_bytes()
    expected = digest_file.read_text().split()[0]
    actual = hashlib.sha256(raw).hexdigest()
    if actual != expected:
        print(f"{source.name} has sha256 {actual}, expected {expected}", file=sys.stderr)
        return 1
    apps = json.loads(raw)["apps"]
    lines = [
        "package app.usesesame.android.autofill",
        "",
        "internal object PrivilegedBrowsers {",
        "    val SIGNERS: Map<String, Set<String>> = mapOf(",
    ]
    seen = set()
    release = {}
    userdebug = set()
    for app in apps:
        if app["type"] != "android":
            print(f"unexpected entry type {app['type']}", file=sys.stderr)
            return 1
        info = app["info"]
        name = info["package_name"]
        if not PACKAGE_NAME.fullmatch(name) or name in seen:
            print(f"unusable or repeated package name {name}", file=sys.stderr)
            return 1
        seen.add(name)
        release[name] = set()
        for signature in info["signatures"]:
            fingerprint = signature["cert_fingerprint_sha256"]
            if not FINGERPRINT.fullmatch(fingerprint):
                print(f"unusable fingerprint for {name}", file=sys.stderr)
                return 1
            digest = fingerprint.replace(":", "").lower()
            if signature.get("build") == "release":
                release[name].add(digest)
            elif signature.get("build") == "userdebug":
                userdebug.add(digest)
            else:
                print(f"unexpected build kind for {name}", file=sys.stderr)
                return 1
    for name, digests in release.items():
        trusted = digests - userdebug
        if not trusted:
            continue
        lines.append(f'        "{name}" to setOf(')
        lines.extend(f'            "{digest}",' for digest in sorted(trusted))
        lines.append("        ),")
    lines.extend(["    )", "}", ""])
    output.write_text("\n".join(lines))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
