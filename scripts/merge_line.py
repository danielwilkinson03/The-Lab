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
# What each workflow looks at. Keep these the same as `paths` and `paths-ignore` in .github/workflows/.
WORKFLOWS = {
    "android.yml": [":/", ":(top,exclude)relay", ":(top,exclude)docs", ":(top,exclude,glob)*.md", ":(top,exclude).github/workflows/relay.yml"],
    "relay.yml": [":/relay", ":/.github/workflows/relay.yml"],
}


def git(*args, check=True):
    return subprocess.run(["git", *args], check=check, capture_output=True, text=True)


def api(path, *args):
    return json.loads(subprocess.run(["gh", "api", f"{REPO}/{path}", *args], check=True, stdout=subprocess.PIPE, text=True).stdout)


def fetch():
    git("fetch", "origin", "+refs/heads/main:refs/remotes/origin/main", "+refs/heads/claude/*:refs/remotes/origin/claude/*")


def contains(commit, other):
    return git("merge-base", "--is-ancestor", other, commit, check=False).returncode == 0


def same(commit, other, paths):
    return git("diff", "--quiet", commit, other, "--", *paths, check=False).returncode == 0


def open_pulls():
    return sorted(api("pulls?state=open&base=main&per_page=100"), key=lambda pull: pull["number"])


def failed(commit):
    runs = api(f"actions/runs?head_sha={commit}&per_page=100")["workflow_runs"]
    return any(run["conclusion"] == "failure" for run in runs)


def unchecked(result, main, passed):
    """The workflows that haven't passed on [result], which is what main would become.

    [passed] gives the commits a workflow passed on. A workflow doesn't matter if nothing it looks at would change.
    """
    return [
        workflow for workflow, paths in WORKFLOWS.items()
        if not same(main, result, paths) and not any(same(commit, result, paths) for commit in passed(workflow))
    ]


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
    ahead = [("main", "origin/main")]
    for pull in open_pulls():
        head = pull["head"]["sha"]
        if pull["draft"] or pull["head"]["ref"] == branch or contains(head, "HEAD"):
            continue
        if failed(head):
            print(f"Leaving out PR {pull['number']}, because its checks failed.")
        else:
            ahead.append((f"PR {pull['number']}, {pull['title']}", head))
    for name, commit in ahead:
        if contains("HEAD", commit):
            print(f"Already included: {name}")
        elif git("merge", "--no-edit", "-m", f"Line up behind {name}", commit, check=False).returncode:
            raise SystemExit(f"Conflict with {name}. Fix the files below, commit, and run this again.\n"
                             + git("diff", "--name-only", "--diff-filter=U").stdout)
        else:
            print(f"Now includes: {name}")
    print("Test it, push, and mark your pull request ready, so that the next one lines up behind it.")


def merge(number):
    fetch()
    pull = api(f"pulls/{number}")
    head = pull["head"]["sha"]
    if pull["state"] != "open" or pull["draft"]:
        raise SystemExit("Only an open pull request that is marked ready can merge.")
    for other in open_pulls():
        if other["number"] != pull["number"] and contains(head, other["head"]["sha"]):
            if other["draft"]:
                raise SystemExit(f"It includes PR {other['number']}, which went back to being a draft.")
            print(f"PR {other['number']}, {other['title']}, lands with it.")
    tried = git("merge-tree", "--write-tree", "origin/main", head, check=False)
    if tried.returncode:
        raise SystemExit("It conflicts with main. Run `merge_line.py join`, push, and wait for the checks.")
    result = tried.stdout.split()[0]
    missing = unchecked(result, "origin/main", passed_on_github)
    if missing:
        raise SystemExit(f"What main would become hasn't passed {' and '.join(missing)} yet. If the checks are still "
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
