#!/usr/bin/env python3
"""Lines up finished pull requests, so that they can all be checked at once instead of one after another.

  merge_line.py join         Merges main and every pull request already in the line into your branch. Then push.
  merge_line.py merge <PR>   Merges the pull request if exactly what main would become has passed every check.

The line is every open pull request that isn't a draft. Yours includes the ones ahead of it, so its checks cover them
too. When they land first, main becomes something your checks have already seen, and yours needs no second run.
Needs `gh` with access to the repo. A pull request lands with a merge commit: squashing would hide what it includes.
"""
import json
import subprocess
import sys

REPO = "repos/danielwilkinson03/the-lab"
# What has to have passed, in which workflow, and the files that matter to it. Keep the first two the same as `paths`
# and `paths-ignore` in .github/workflows/. Both workflows try the app and the relay together, hence the third.
CHECKS = {
    "the app's checks": (["android.yml"], [":/", ":(top,exclude)relay", ":(top,exclude)docs", ":(top,exclude,glob)*.md", ":(top,exclude).github/workflows/relay.yml"]),
    "the relay's checks": (["relay.yml"], [":/relay", ":/feature/workouts/src/main/assets/exercises.txt", ":/.github/workflows/relay.yml"]),
    "the app and the relay together": (["android.yml", "relay.yml"], [":/relay", ":/claude", ":/core", ":/scripts/test_sync.sh"]),
}
# `join` leaves this line in its merges, to remember which version of which pull request came in.
RECORD = "Lined-up-behind"


def git(*args, check=True):
    return subprocess.run(["git", *args], check=check, capture_output=True, text=True)


def api(path, *args):
    return json.loads(subprocess.run(["gh", "api", f"{REPO}/{path}", *args], check=True, stdout=subprocess.PIPE, text=True).stdout)


def fetch():
    git("fetch", "origin", "+refs/heads/*:refs/remotes/origin/*", "^refs/heads/ci-screenshots")


def contains(commit, other):
    answer = git("merge-base", "--is-ancestor", other, commit, check=False)
    if answer.returncode > 1:
        raise SystemExit(answer.stderr)
    return answer.returncode == 0


def included(commit):
    """The numbers of the pull requests that `join` merged into [commit] and that aren't on main yet."""
    log = git("log", f"--format=%(trailers:key={RECORD},valueonly)", f"origin/main..{commit}").stdout
    return {int(number) for number in log.split()}


def same(commit, other, paths):
    return git("diff", "--quiet", commit, other, "--", *paths, check=False).returncode == 0


def open_pulls():
    # Anyone can offer a change to a public repo. Only branches of the repo itself, which need write access, may line up.
    pulls = [pull for pull in api("pulls?state=open&base=main&per_page=100") if is_ours(pull)]
    return sorted(pulls, key=lambda pull: pull["number"])


def is_ours(pull):
    return pull["head"]["repo"] is not None and pull["head"]["repo"]["full_name"] == pull["base"]["repo"]["full_name"]


def failed(commit):
    runs = api(f"actions/runs?head_sha={commit}&per_page=100")["workflow_runs"]
    return any(run["conclusion"] == "failure" for run in runs)


def unchecked(result, main, passed):
    """The checks that haven't passed on [result], which is what main would become.

    [passed] gives the commits a workflow passed on. A check doesn't matter if nothing it looks at would change.
    """
    return [
        check for check, (workflows, paths) in CHECKS.items()
        if not same(main, result, paths)
        and not any(same(commit, result, paths) for workflow in workflows for commit in passed(workflow))
    ]


def out_of_date(commit, pull_by_number):
    """What is wrong with the pull requests included in [commit]: each must have landed, or be ready and unchanged."""
    problems = []
    for number in sorted(included(commit)):
        pull = pull_by_number(number)
        if pull["merged_at"]:
            continue
        if pull["state"] != "open" or pull["draft"]:
            problems.append(f"It includes PR {number}, which was taken out of the line. Rebuild the branch without it.")
        elif not contains(commit, pull["head"]["sha"]):
            problems.append(f"PR {number}, which it includes, has changed since. Run `merge_line.py join` and push.")
    return problems


def passed_on_github(workflow):
    runs = api(f"actions/workflows/{workflow}/runs?status=success&per_page=100")["workflow_runs"]
    commits = dict.fromkeys(run["head_sha"] for run in runs)
    # Commits of deleted branches may be missing here.
    return [commit for commit in commits if git("cat-file", "-e", f"{commit}^{{commit}}", check=False).returncode == 0]


def join():
    if git("status", "--porcelain").stdout:
        raise SystemExit("Commit your changes first.")
    fetch()
    branch = git("branch", "--show-current").stdout.strip()
    pulls = open_pulls()
    mine = next((pull["number"] for pull in pulls if pull["head"]["ref"] == branch), None)
    if not mine:
        raise SystemExit("Open a draft pull request for this branch first.")
    ahead = [("main", "origin/main", None)]
    for pull in pulls:
        number, head = pull["number"], pull["head"]["sha"]
        # One that includes mine is behind it.
        if pull["draft"] or number == mine or mine in included(head):
            continue
        if failed(head):
            print(f"Leaving out PR {number}, because its checks failed.")
        else:
            ahead.append((f"PR {number}, {pull['title']}", head, number))
    for name, commit, number in ahead:
        record = ["-m", f"{RECORD}: {number}"] if number else []
        if contains("HEAD", commit):
            print(f"Already included: {name}")
        elif git("merge", "--no-ff", "-m", f"Line up behind {name}", *record, commit, check=False).returncode:
            raise SystemExit(f"Conflict with {name}. Fix the files below, `git commit --cleanup=strip --no-edit`, and run this again.\n"
                             + git("diff", "--name-only", "--diff-filter=U").stdout)
        else:
            print(f"Now includes: {name}")
    print("Test it, push, and mark your pull request ready, so that the next one lines up behind it.")


def merge(number):
    fetch()
    pull = api(f"pulls/{number}")
    head = pull["head"]["sha"]
    if pull["state"] != "open" or pull["draft"] or not is_ours(pull):
        raise SystemExit("Only an open pull request from this repo that is marked ready can merge.")
    problems = out_of_date(head, lambda other: api(f"pulls/{other}"))
    if problems:
        raise SystemExit("\n".join(problems))
    tried = git("merge-tree", "--write-tree", "origin/main", head, check=False)
    if tried.returncode:
        raise SystemExit("It conflicts with main. Run `merge_line.py join`, push, and wait for the checks.")
    result = tried.stdout.split()[0]
    missing = unchecked(result, "origin/main", passed_on_github)
    if missing:
        raise SystemExit(f"What main would become hasn't passed {' or '.join(missing)} yet. If the checks are still "
                         "running, wait for them. If they passed, main has moved: run `merge_line.py join` and push.")
    landed = api(f"pulls/{number}/merge", "-X", "PUT", "-f", "merge_method=merge", "-f", f"sha={head}")["sha"]
    fetch()
    if git("rev-parse", f"{landed}^{{tree}}").stdout.strip() != result:
        raise SystemExit("Merged, but another change landed in the same moment. Watch the checks on main.")
    print(f"Merged as {landed[:7]}. It had passed every check exactly as it is on main now.")


if __name__ == "__main__":
    if sys.argv[1:] == ["join"]:
        join()
    elif len(sys.argv) == 3 and sys.argv[1] == "merge":
        merge(sys.argv[2])
    else:
        raise SystemExit(__doc__)
