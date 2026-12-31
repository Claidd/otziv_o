"""One-off rehearsal for 1–6 Jan 2027. No network or production connection options.

Read the local Compose MySQL snapshot. The default is a dry run. --apply FILE
saves the dated changes in a new private journal before the guarded transaction.
--undo FILE reverses this exact rehearsal only if the affected rows are unchanged.
"""
import argparse
from collections import Counter, defaultdict
from dataclasses import dataclass
from datetime import date, datetime, time, timedelta
import json
import os
from pathlib import Path
import re
import subprocess

START = date(2027, 1, 1)
BACK = date(2027, 1, 7)
SPREAD_END = date(2027, 1, 12)
DAY = timedelta(days=1)
MYSQL = "otziv-prod-local-mysql-1"
APP = "otziv-prod-local-app-1"
# Choose whole orders first when a recovery releases later work.
KINDS = ("P", "B", "R", "W")
RATES = {"P": "publish-minutes-per-card", "B": "bad-minutes-per-task",
         "R": "recovery-minutes-per-task", "N": "new-minutes-per-card",
         "C": "correction-minutes-per-order"}


def require(ok, why):
    if not ok:
        raise ValueError(why)


def docker(*args, sql=None):
    return subprocess.run(["docker", *args], input=sql, text=True, check=True,
                          stdout=subprocess.PIPE).stdout.strip()


