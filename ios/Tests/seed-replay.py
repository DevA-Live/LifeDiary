"""Seed a lost CREATE acknowledgement for ReplayUITests on a disposable simulator."""
import argparse
import datetime
import hashlib
import json
import os
from pathlib import Path
import ssl
import subprocess
import urllib.parse
import urllib.request
import uuid


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run", type=Path, help="start-sync-qa.sh run directory")
    parser.add_argument("simulator", type=uuid.UUID, help="dedicated simulator with the Debug app installed")
    parser.add_argument("--check", type=Path, metavar="FIXTURE", help="verify the seeded file after the UI test")
    args = parser.parse_args()
    os.umask(0o077)
    container = subprocess.check_output([
        "xcrun", "simctl", "get_app_container", str(args.simulator), "com.lifediary.ios", "data"
    ], text=True).strip()
    store = Path(container) / "Library/Application Support/ScheduleSync"
    if args.check:
        fixture = json.loads(args.check.read_text())
        state = json.loads((store / fixture["filename"]).read_text())
        if state["outbox"] or state["conflicts"] or state["cursor"] != "1":
            raise ValueError("Seeded outbox was not acknowledged and persisted")
        if state["records"] != {fixture["entityID"]: fixture["receipt"]["record"]}:
            raise ValueError("Unexpected persisted schedule after replay")
        print("Verified persisted acknowledgement in the original outbox.")
        return

    runtime = json.loads((args.run / "runtime.json").read_text())
    properties = dict(line.split("=", 1) for line in (args.run / "control.properties").read_text().splitlines())
    origin = f"https://localhost:{int(runtime['port'])}"
    trust = ssl.create_default_context(cafile=str(args.run / "ca.pem"))

    def request(path, body=None, control=False, bearer=None):
        req = urllib.request.Request(origin + path)
        if control:
            req.add_header("X-QA-Control", properties["controlKey"])
        if body is not None:
            req.add_header("Content-Type", "application/json")
            req.data = json.dumps(body).encode()
        if bearer:
            req.add_header("Authorization", "Bearer " + bearer)
        with urllib.request.urlopen(req, context=trust, timeout=10) as response:
            return json.loads(response.read() or "{}")

    if request("/__qa/status", control=True)["instance"] != runtime["instance"]:
        raise ValueError("QA instance mismatch")
    profile = str(uuid.uuid4()).upper()
    user = {"email": "replay-" + profile.lower() + "@example.test", "password": "QA-only-" + uuid.uuid4().hex}
    request("/api/v2/auth/register", user)
    mail = request("/__qa/mail?" + urllib.parse.urlencode({"email": user["email"], "purpose": "VERIFY"}), control=True)
    request("/api/v2/auth/verify", {"token": mail["token"]})
    access = request("/api/v2/auth/mobile/login", user)["accessToken"]
    account = request("/api/v2/auth/me", bearer=access)
    if account["email"] != user["email"] or request("/api/v2/sync/pull?cursor=0", bearer=access)["records"]:
        raise ValueError("Expected a fresh synthetic account")
    payload = dict(title="Replay " + profile[:8], timeType="DATE_ONLY", date=datetime.date.today().isoformat(),
                   endDateExclusive=None, startAt=None, endAt=None, zoneId=None, category="OTHER",
                   status="UPCOMING", memo="", location="", notificationEnabled=False)
    op = dict(operationId=str(uuid.uuid4()), entityType="SCHEDULE", entityId=str(uuid.uuid4()),
              action="CREATE", baseRevision=None, payload=payload)
    receipt = request("/api/v2/sync/push", op, bearer=access)
    if receipt["record"]["revision"] != "1" or receipt["operationId"] != op["operationId"]:
        raise ValueError("Unexpected initial receipt")

    # The CREATE committed. Simulate termination before the client could persist the acknowledgement.
    namespace = f"test|{profile}|{origin}|{account['id'].upper()}"
    filename = hashlib.sha256(namespace.encode()).hexdigest() + ".json"
    store.mkdir(parents=True, exist_ok=True)
    with (store / filename).open("x") as target:
        json.dump({"cursor": "0", "records": {}, "outbox": [op], "conflicts": []}, target)
    fixture = {**user, "origin": origin, "profile": profile, "operationID": op["operationId"], "entityID": op["entityId"],
               "receipt": receipt, "filename": filename}
    path = args.run / ("replay-" + profile + ".json")
    with path.open("x") as target:
        json.dump(fixture, target)
    print(path)


if __name__ == "__main__":
    main()
