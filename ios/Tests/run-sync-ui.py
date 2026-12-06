"""Run the native sync regression suite on a dedicated, booted iPhone simulator."""
import argparse
import json
import os
from pathlib import Path
import ssl
import subprocess
import sys
import tempfile
import urllib.request
import uuid


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("qa_directory", type=Path, help="directory printed by start-sync-qa.sh")
    parser.add_argument("simulator", type=uuid.UUID, help="dedicated simulator UUID")
    parser.add_argument("--replay-only", action="store_true", help="rerun only the lost-acknowledgement regression")
    args = parser.parse_args()
    qa = args.qa_directory.resolve()
    device = str(args.simulator).upper()
    ios = Path(__file__).resolve().parents[1]
    runtime = json.loads((qa / "runtime.json").read_text())
    properties = dict(line.split("=", 1) for line in (qa / "control.properties").read_text().splitlines()
                      if "=" in line and not line.startswith("#"))
    origin = f"https://localhost:{int(runtime['port'])}"
    status = urllib.request.Request(origin + "/__qa/status", headers={"X-QA-Control": properties["controlKey"]})
    with urllib.request.urlopen(status, context=ssl.create_default_context(cafile=str(qa / "ca.pem")), timeout=5) as response:
        if json.load(response)["instance"] != runtime["instance"]:
            raise ValueError("QA instance mismatch")

    work = Path(tempfile.mkdtemp(prefix="simulator-", dir=qa))
    print(f"Simulator results: {work}", flush=True)
    build = ["xcodebuild", "-project", str(ios / "ios.xcodeproj"), "-scheme", "ios",
             "-destination", "platform=iOS Simulator,id=" + device, "-derivedDataPath", str(work / "build")]
    subprocess.run([*build, "build-for-testing"], check=True)
    app = work / "build/Build/Products/Debug-iphonesimulator/ios.app"
    subprocess.run(["xcrun", "simctl", "install", device, str(app)], check=True)
    seed = [sys.executable, str(ios / "Tests/seed-replay.py"), str(qa), device]
    fixture = Path(subprocess.check_output(seed, text=True).strip())
    env = dict(os.environ, TEST_RUNNER_LIFEDIARY_QA_ORIGIN=origin,
               TEST_RUNNER_LIFEDIARY_QA_CONTROL=properties["controlKey"],
               TEST_RUNNER_LIFEDIARY_QA_REPLAY=fixture.read_text())
    bundle = work / "CalendarSync.xcresult"
    selectors = ["-only-testing:LifeDiaryUITests/ReplayUITests"]
    if not args.replay_only:
        selectors.append("-only-testing:LifeDiaryUITests/CalendarSyncUITests")
    subprocess.run([*build, "-parallel-testing-enabled", "NO", "-resultBundlePath", str(bundle),
                    *selectors, "test-without-building"], env=env, check=True)
    summary = json.loads(subprocess.check_output(
        ["xcrun", "xcresulttool", "get", "test-results", "summary", "--path", str(bundle)]))
    expected = 1 if args.replay_only else 3
    if summary["passedTests"] != expected or summary["skippedTests"] or summary["failedTests"]:
        raise RuntimeError(f"Expected {expected} passing native tests. Inspect the xcresult bundle.")
    subprocess.run([*seed, "--check", str(fixture)], check=True)


if __name__ == "__main__":
    main()
