"""Checks that merge_line.py only calls something checked if it is. Run: python3 -m unittest discover scripts"""
import os
import pathlib
import subprocess
import tempfile
import unittest

from merge_line import unchecked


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
        self.assertEqual(["android.yml"], self.missing(self.commit({"app/a.kt": "2"})))

    def test_a_checked_change_passes(self):
        change = self.commit({"app/a.kt": "2"})
        self.assertEqual([], self.missing(change, android=[change]))

    def test_a_pass_from_before_the_last_change_does_not_count(self):
        before = self.commit({"app/a.kt": "2"})
        self.assertEqual(["android.yml"], self.missing(self.commit({"scripts/b.py": "2"}), android=[before]))

    def test_main_having_moved_is_found(self):
        checked = self.commit({"app/a.kt": "2"})
        self.git("checkout", "-q", self.main)
        self.main = self.commit({"app/b.kt": "3"})
        self.git("merge", "-q", "--no-edit", checked)
        self.assertEqual(["android.yml"], self.missing("HEAD", android=[checked]))

    def test_words_alone_need_no_new_run(self):
        checked = self.commit({"app/a.kt": "2"})
        self.assertEqual([], self.missing(self.commit({"README.md": "2", "docs/d.md": "2"}), android=[checked]))
        self.assertEqual([], self.missing(self.commit({"app/a.kt": "1"})))

    def test_words_inside_the_app_do_need_one(self):
        self.assertEqual(["android.yml"], self.missing(self.commit({"app/notes.md": "2"})))

    def test_the_relay_needs_its_own_checks(self):
        change = self.commit({"relay/r.ts": "2"})
        self.assertEqual(["relay.yml"], self.missing(change, android=[change]))
        self.assertEqual([], self.missing(change, relay=[change]))


if __name__ == "__main__":
    unittest.main()
