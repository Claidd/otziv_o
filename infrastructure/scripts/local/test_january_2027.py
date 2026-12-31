"""Run with python3 -B -m unittest discover -s infrastructure/scripts/local -p test_january_2027.py."""
import unittest
from datetime import date

from january_2027 import BACK, DAY, START, Task, distribute, update_sql


class JanuaryDistributionTest(unittest.TestCase):
    minutes = {"P": 5, "R": 6, "W": 2, "N": 8, "C": 7, "B": 4}

    def test_balance_uses_existing_work_without_moving_it(self):
        current = Task("C", 1, 1, 12, BACK)
        overdue = Task("N", 2, 2, 12, START - DAY)
        moved = Task("P", 3, 3, 12, START)
        chosen, load = distribute([current, overdue, moved], {}, self.minutes, 2)
        self.assertEqual(chosen[current], BACK)
        self.assertEqual(chosen[overdue], BACK)
        self.assertEqual(chosen[moved], BACK + DAY)
        self.assertEqual(load[12, BACK], 15)
        self.assertEqual(load[12, BACK + DAY], 5)

    def test_order_tail_recovery_first_and_no_new_saturday(self):
        held = Task("P", 10, 8, 12, START, held=True)
        recovery = Task("R", 11, 8, 12, START + 4 * DAY)
        bad = Task("B", 12, 8, 12, START + 5 * DAY)
        original_tail = date(2027, 1, 13)
        chosen, _ = distribute([held, bad, recovery], {8: original_tail}, self.minutes, 2)
        previous = original_tail
        for task in [recovery, held, bad]:
            self.assertIn((chosen[task] - previous).days, (3, 4))
            self.assertNotEqual(chosen[task].weekday(), 5)
            previous = chosen[task]

    def test_walk_cannot_delay_or_overlap_publication(self):
        walk = Task("W", 1, 2, 12, START, publication=BACK + 2 * DAY)
        chosen, _ = distribute([walk], {}, self.minutes, 2)
        self.assertEqual(chosen[walk], BACK)
        unsafe = Task("W", 2, 2, 12, START, publication=BACK + DAY)
        with self.assertRaisesRegex(ValueError, "No safe walk"):
            distribute([unsafe], {}, self.minutes, 2)

    def test_undo_requires_the_post_change_version_and_restores_null(self):
        walk = ["W", "55", None, "2027-01-08", 9, 12, 21, "2027-01-16"]
        undo = update_sql(walk, True)
        self.assertIn("row_version=10", undo)
        self.assertIn("review_walk_available_from=NULL", undo)
        self.assertIn("review_publish_date='2027-01-16'", undo)
        with self.assertRaises(ValueError):
            update_sql(["W", "invalid", *walk[2:]], True)


if __name__ == "__main__":
    unittest.main()
