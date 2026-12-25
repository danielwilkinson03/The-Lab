#!/usr/bin/env python3
"""Puts the relay online in the owner's own Cloudflare account, or updates it. GitHub runs this (relay.yml).

Needs CLOUDFLARE_API_TOKEN, CLOUDFLARE_ACCOUNT_ID and RELAY_SETUP_CODE in the environment, and `npm ci` in relay/.
Without any of them it does nothing. This repo's logs are public, so it never prints what Cloudflare answers: that
can hold the relay's address, the account's name and IDs. On a failure it prints only the step and the error number.
"""
import json
import os
import pathlib
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request

RELAY = pathlib.Path(__file__).resolve().parent.parent / "relay"
NAME = "the-lab-relay"
KV_NAME = "the-lab-relay-sign-in"
SECRETS = ["CLOUDFLARE_API_TOKEN", "CLOUDFLARE_ACCOUNT_ID", "RELAY_SETUP_CODE"]
SHORTEST_CODE = 26  # The relay refuses shorter ones (MIN_SETUP_CODE_LENGTH in relay/src/sync.ts).


def stop(message):
    raise SystemExit(f"::error::{message}")


def error_numbers(output):
    return sorted(set(re.findall(r"\[code: (\d+)\]", output)))


def wrangler(step, *args):
    """Runs Cloudflare's own tool and returns what it printed, without showing it."""
    # Only what the tool needs. The setup code isn't among it.
    env = {name: value for name, value in os.environ.items() if name != "RELAY_SETUP_CODE"}
    env |= {"WRANGLER_SEND_METRICS": "false", "WRANGLER_HIDE_BANNER": "true", "CI": "1", "NO_COLOR": "1"}
    done = subprocess.run([RELAY / "node_modules/.bin/wrangler", *args], cwd=RELAY, env=env, capture_output=True, text=True, timeout=300)
    if done.returncode != 0:
        if "workers.dev subdomain" in done.stdout + done.stderr:
            stop("This Cloudflare account has no address for its Workers yet. Open Workers & Pages in the Cloudflare dashboard once, then run this again.")
        numbers = error_numbers(done.stdout + done.stderr)
        stop(f"Failed to {step}. Cloudflare's error number: {', '.join(numbers) or 'none given'}")
    print(f"OK: {step}", flush=True)
    return done.stdout


def the_json(output):
    """The list in the output, without any notes the tool printed around it."""
    return json.loads(output[output.index("["):output.rindex("]") + 1])


def find_or_create(what, name, list_args, create_args, name_field, id_field):
    def find():
        return next((item[id_field] for item in the_json(wrangler(f"look for the {what}", *list_args)) if item[name_field] == name), None)

    found = find()
    if found is None:
        wrangler(f"create the {what}", *create_args)
        found = find()
    return found or stop(f"The {what} was created, but Cloudflare doesn't list it yet. Run this again in a minute.")


def config(database_id, kv_id):
    """The public config, plus this account's IDs. JSON is also valid JSONC."""
    text = re.sub(r"^\s*//.*$", "", (RELAY / "wrangler.jsonc").read_text(), flags=re.MULTILINE)
    settings = json.loads(text)
    settings["d1_databases"][0]["database_id"] = database_id
    settings["kv_namespaces"][0]["id"] = kv_id
    return settings


def answers(address):
    """Whether the relay is up and refuses a stranger. A new address takes a while to work."""
    for _ in range(30):
        try:
            urllib.request.urlopen(urllib.request.Request(f"{address}/sync/v1/status", headers={"User-Agent": "relay-check"}), timeout=10)
        except urllib.error.HTTPError as error:
            if error.code == 401 and b"not_connected" in error.read():
                return True
        except OSError:
            pass
        time.sleep(4)
    return False


def main():
    missing = [name for name in SECRETS if not os.environ.get(name, "").strip()]
    if missing:
        print(f"::notice::The relay was not put online. These secrets aren't set: {', '.join(missing)}")
        return
    code = os.environ["RELAY_SETUP_CODE"].strip()
    if len(code) < SHORTEST_CODE:
        stop(f"RELAY_SETUP_CODE is too short. It needs at least {SHORTEST_CODE} characters.")

    database = find_or_create("database", NAME, ["d1", "list", "--json"], ["d1", "create", NAME], "name", "uuid")
    sign_in = find_or_create("sign-in storage", KV_NAME, ["kv", "namespace", "list"], ["kv", "namespace", "create", KV_NAME], "title", "id")

    # Git ignores both files, and they are gone when this ends.
    with tempfile.NamedTemporaryFile("w", dir=RELAY, prefix="wrangler.local.", suffix=".json") as local, \
            tempfile.NamedTemporaryFile("w", dir=RELAY, prefix="wrangler.local.", suffix=".secrets.json") as secrets:
        json.dump(config(database, sign_in), local)
        local.flush()
        json.dump({"SETUP_CODE": code}, secrets)
        secrets.flush()
        # The database first: the new relay may need columns that the old one ignores.
        wrangler("prepare the database", "d1", "migrations", "apply", "DB", "--remote", "-c", local.name)
        output = wrangler("put the relay online", "deploy", "-c", local.name, "--secrets-file", secrets.name)

    address = re.search(r"https://[\w.-]+\.workers\.dev", output)
    if not address:
        stop("The relay was put online, but Cloudflare didn't say at which address.")
    if not answers(address.group()):
        stop("The relay was put online but doesn't answer yet. Run this again in a few minutes.")
    print("OK: the relay is online, and refuses anyone who isn't connected. Its address is in the Cloudflare dashboard.")


if __name__ == "__main__":
    sys.exit(main())
