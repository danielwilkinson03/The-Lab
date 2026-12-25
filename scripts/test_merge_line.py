"""Checks that merge_line.py only calls something checked if it is. Run: python3 -m unittest discover scripts"""
import os
import pathlib
import subprocess
import tempfile
import unittest

from merge_line import included, out_of_date, unchecked

APP = "the app's checks"
RELAY = "the relay's checks"
TOGETHER = "the app and the relay together"


class MergeLineTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.addCleanup(os.chdir, os.getcwd())
        os.chdir(folder.name)
        self.git("init", "-q", "-b", "main")
        self.main = self.commit({"app/a.kt": "1", "relay/r.ts": "1", "README.md": "1"})

    def git(self, *args):
        who = ["-c", "user.name=test", "-c", "user.email=test@example.com", "-c", "commit.gpgsign=false"]
        return subprocess.run(["git", *who, *args], check=True, capture_output=True, text=True).stdout.strip()

    def commit(self, files):
        for name, text in files.items():
            pathlib.Path(name).parent.mkdir(parents=True, exist_ok=True)
            pathlib.Path(name).write_text(text)
        self.git("add", "-A")
        self.git("commit", "-q", "-m", "x")
        return self.git("rev-parse", "HEAD")

    def missing(self, result, **passed):
        return unchecked(result, self.main, lambda workflow: passed.get(workflow.split(".")[0], []))

    def test_an_unchecked_change_is_found(self):
        self.assertEqual([APP], self.missing(self.commit({"app/a.kt": "2"})))

    def test_a_checked_change_passes(self):
        change = self.commit({"app/a.kt": "2"})
        self.assertEqual([], self.missing(change, android=[change]))

    def test_a_pass_from_before_the_last_change_does_not_count(self):
        before = self.commit({"app/a.kt": "2"})
        self.assertEqual([APP], self.missing(self.commit({"scripts/b.py": "2"}), android=[before]))

    def test_main_having_moved_is_found(self):
        checked = self.commit({"app/a.kt": "2"})
        self.git("checkout", "-q", self.main)
        self.main = self.commit({"app/b.kt": "3"})
        self.git("merge", "-q", "--no-edit", checked)
        self.assertEqual([APP], self.missing("HEAD", android=[checked]))

    def test_words_alone_need_no_new_run(self):
        checked = self.commit({"app/a.kt": "2"})
        self.assertEqual([], self.missing(self.commit({"README.md": "2", "docs/d.md": "2"}), android=[checked]))
        self.assertEqual([], self.missing(self.commit({"app/a.kt": "1"})))

    def test_words_inside_the_app_do_need_one(self):
        self.assertEqual([APP], self.missing(self.commit({"app/notes.md": "2"})))

    def test_the_relay_needs_its_own_checks(self):
        change = self.commit({"relay/r.ts": "2"})
        self.assertEqual([RELAY], self.missing(change, android=[change]))
        self.assertEqual([], self.missing(change, relay=[change]))

    def test_app_and_relay_changes_that_never_met_are_found(self):
        relay = self.commit({"relay/r.ts": "2"})
        self.git("checkout", "-q", self.main)
        self.main = self.commit({"claude/sync.kt": "2"})
        self.git("merge", "-q", "--no-edit", relay)
        self.assertEqual([TOGETHER], self.missing("HEAD", android=[self.main], relay=[relay]))
        self.assertEqual([], self.missing("HEAD", android=[self.main], relay=["HEAD"]))

    def lined_up(self):
        """PR 2 behind PR 1. Returns the commits of both."""
        self.git("update-ref", "refs/remotes/origin/main", self.main)
        first = self.commit({"app/first.kt": "1"})
        self.git("checkout", "-q", self.main)
        self.commit({"app/second.kt": "1"})
        self.git("merge", "-q", "--no-ff", "-m", "Line up behind PR 1, First", "-m", "Lined-up-behind: 1", first)
        return first, self.git("rev-parse", "HEAD")

    def pull(self, head, state="open", draft=False, merged_at=None):
        return lambda number: {"state": state, "draft": draft, "merged_at": merged_at, "head": {"sha": head}}

    def test_what_a_branch_includes_is_remembered_until_it_lands(self):
        first, second = self.lined_up()
        self.assertEqual({1}, included(second))
        self.assertEqual(set(), included(first))
        self.git("update-ref", "refs/remotes/origin/main", second)
        self.assertEqual(set(), included(second))

    def test_a_ready_or_landed_one_ahead_is_fine(self):
        first, second = self.lined_up()
        self.assertEqual([], out_of_date(second, self.pull(first)))
        self.assertEqual([], out_of_date(second, self.pull(first, state="closed", merged_at="2031-04-05")))

    def test_a_withdrawn_or_fixed_one_ahead_is_found(self):
        first, second = self.lined_up()
        self.git("checkout", "-q", first)
        fixed = self.commit({"app/first.kt": "2"})
        self.assertIn("taken out", out_of_date(second, self.pull(fixed, draft=True))[0])
        self.assertIn("taken out", out_of_date(second, self.pull(first, state="closed"))[0])
        self.assertIn("has changed since", out_of_date(second, self.pull(fixed))[0])


if __name__ == "__main__":
    unittest.main()
