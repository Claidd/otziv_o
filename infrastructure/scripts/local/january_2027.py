"""One-off rehearsal for 1–6 Jan 2027. No network or production connection options.

Read the local Compose MySQL snapshot. The default is a dry run. --apply FILE
saves the dated changes in a new private journal before the guarded transaction.
--undo FILE reverses this exact rehearsal only if the affected rows are unchanged.
"""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import january_2027_plan as schedule
from january_2027_plan import BACK, DAY, KINDS, QUERIES, START, TABLES, Task, distribute, plan, require, update_sql

MYSQL = "otziv-prod-local-mysql-1"
APP = "otziv-prod-local-app-1"


def docker(*args, sql=None):
    return subprocess.run(["docker", *args], input=sql, text=True, check=True,
                          stdout=subprocess.PIPE).stdout.strip()


def mysql(sql):
    return docker("exec", "-i", MYSQL, "sh", "-c",
                  'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u"$MYSQL_USER" '
                  '--default-character-set=utf8mb4 --batch --raw --skip-column-names --skip-reconnect "$MYSQL_DATABASE"',
                  sql=sql)


def local_only():
    require(not os.environ.get("DOCKER_HOST"), "Unset DOCKER_HOST for this local rehearsal")
    endpoint = docker("context", "inspect", "--format", "{{.Endpoints.docker.Host}}")
    require(endpoint.startswith(("unix://", "npipe://")), "Local Docker socket required")
    for name in (APP, MYSQL):
        project = docker("inspect", "--format", '{{index .Config.Labels "com.docker.compose.project"}}', name)
        require(project == "otziv-prod-local", "Unexpected Docker project")
    days = docker("exec", APP, "printenv", "OTZIV_STAFF_DAYS_OFF")
    require(set(days.split(",")) == {str(START + i * DAY) for i in range(6)}, "Check staff dates in app")
    checks = mysql("""SELECT COUNT(*) FROM app_settings WHERE
        (setting_key='client.messages.live.enabled' AND setting_value='false') OR
        (setting_key='payments.tbank.runtime-mode' AND setting_value='TEST') OR
        (setting_key='workload.live.mode' AND setting_value='SHADOW')""")
    require(checks == "3", "Only the ordinary isolated local stack is supported")


def snapshot():
    return schedule.snapshot(mysql)


def execute(changes, undo=False):
    count = mysql(schedule.transaction(changes, undo))
    require(count == str(len(changes)), "Unexpected SQL response")
    print("Reverted" if undo else "Applied", count, "changes to local MySQL")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--apply", type=Path, metavar="NEW_JOURNAL")
    group.add_argument("--undo", type=Path, metavar="JOURNAL")
    args = parser.parse_args()
    local_only()
    if args.undo:
        execute(json.loads(args.undo.read_text(encoding="utf-8")), undo=True)
        return
    changes = plan(snapshot())
    if not changes or not args.apply:
        print("No changes made")
        return
    # Keep the private journal out of source control. Never overwrite an earlier one.
    require(Path(__file__).resolve().parents[3] not in args.apply.resolve().parents,
            "Keep the journal outside the working tree")
    with os.fdopen(os.open(args.apply, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w") as stream:
        json.dump(changes, stream)
        stream.flush()
        os.fsync(stream.fileno())
    execute(changes)


if __name__ == "__main__":
    main()
