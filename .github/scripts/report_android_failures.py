"""Turn Gradle compile errors and failed JUnit cases into GitHub annotations.

Annotations are readable through the public checks API, so CI failures can be
diagnosed without downloading logs. Messages are truncated and never include
environment variables or secrets.
"""
import glob
import os
import re
import sys
import xml.etree.ElementTree as ET


def esc(text: str) -> str:
    return text.replace("%", "%25").replace("\r", "").replace("\n", "%0A")


def emit(title: str, lines):
    body = "\n".join(lines)[:3500]
    if body:
        print(f"::error title={esc(title)}::{esc(body)}")


def main() -> None:
    log_path = sys.argv[1] if len(sys.argv) > 1 else "android-build.log"
    results_dir = sys.argv[2] if len(sys.argv) > 2 else "android/app/build/test-results"

    compile_lines, other_lines = [], []
    if os.path.exists(log_path):
        with open(log_path, encoding="utf-8", errors="replace") as handle:
            log = handle.read().splitlines()
        for line in log:
            if re.match(r"^e: ", line) or "error:" in line and ".kt" in line:
                compile_lines.append(re.sub(r"^.*?/android/", "android/", line))
        capture = False
        for line in log:
            if line.startswith("* What went wrong:"):
                capture = True
            elif line.startswith("* Try:"):
                capture = False
            if capture:
                other_lines.append(line)
    emit("Kotlin compile errors", compile_lines[:40])

    failures = []
    for path in glob.glob(os.path.join(results_dir, "**", "*.xml"), recursive=True):
        try:
            root = ET.parse(path).getroot()
        except ET.ParseError:
            continue
        for case in root.iter("testcase"):
            for tag in ("failure", "error"):
                node = case.find(tag)
                if node is not None:
                    detail = (node.get("message") or "") + "\n" + (node.text or "")
                    detail_lines = [l for l in detail.splitlines() if l.strip()][:12]
                    failures.append(f"{case.get('classname')}.{case.get('name')}:\n" + "\n".join(detail_lines))
    for index, failure in enumerate(failures[:8]):
        emit(f"Failed test {index + 1}/{len(failures)}", failure.splitlines())
    if not compile_lines and not failures:
        emit("Gradle failure", other_lines[:40])


if __name__ == "__main__":
    main()
