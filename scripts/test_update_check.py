"""Checks that update_check.py notices lost or changed records. Run: python3 -m unittest discover scripts"""
import pathlib
import sqlite3
import tempfile
import unittest

from update_check import REPAIRS, compare, read_records, repaired

SAVED_DATA = pathlib.Path(__file__).parent.parent / "core/src/test/resources/saved-data/version-3.sql"


class UpdateCheckTest(unittest.TestCase):
    def after(self, change=""):
        """What the check finds when an update runs [change] on the made-up data."""
        with tempfile.TemporaryDirectory() as folder:
            path = f"{folder}/the-lab.db"
            connection = sqlite3.connect(path)
            connection.executescript(SAVED_DATA.read_text())
            before = read_records(path)
            connection.executescript(change)
            connection.close()
            return compare(before, read_records(path))

    def test_an_update_that_changes_nothing_passes(self):
        self.assertEqual([], self.after())

    def test_a_known_fault_in_a_published_script_is_repaired_and_nothing_else(self):
        for fault, repair in REPAIRS.items():
            self.assertEqual(f"first()\n{repair}\nlast()", repaired(f"first()\n{fault}\nlast()"))
        current = (pathlib.Path(__file__).parent / "phone_check.py").read_text()
        self.assertEqual(current, repaired(current))

    def test_additions_pass(self):
        self.assertEqual([], self.after("""
            ALTER TABLE records ADD COLUMN extra TEXT;
            UPDATE records SET rev = rev + 100, json = json_set(json, '$.new_field', 1) WHERE json IS NOT NULL;
            INSERT INTO records (kind, id, rev, saved_at) VALUES ('habit', 'made-up', 500, 1);
        """))

    def test_estimates_may_be_worked_out_again(self):
        self.assertEqual([], self.after("UPDATE records SET json = '{}' WHERE kind = 'weight_trend_day'"))

    def test_a_lost_record_is_found(self):
        self.assertEqual(["food_entry made-up-food-2 is gone"], self.after("DELETE FROM records WHERE id = 'made-up-food-2'"))

    def test_a_changed_number_is_found(self):
        problems = self.after("UPDATE records SET json = json_set(json, '$.weight_g', 80151) WHERE kind = 'weigh_in'")
        self.assertEqual(1, len(problems))
        self.assertIn("weight_g changed from 80150 to 80151", problems[0])

    def test_a_lost_field_deep_inside_is_found(self):
        problems = self.after("UPDATE records SET json = json_remove(json, '$.every_day.fat_mg') WHERE kind = 'targets'")
        self.assertEqual(1, len(problems))
        self.assertIn("every_day.fat_mg is gone", problems[0])

    def test_a_lost_ingredient_is_found(self):
        self.assertEqual(1, len(self.after("UPDATE records SET json = json_remove(json, '$.ingredients[0]') WHERE kind = 'recipe'")))

    def test_a_deleted_entry_that_comes_back_is_found(self):
        self.assertTrue(self.after("UPDATE records SET json = '{}' WHERE id = 'made-up-food-3'"))


if __name__ == "__main__":
    unittest.main()
