"""Preview the January 2027 transfer. Writes require an explicit action and the preview digest.

Default target: isolated local Docker. --production runs on the Docker host only.
No SSH client, deployment, settings changes or sending operations are included.
"""
import argparse
from datetime import date
import hashlib
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys

if Path(__file__).is_file():  # Also runnable as a two-file Python zip application.
    sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import january_2027_plan as schedule
from january_2027_plan import require


def docker(*args, sql=None):
    return subprocess.run(["docker", *args], input=sql, text=True, check=True,
                          stdout=subprocess.PIPE).stdout.strip()


def database(production):
    """Pin both container IDs. Never fall back to a different project or a remote context."""
    require(not os.environ.get("DOCKER_HOST"), "Unset DOCKER_HOST before running this command")
    endpoint = docker("context", "inspect", "--format", "{{.Endpoints.docker.Host}}")
    require(endpoint.startswith(("unix://", "npipe://")), "Local Docker socket required")
    project = "otziv-prod" if production else "otziv-prod-local"
    expected_db = "my-mysql" if production else "otziv-prod-local-mysql-1"

    def container(service):
        cid = docker("ps", "--no-trunc", "-q", "--filter", "label=com.docker.compose.project=" + project,
                     "--filter", "label=com.docker.compose.service=" + service)
        require(re.fullmatch("[a-f0-9]{64}", cid), "Expected one running " + service + " in " + project)
        require(docker("inspect", "--format", "{{.State.Health.Status}}", cid) == "healthy",
                "Unhealthy " + service)
        return cid

    db, app = container("mysql"), container("app")
    require(docker("inspect", "--format", "{{.Name}}", db) == "/" + expected_db, "Unexpected MySQL container")
    days = docker("exec", app, "printenv", "OTZIV_STAFF_DAYS_OFF")
    require(set(days.split(",")) == {str(schedule.START + i * schedule.DAY) for i in range(6)},
            "Calendar is missing or different in the running application")
    require(docker("exec", app, "printenv", "TZ") == "Asia/Irkutsk", "Unexpected business time zone")
    require(docker("exec", app, "printenv", "SPRING_PROFILES_ACTIVE") == "prod", "Unexpected app profile")

    def mysql(sql):
        return docker("exec", "-i", db, "sh", "-c",
                      'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql --no-defaults -u"$MYSQL_USER" '
                      '--batch --raw --skip-column-names --skip-reconnect --default-character-set=utf8mb4 '
                      '"$MYSQL_DATABASE"', sql=sql)

    result = mysql("""START TRANSACTION READ ONLY;
        SELECT @@server_uuid, @@session.time_zone, CURRENT_DATE,
          (SELECT COUNT(*) FROM flyway_schema_history WHERE version='1.10.414' AND success=1),
          (SELECT COUNT(*) FROM app_settings WHERE
             (setting_key='client.messages.live.enabled' AND setting_value='false') OR
             (setting_key='payments.tbank.runtime-mode' AND setting_value='TEST') OR
             (setting_key='workload.live.mode' AND setting_value='SHADOW')),
          (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND engine='InnoDB'
            AND table_name IN ('reviews','bad_review_tasks','review_recovery_tasks','scheduled_client_message_state',
            'common_invoices','paper_invoice_document','specialist_manual_payment_reviews'));
        ROLLBACK;""")
    uuid, zone, today, migrated, safe, tables = result.split("\t")
    require(migrated == "1" and tables == "7" and zone == "+08:00", "Check migration 414, engines and DB time zone")
    require(production or safe == "3", "Local sandbox must be off and external operations disabled")
    return mysql, (project, uuid), date.fromisoformat(today)


def digest(value):
    return hashlib.sha256(json.dumps(value, sort_keys=True, separators=(",", ":")).encode()).hexdigest()


def journal(identity, rows, changes):
    # Bind approval to the database, all scheduling inputs and every output date.
    # Query row order is immaterial. No customer messages, names or credentials.
    inputs = digest({k: sorted(v) for k, v in rows.items()})
    return {"format": "january-2027-v1", "target": list(identity), "inputs": inputs, "changes": changes}


