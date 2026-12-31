"""Regression checks for the one-off release CLI. No Docker daemon required."""
import hashlib
import os
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import january_2027_release as release
from january_2027_release import schedule


UUID = "a8b5ec98-772f-4c15-b394-32c700d8e60a"
TARGET = ("otziv-prod", UUID)
CHANGE = ["P", "83", "2027-01-04", "2027-01-08", 9, 12, 21, "9999-12-31"]


class ReleaseChecks(unittest.TestCase):
    def test_production_preflight_is_read_only_and_refuses_old_schema(self):
        def docker(*cmd, sql=None):
            if cmd[0] == "context":
                return "unix:///var/run/docker.sock"
            if cmd[0] == "ps":
                self.assertIn("label=com.docker.compose.project=otziv-prod", cmd)
                return "b" * 64 if cmd[-1].endswith("app") else "a" * 64
            if cmd[0] == "inspect":
                return "/my-mysql" if cmd[2] == "{{.Name}}" else "healthy"
            if sql is not None:
                self.assertIn("TRANSACTION READ ONLY", sql)
                self.assertNotIn("UPDATE ", sql)
                return f"{UUID}\t+08:00\t2027-01-01\t{migrated}\t0\t7"
            return {"OTZIV_STAFF_DAYS_OFF": ",".join(f"2027-01-0{i}" for i in range(1, 7)),
                    "TZ": "Asia/Irkutsk", "SPRING_PROFILES_ACTIVE": "prod"}[cmd[-1]]

        with patch.dict(os.environ, {"DOCKER_HOST": ""}), patch.object(release, "docker", docker):
            migrated = 0
            with self.assertRaisesRegex(ValueError, "migration"):
                release.database(True)
            migrated = 1
            _, identity, today = release.database(True)
            self.assertEqual((identity, today), (TARGET, schedule.START))

    def test_refuse_remote_docker_daemon(self):
        with patch.dict(os.environ, {"DOCKER_HOST": "tcp://example.invalid"}), patch.object(release, "docker") as client:
            with self.assertRaisesRegex(ValueError, "DOCKER_HOST"):
                release.database(True)
            client.assert_not_called()

    def test_digest_covers_inputs_and_target_but_not_mysql_row_order(self):
        def fingerprint(rows, target=TARGET):
            return release.digest(release.journal(target, {"workers": rows}, [CHANGE]))
        self.assertEqual(fingerprint([[1], [2]]), fingerprint([[2], [1]]))
        self.assertNotEqual(fingerprint([[1]]), fingerprint([[2]]))
        self.assertNotEqual(fingerprint([[1]]), fingerprint([[1]], ("otziv-prod-local", UUID)))

    def test_journal_is_exclusive_private_and_database_bound(self):
        with TemporaryDirectory() as root:
            path = Path(root) / "undo.json"
            record = release.journal(TARGET, {}, [CHANGE])
            release.save(path, record)
            self.assertEqual(record, release.load(path, TARGET))
            with self.assertRaises(FileExistsError):
                release.save(path, record)
            with self.assertRaisesRegex(ValueError, "different"):
                release.load(path, ("otziv-prod-local", UUID))

    def test_backup_artifact_must_match_the_deploy_manifest(self):
        with TemporaryDirectory() as root:
            file = Path(root) / "pre-deploy-test.sql.gz.enc"
            file.write_bytes(b"test")
            sha = hashlib.sha256(file.read_bytes()).hexdigest()
            Path(str(file) + ".manifest").write_text(
                f"FORMAT=OTZIV-PREDEPLOY-DB-V2\nARTIFACT={file.name}\nBYTES=4\nSHA256={sha}\n")
            release.verify_backup(file)
            file.write_bytes(b"edit")
            with self.assertRaisesRegex(ValueError, "checksum"):
                release.verify_backup(file)

    def test_production_transaction_uses_current_identity_and_final_checks(self):
        sql = schedule.transaction([CHANGE], server_uuid=UUID, production=True)
        self.assertIn("@@server_uuid='" + UUID + "'", sql)
        self.assertIn("CURRENT_DATE BETWEEN", sql)
        self.assertIn("o.order_complete=0", sql)
        self.assertIn("s.order_status_title='Публикация'", sql)
        self.assertIn("delivery_status IS NULL", sql)
        self.assertIn("deadline_at > NOW(6)", sql)
        self.assertLess(sql.index("ROW_COUNT()"), sql.index("NOT EXISTS"))
        self.assertTrue(sql.endswith("COMMIT;"))
        with self.assertRaisesRegex(ValueError, "Duplicate"):
            schedule.transaction([CHANGE, CHANGE])

    def test_unwalked_publication_recomputes_its_walk_without_completing_it(self):
        rows = {k: [] for k in schedule.queries()}
        rows.update(workers=[["12"]], walk=[["3"]], tails=[["21", "2027-01-25"]],
                    reviews=[["83", "21", "12", "2027-01-03", "0", "NULL", "NULL", "9"]],
                    rates=[["nagul.lookahead.days", "14"], ["review.account.walk-delay-days", "2"]]
                    + [["workload.shadow." + k, "5"] for k in schedule.RATES.values()])
        changes, chosen, load = schedule.forecast(rows)
        self.assertEqual(len(changes), 1)
        self.assertEqual(changes[0][3], "2027-01-28")
        self.assertEqual({task.kind: str(day) for task, day in chosen.items()},
                         {"P": "2027-01-28", "W": "2027-01-14"})
        self.assertEqual(load[12, schedule.BACK + 7 * schedule.DAY], 3)
        for undo in (False, True):
            sql = schedule.update_sql(changes[0], undo)
            self.assertIn("review_vigul=0 AND review_walk_available_from IS NULL", sql)
            self.assertNotIn("review_vigul", sql.split(" WHERE ")[0])
            self.assertIn("review_vigul=1", schedule.update_sql(CHANGE, undo))
        rows["tails"] = []
        with self.assertRaisesRegex(ValueError, "safe walk date"):
            schedule.forecast(rows)
        rows["reviews"][0][6] = "2027-01-01"
        with self.assertRaisesRegex(ValueError, "manual walk"):
            schedule.forecast(rows)

    def test_dispute_window_and_undo_do_not_reopen_expired_work(self):
        change = ["dispute", "11", "2027-01-01 01:30:00", "2027-01-07 12:00:00", 0, 0, 0, ""]
        self.assertIn("'2027-01-01 01:30:00' > NOW(6)", schedule.update_sql(change, True))
        change[3] = "2027-01-07 01:30:00"
        with self.assertRaisesRegex(ValueError, "Unexpected time"):
            schedule.update_sql(change, False)


if __name__ == "__main__":
    unittest.main()