def mysql(sql):
    return docker("exec", "-i", MYSQL, "sh", "-c",
                  'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u"$MYSQL_USER" '
                  '--default-character-set=utf8mb4 --batch --raw --skip-column-names "$MYSQL_DATABASE"',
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


def holiday(d):
    return START <= d < BACK


def dates(begin, end):
    while begin <= end:
        if begin.weekday() != 5:
            yield begin
        begin += DAY


@dataclass(frozen=True)
class Task:
    kind: str
    key: int
    order: int
    worker: int
    source: date
    held: bool = False
    earliest: date = date.min
    publication: date = date.max
    version: int = 0


def distribute(tasks, tails, minutes, gap):
    """Reserve unchanged work, then allocate each order and the independent walk queue."""
    chosen = {}
    load = Counter()
    team = Counter()
    recoveries = {}
    orders = defaultdict(list)
    walks = []

    def add(task, day):
        require(task not in chosen and day >= BACK, "Duplicate task or holiday date")
        chosen[task] = day
        load[task.worker, day] += minutes[task.kind]
        team[day] += minutes[task.kind]
        if task.kind == "R":
            recoveries[task.order] = max(day, recoveries.get(task.order, BACK))

    def cost(task, day):
        # Half the team average for 14 specialists, plus the individual workload.
        return load[task.worker, day] + team[day] / 28

    for task in tasks:
        if holiday(task.source) and task.kind == "W":
            walks.append(task)
        elif holiday(task.source) and task.kind in KINDS:
            orders[task.order].append(task)
        elif not task.held:
            add(task, max(BACK, task.source))

    for group in orders.values():
        group.sort(key=lambda t: (t.kind != "R", t.source, t.key))

    def priority(order):
        tail = tails.get(order, date.min)
        return orders[order][0].kind != "R", tail < BACK, tail, orders[order][0].source, order

    for order in sorted(orders, key=priority):
        previous = tails.get(order, date.min)
        for task in orders[order]:
            first = max(BACK, previous + 3 * DAY, task.earliest)
            last = max(first, SPREAD_END) if previous < START else first + DAY
            if first.weekday() == 5:
                last = max(last, first + DAY)
            when = min(dates(first, last), key=lambda d: (cost(task, d) + 1.5 * (d - first).days, d))
            add(task, when)
            previous = when

    for task in tasks:
        if task.held and not holiday(task.source):
            add(task, max(BACK, task.source, recoveries[task.order]))
    for task in sorted(walks, key=lambda t: (t.publication, t.key)):
        options = list(dates(BACK, min(SPREAD_END, task.publication - gap * DAY)))
        require(options, f"No safe walk date for review {task.key}")
        add(task, min(options, key=lambda d: (cost(task, d), d)))
    require(len(chosen) == len(tasks), "Missing work in forecast")
    for task, day in chosen.items():
        if task.held:
            require(day >= recoveries[task.order], "Unfinished recovery")
    return chosen, load


# Read only the columns used for the plan. No chat content or credentials are exported.
QUERIES = {
    "rates": """SELECT setting_key,setting_value FROM app_settings WHERE
             setting_key IN ('nagul.lookahead.days','review.account.walk-delay-days')
             OR setting_key LIKE 'workload.shadow.%-minutes-per-%'""",
    "walk": "SELECT effective_minutes FROM workload_shadow_estimate_stats WHERE section_code='NAGUL'",
    "tails": """SELECT d.order_detail_order,MAX(r.review_publish_date)
        FROM reviews r JOIN order_details d ON d.order_detail_id=r.review_order_details
        WHERE r.review_publish_date NOT BETWEEN '2027-01-01' AND '2027-01-06'
        GROUP BY d.order_detail_order""",
    "reviews": """SELECT r.review_id,d.order_detail_order,r.review_worker,r.review_publish_date,
            r.review_vigul,r.review_account_walk_not_before,r.review_walk_available_from,r.row_version
        FROM reviews r JOIN order_details d ON d.order_detail_id=r.review_order_details
        JOIN orders o ON o.order_id=d.order_detail_order
        JOIN order_statuses s ON s.order_status_id=o.order_status
        WHERE r.review_publish=0 AND r.review_publish_date IS NOT NULL
        AND s.order_status_title='Публикация'""",
    "new": """SELECT r.review_id,o.order_id,o.order_worker,DATE(o.order_status_changed_at)
        FROM reviews r JOIN order_details d ON d.order_detail_id=r.review_order_details
        JOIN orders o ON o.order_id=d.order_detail_order JOIN order_statuses s ON s.order_status_id=o.order_status
        WHERE s.order_status_title='Новый' AND o.order_complete=0 AND o.order_waiting_for_client=0
        AND r.review_publish=0 AND (r.review_text IS NULL OR TRIM(r.review_text)=''
             OR LOWER(TRIM(r.review_text)) REGEXP '^(текст отзыва|нужно подставить|нужно подсавить|подставить текст|подсавить текст)')""",
    "correction": """SELECT o.order_id,o.order_id,o.order_worker,DATE(o.order_status_changed_at)
        FROM orders o JOIN order_statuses s ON s.order_status_id=o.order_status
        WHERE s.order_status_title='Коррекция' AND o.order_complete=0 AND o.order_waiting_for_client=0""",
    "bad": """SELECT bad_review_task_id,bad_review_task_order,bad_review_task_worker,bad_review_task_scheduled_date
        FROM bad_review_tasks WHERE bad_review_task_status='NEW'""",
    "recovery": """SELECT t.review_recovery_task_id,COALESCE(t.review_recovery_task_order,
        -t.review_recovery_task_archive_order_id,-t.review_recovery_task_batch),
        t.review_recovery_task_worker,t.review_recovery_task_scheduled_date
        FROM review_recovery_tasks t JOIN review_recovery_batches b
        ON b.review_recovery_batch_id=t.review_recovery_task_batch
        WHERE t.review_recovery_task_status='PLANNED' AND b.review_recovery_batch_status='OPEN'""",
}

# Each transition has a narrow business predicate, also applied during undo.
# kind: table, primary key, changed field, expected state
TABLES = {
    "P": ("reviews", "review_id", "review_publish_date", "review_publish=0"),
    "W": ("reviews", "review_id", "review_walk_available_from", "review_publish=0 AND review_vigul=0"),
    "B": ("bad_review_tasks", "bad_review_task_id", "bad_review_task_scheduled_date",
          "bad_review_task_status='NEW'"),
    "R": ("review_recovery_tasks", "review_recovery_task_id", "review_recovery_task_scheduled_date",
          """review_recovery_task_status='PLANNED' AND EXISTS (SELECT 1 FROM review_recovery_batches
             WHERE review_recovery_batch_id=review_recovery_task_batch AND review_recovery_batch_status='OPEN')"""),
    "message": ("scheduled_client_message_state", "state_id", "next_attempt_at",
                """state_status='ACTIVE' AND locked_until IS NULL AND delivery_status IS NULL
                AND delivery_token IS NULL"""),
    "common": ("common_invoices", "invoice_id", "next_reminder_at",
               """status IN ('INVOICED','REMINDER') AND paid_at IS NULL AND closed_at IS NULL
               AND paper_invoice_automation_hold=0 AND paper_invoice_review_hold=0"""),
    "paper": ("paper_invoice_document", "id", "paper_next_reminder_at",
              """stage='WAITING_PAYMENT' AND paid_at IS NULL AND cancel_requested_at IS NULL
              AND paper_reminder_state='PENDING' AND target_kind='COMMON_PART'
              AND EXISTS (SELECT 1 FROM common_invoice_paper_parts WHERE part_id=target_id AND automation_hold=0 AND paid_at IS NULL AND cancelled_at IS NULL)"""),
    "dispute": ("specialist_manual_payment_reviews", "id", "deadline_at",
                "status='WAITING' AND credited_at IS NOT NULL AND disputed_at IS NULL AND settled_at IS NULL"),
}


def snapshot():
    queries = dict(QUERIES)
    for kind, (table, key, field, condition) in TABLES.items():
        if kind not in KINDS:
            queries[kind] = f"""SELECT {key},{field} FROM {table} WHERE {condition}
                AND {field}>='2027-01-01' AND {field}<'2027-01-07'"""
    # A single, consistent snapshot covers every planning input.
    parts = ["START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY"]
    for name, query in queries.items():
        parts.extend([f"SELECT '@{name}'", query])
    result = {}
    for line in mysql(";\n".join(parts + ["ROLLBACK;"])).splitlines():
        if line.startswith("@"):
            rows = result[line[1:]] = []
        else:
            rows.append(line.split("\t"))
    return result


def plan(rows):
    settings = dict(rows["rates"])
    look = int(settings["nagul.lookahead.days"])
    gap = int(settings["review.account.walk-delay-days"])
    minutes = {k: int(settings["workload.shadow." + v]) for k, v in RATES.items()}
    minutes["W"] = int(rows["walk"][0][0])
    require(look > gap > 0 and min(minutes.values()) > 0, "Invalid settings")
    tails = {int(k): date.fromisoformat(v) for k, v in rows["tails"]}
    tasks, changes, holds = [], [], set()
    for kind, group in (("R", "recovery"), ("B", "bad"), ("N", "new"), ("C", "correction")):
        for key, order, worker, day in rows[group]:
            task = Task(kind, int(key), int(order), int(worker), date.fromisoformat(day))
            tasks.append(task)
            if kind == "R":
                holds.add(task.order)
            if kind in ("R", "B") and not holiday(task.source):
                tails[task.order] = max(task.source, tails.get(task.order, date.min))
    for key, order, worker, pub, walked, floor, release, version in rows["reviews"]:
        pub = date.fromisoformat(pub)
        key, order, worker, version = map(int, (key, order, worker, version))
        floor = date.min if floor == "NULL" else date.fromisoformat(floor)
        tasks.append(Task("P", key, order, worker, pub, order in holds, floor, version=version))
        if walked == "0":
            require(not holiday(pub) and order not in holds, f"Review {key} needs manual walk review")
            appearance = pub - look * DAY
            if release != "NULL":
                appearance = max(appearance, date.fromisoformat(release))
                require(not holiday(appearance), "Existing explicit walk date inside break")
            tasks.append(Task("W", key, order, worker, appearance, publication=pub, version=version))

    chosen, load = distribute(tasks, tails, minutes, gap)
    for item, target in chosen.items():
        if item.kind in KINDS and holiday(item.source):
            changes.append([item.kind, str(item.key), None if item.kind == "W" else str(item.source),
                            str(target), item.version, item.worker, item.order, str(item.publication)])
    for kind in TABLES.keys() - set(KINDS):
        for key, stamp in rows[kind]:
            when = datetime.fromisoformat(stamp) + (BACK - START)
            if kind == "dispute":
                # Two early deadlines otherwise expire before the shift begins.
                when = max(when, datetime.combine(BACK, time(12)))
            changes.append([kind, key, stamp, when.isoformat(" ", timespec="microseconds"), 0, 0, 0, ""])
    print("Changes:", dict(Counter(row[0] for row in changes)))
    print("Day         tasks  minutes  (including work awaiting an account)")
    for n in range(12):
        day = START + n * DAY
        print(day, f"{sum(d == day for d in chosen.values()):6}", f"{sum(v for (_, d), v in load.items() if d == day):8}")
    return sorted(changes)


def update_sql(change, undo):
    kind, key, before, after, version, worker, order, pub = change
    table, primary, field, condition = TABLES[kind]
    require(re.fullmatch(r"[0-9a-fA-F-]{36}" if kind == "paper" else r"\d+", key), "Unexpected key")
    require(all(type(n) is int for n in (version, worker, order)), "Invalid metadata")
    if kind in KINDS:
        date.fromisoformat(after)
        require(BACK <= date.fromisoformat(after) and (before is None if kind == "W"
                else holiday(date.fromisoformat(before))), "Unexpected dates")
    else:
        old = datetime.fromisoformat(before)
        require(holiday(old.date()) and datetime.fromisoformat(after).date() == old.date() + (BACK - START),
                "Unexpected time")
    # Do not accept free text even when reading an undo file.
    for value in [before, after, pub]:
        require(value is None or re.fullmatch(r"[0-9 .:-]*", value), "Invalid date format")
    assignments = ""
    if kind in ("P", "W"):
        condition += (f" AND review_worker={worker} AND row_version={version + int(undo)}"
                      f" AND EXISTS (SELECT 1 FROM order_details WHERE order_detail_id=review_order_details"
                      f" AND order_detail_order={order})")
        assignments = ",row_version=row_version+1"
        if kind == "W":
            require(date.fromisoformat(after) < date.fromisoformat(pub), "Walk after publication")
            condition += f" AND review_publish_date='{pub}'"
    elif kind in ("B", "R"):
        task = "bad_review_task" if kind == "B" else "review_recovery_task"
        condition += f" AND {task}_worker={worker}"
        if order > 0:
            condition += f" AND {task}_order={order}"
    source, target = (after, before) if undo else (before, after)
    expected = "NULL" if source is None else f"'{source}'"
    replacement = "NULL" if target is None else f"'{target}'"
    return (f"UPDATE {table} SET {field}={replacement}{assignments} WHERE {primary}='{key}' "
            f"AND {field} <=> {expected} AND {condition};\n"
            "INSERT INTO changed_one VALUES (ROW_COUNT());")


def execute(changes, undo=False):
    # MySQL in batch mode stops at the first error. A stale task aborts the entire
    # transaction (including prior updates) on the enforced CHECK, never skip rows.
    statements = [
        "CREATE TEMPORARY TABLE changed_one(n INT NOT NULL CHECK(n=1)) ENGINE=InnoDB;",
        "START TRANSACTION;",
    ]
    statements.extend(update_sql(row, undo) for row in changes)
    statements.append("SELECT COUNT(*) FROM changed_one; COMMIT;")
    count = mysql("\n".join(statements))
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
