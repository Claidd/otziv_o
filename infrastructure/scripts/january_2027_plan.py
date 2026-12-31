"""Scheduling rules and guarded SQL shared by both January rehearsals and the release."""
from collections import Counter, defaultdict
from dataclasses import dataclass
from datetime import date, datetime, time, timedelta
import re

START = date(2027, 1, 1)
BACK = date(2027, 1, 7)
SPREAD_END = date(2027, 1, 12)
DAY = timedelta(days=1)
# Choose whole orders first when a recovery releases later work.
KINDS = ("P", "B", "R", "W")
RATES = {"P": "publish-minutes-per-card", "B": "bad-minutes-per-task",
         "R": "recovery-minutes-per-task", "N": "new-minutes-per-card",
         "C": "correction-minutes-per-order"}


def require(ok, why):
    if not ok:
        raise ValueError(why)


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


def distribute(tasks, tails, minutes, gap, worker_count=None):
    """Reserve unchanged work, then allocate each order and the independent walk queue."""
    worker_count = worker_count or max(1, len({task.worker for task in tasks}))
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
        # Half the team average, plus the individual workload.
        return load[task.worker, day] + team[day] / (2 * worker_count)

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
    "workers": """SELECT DISTINCT w.worker_id FROM managers m JOIN workers_users ww ON ww.user_id=m.user_id
        JOIN workers w ON w.worker_id=ww.worker_id JOIN users u ON u.id=w.user_id WHERE u.active=1""",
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
        AND s.order_status_title='Публикация' AND o.order_complete=0 AND o.order_waiting_for_client=0""",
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
                """status='WAITING' AND credited_at IS NOT NULL AND disputed_at IS NULL
                AND settled_at IS NULL AND deadline_at > NOW(6)"""),
}


def queries():
    planned = dict(QUERIES)
    for kind, (table, key, field, condition) in TABLES.items():
        if kind not in KINDS:
            planned[kind] = f"""SELECT {key},{field} FROM {table} WHERE {condition}
                AND {field}>='2027-01-01' AND {field}<'2027-01-07'"""
    return planned


def snapshot(read_sql):
    # A single, consistent snapshot covers every planning input.
    parts = ["START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY"]
    for name, query in queries().items():
        parts.extend([f"SELECT '@{name}'", query])
    result = {}
    for line in read_sql(";\n".join(parts + ["ROLLBACK;"])).splitlines():
        if line.startswith("@"):
            rows = result[line[1:]] = []
        else:
            rows.append(line.split("\t"))
    require(result.keys() == queries().keys(), "Incomplete snapshot")
    return result


def shifted_time(kind, original):
    when = original + (BACK - START)
    return max(when, datetime.combine(BACK, time(12))) if kind == "dispute" else when


def forecast(rows):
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
        require(walked in ("0", "1"), "Unknown walk status")
        if walked == "0" and holiday(pub):
            # No explicit walk date to move. Preserve the flag, plan the publication first,
            # then derive the new walk from it. Store the old publication as the guard in the journal.
            require(order not in holds and release == "NULL", f"Review {key} needs manual walk review")
            tasks.append(Task("P", key, order, worker, pub, False, floor, pub, version))
            continue
        tasks.append(Task("P", key, order, worker, pub, order in holds, floor, version=version))
        if walked == "0":
            require(order not in holds, f"Review {key} needs manual walk review")
            appearance = pub - look * DAY
            if release != "NULL":
                appearance = max(appearance, date.fromisoformat(release))
                require(not holiday(appearance), "Existing explicit walk date inside break")
            tasks.append(Task("W", key, order, worker, appearance, publication=pub, version=version))

    workers = {int(row[0]) for row in rows["workers"]}
    require(workers and all(task.worker in workers for task in tasks),
            "Inactive or unassigned specialist in the plan")
    chosen, load = distribute(tasks, tails, minutes, gap, len(workers))
    for item, target in list(chosen.items()):
        if item.kind == "P" and item.publication == item.source and holiday(item.source):
            appearance = target - look * DAY
            require(appearance >= BACK and appearance.weekday() != 5,
                    f"Review {item.key} needs a separate safe walk date")
            walk = Task("W", item.key, item.order, item.worker, appearance,
                        publication=target, version=item.version)
            chosen[walk] = appearance
            load[item.worker, appearance] += minutes["W"]
        if item.kind in KINDS and holiday(item.source):
            changes.append([item.kind, str(item.key), None if item.kind == "W" else str(item.source),
                            str(target), item.version, item.worker, item.order, str(item.publication)])
    for kind in sorted(TABLES.keys() - set(KINDS)):
        for key, stamp in rows[kind]:
            when = shifted_time(kind, datetime.fromisoformat(stamp))
            changes.append([kind, key, stamp, when.isoformat(" ", timespec="microseconds"), 0, 0, 0, ""])
    return sorted(changes), chosen, load


def plan(rows):
    changes, chosen, load = forecast(rows)
    print("Changes:", dict(Counter(row[0] for row in changes)))
    print("Day         tasks  minutes  (including work awaiting an account)")
    for n in range(12):
        day = START + n * DAY
        print(day, f"{sum(d == day for d in chosen.values()):6}", f"{sum(v for (_, d), v in load.items() if d == day):8}")
    return changes


def update_sql(change, undo):
    kind, key, before, after, version, worker, order, pub = change
    table, primary, field, condition = TABLES[kind]
    require(re.fullmatch(r"[0-9a-fA-F-]{36}" if kind == "paper" else r"\d+", key), "Unexpected key")
    require(all(type(n) is int for n in (version, worker, order)), "Invalid metadata")
    if kind in KINDS:
        require(date.fromisoformat(after).weekday() != 5, "Saturday is not a transfer date")
        require(BACK <= date.fromisoformat(after) and (before is None if kind == "W"
                else holiday(date.fromisoformat(before))), "Unexpected dates")
    else:
        old = datetime.fromisoformat(before)
        require(holiday(old.date()) and datetime.fromisoformat(after) == shifted_time(kind, old),
                "Unexpected time")
    # Do not accept free text even when reading an undo file.
    for value in [before, after, pub]:
        require(value is None or re.fullmatch(r"[0-9 .:-]*", value), "Invalid date format")
    assignments = ""
    if kind in ("P", "W"):
        condition += (f" AND review_worker={worker} AND row_version={version + int(undo)}"
                      f" AND EXISTS (SELECT 1 FROM order_details d JOIN orders o ON o.order_id=d.order_detail_order"
                      f" JOIN order_statuses s ON s.order_status_id=o.order_status"
                      f" WHERE d.order_detail_id=review_order_details AND o.order_id={order}"
                      f" AND s.order_status_title='Публикация' AND o.order_complete=0 AND o.order_waiting_for_client=0)")
        assignments = ",row_version=row_version+1"
        if kind == "P":
            require(pub in (before, str(date.max)), "Unknown publication walk state")
            condition += (" AND review_vigul=0 AND review_walk_available_from IS NULL"
                          if pub == before else " AND review_vigul=1")
        if kind == "W":
            require(date.fromisoformat(after) < date.fromisoformat(pub), "Walk after publication")
            condition += f" AND review_publish_date='{pub}'"
    elif kind in ("B", "R"):
        task = "bad_review_task" if kind == "B" else "review_recovery_task"
        condition += f" AND {task}_worker={worker}"
        if kind == "R":
            condition += (f" AND COALESCE({task}_order,-{task}_archive_order_id,-{task}_batch)={order}")
        else:
            condition += f" AND {task}_order={order}"
    if undo and kind == "dispute":
        condition += f" AND '{before}' > NOW(6)"
    source, target = (after, before) if undo else (before, after)
    expected = "NULL" if source is None else f"'{source}'"
    replacement = "NULL" if target is None else f"'{target}'"
    return (f"UPDATE {table} SET {field}={replacement}{assignments} WHERE {primary}='{key}' "
            f"AND {field} <=> {expected} AND {condition};\n"
            "INSERT INTO changed_one VALUES (ROW_COUNT());")


def remaining_checks():
    """Recheck eligibility in the same transaction, before any COMMIT."""
    for name, sql in queries().items():
        if name in {"reviews", "bad", "recovery"}:
            field = {"reviews": "review_publish_date", "bad": "bad_review_task_scheduled_date",
                     "recovery": "review_recovery_task_scheduled_date"}[name]
            sql += f" AND {field} BETWEEN '2027-01-01' AND '2027-01-06'"
        elif name not in TABLES:
            continue
        yield f"INSERT INTO changed_one VALUES (NOT EXISTS ({sql}));"
    yield """INSERT INTO changed_one VALUES (NOT EXISTS (
        SELECT 1 FROM reviews r JOIN order_details d ON d.order_detail_id=r.review_order_details
        JOIN orders o ON o.order_id=d.order_detail_order JOIN order_statuses s ON s.order_status_id=o.order_status
        JOIN app_settings a ON a.setting_key='nagul.lookahead.days'
        WHERE r.review_publish=0 AND r.review_vigul=0 AND s.order_status_title='Публикация'
        AND o.order_complete=0 AND o.order_waiting_for_client=0
        AND GREATEST(COALESCE(r.review_walk_available_from,DATE('1970-01-01')),
            DATE_SUB(r.review_publish_date,INTERVAL CAST(a.setting_value AS UNSIGNED) DAY))
            BETWEEN '2027-01-01' AND '2027-01-06'));"""


def transaction(changes, undo=False, server_uuid=None, production=False):
    """A failed predicate stops the batch and rolls back all earlier updates on disconnect."""
    require(len({(c[0], c[1]) for c in changes}) == len(changes), "Duplicate change")
    statements = [
        "SET SESSION innodb_lock_wait_timeout=5;",
        "CREATE TEMPORARY TABLE changed_one(n INT NOT NULL CHECK(n=1)) ENGINE=InnoDB;",
        "SET TRANSACTION ISOLATION LEVEL READ COMMITTED;",
        "START TRANSACTION;",
        "INSERT INTO changed_one VALUES (GET_LOCK('otziv_january_2027',0));",
    ]
    if server_uuid is not None:
        require(re.fullmatch(r"[a-f0-9-]{36}", server_uuid), "Invalid server UUID")
        statements.append(f"INSERT INTO changed_one VALUES (@@server_uuid='{server_uuid}');")
    if production:
        require(server_uuid is not None, "Production server identity required")
        statements.append("""INSERT INTO changed_one VALUES (@@session.time_zone='+08:00'
            AND CURRENT_DATE BETWEEN '2026-12-31' AND '2027-01-06');""")
    statements.append("DELETE FROM changed_one;")
    statements.extend(update_sql(row, undo) for row in changes)
    statements.append("SELECT COUNT(*) FROM changed_one;")
    if not undo:
        statements.extend(remaining_checks())
    statements.append("COMMIT;")
    return "\n".join(statements)