def save(path, record):
    require(not any((p / ".git").exists() for p in path.resolve().parents), "Keep the journal outside Git")
    require(path.parent.is_dir() and not path.parent.stat().st_mode & 0o077, "Use a private journal directory")
    with os.fdopen(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w") as out:
        json.dump(record, out)
        out.flush()
        os.fsync(out.fileno())
    if hasattr(os, "O_DIRECTORY"):
        parent = os.open(path.parent, os.O_RDONLY | os.O_DIRECTORY)
        try:
            os.fsync(parent)
        finally:
            os.close(parent)


def load(path, identity):
    mode = path.lstat().st_mode
    require(stat.S_ISREG(mode) and not mode & 0o077, "Expected private journal file")
    record = json.loads(path.read_text(encoding="utf-8"))
    require(record["format"] == "january-2027-v1" and record["target"] == list(identity),
            "Journal belongs to a different database or project")
    return record


def verify_backup(artifact):
    """Check the encrypted artifact against the manifest of the standard deployment backup."""
    require(artifact and artifact.is_file() and not artifact.is_symlink()
            and artifact.name.startswith("pre-deploy-") and artifact.name.endswith(".sql.gz.enc"),
            "Specify the encrypted backup created by deploy.ps1")
    manifest = Path(str(artifact) + ".manifest")
    meta = dict(line.split("=", 1) for line in manifest.read_text().splitlines() if line)
    require(meta["FORMAT"] == "OTZIV-PREDEPLOY-DB-V2" and meta["ARTIFACT"] == artifact.name and
            artifact.stat().st_size == int(meta["BYTES"]) > 0, "Invalid pre-deploy backup manifest")
    checksum = hashlib.sha256()
    with artifact.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            checksum.update(block)
    require(checksum.hexdigest() == meta["SHA256"].lower(), "Backup checksum mismatch")

def run(args):
    mysql, identity, today = database(args.production)
    if args.production and (args.apply or args.undo):
        require(schedule.START - schedule.DAY <= today < schedule.BACK, "Outside this release's calendar window")
        verify_backup(args.backup)
    if args.undo:
        record = load(args.undo, identity)
        changes = record["changes"]
    else:
        rows = schedule.snapshot(mysql)
        changes = schedule.plan(rows)
        record = journal(identity, rows, changes)
        counts = {row[6] for row in changes if row[0] in schedule.KINDS}
        print(f"Total {len(changes)} rows. Work in {len(counts)} orders.")
        if not changes:
            print("Nothing to move")
            return
        if not args.apply:
            print("Preview only. Plan:", digest(record))
            return

    require(args.expect == digest(record), "Plan changed or wrong journal. Preview again before applying")
    sql = schedule.transaction(changes, undo=bool(args.undo), server_uuid=identity[1], production=args.production)
    if args.apply:
        save(args.apply, record)
    count = mysql(sql)
    require(count == str(len(changes)), "Unexpected transaction result. Verify before retrying")
    print("Reverted" if args.undo else "Committed", count, "rows")
    if args.apply:
        remaining, _, _ = schedule.forecast(schedule.snapshot(mysql))
        require(not remaining, "Committed, but more tasks have appeared. Inspect a new preview")
        print("Verified: no eligible dates remain in the holiday interval")


def main():
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--production", action="store_true", help="Run on the production Docker host")
    action = parser.add_mutually_exclusive_group()
    action.add_argument("--apply", type=Path, metavar="NEW_JOURNAL")
    action.add_argument("--undo", type=Path, metavar="JOURNAL")
    parser.add_argument("--expect", help="Digest from the preview for this database")
    parser.add_argument("--backup", type=Path, help="Encrypted pre-deployment backup on the production host")
    args = parser.parse_args()
    if args.apply or args.undo:
        if not args.expect or not re.fullmatch("[a-f0-9]{64}", args.expect):
            parser.error("A write requires --expect from the matching preview")
        if args.production and not args.backup:
            parser.error("A production write requires --backup from deploy.ps1")
    try:
        run(args)
    except (ValueError, KeyError, OSError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"Stopped: {error}\n")


if __name__ == "__main__":
    main()
