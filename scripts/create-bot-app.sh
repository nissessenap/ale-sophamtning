#!/usr/bin/env bash
# Create the repo's bot GitHub App (used by release-please.yml and holidays.yml) from a manifest, then store
# its private key as secret BOT_APP_PRIVATE_KEY and its client ID as variable BOT_APP_CLIENT_ID in the 'bot'
# environment. The key goes straight from GitHub's response into `gh secret set`: never printed or on disk.
# Needs `gh` logged in as a repo admin, python3 and a browser logged in to GitHub as the repo owner.
#
#   scripts/create-bot-app.sh [owner/repo]
set -euo pipefail

REPO="${1:-NissesSenap/ale-sophamtning}"
api() { gh api -H "Accept: application/vnd.github+json" -H "X-GitHub-Api-Version: 2022-11-28" "$@"; }

echo "==> Environment 'bot' (branch main only, no approval)"
api -X PUT "repos/$REPO/environments/bot" --input - >/dev/null <<'EOF'
{"wait_timer": 0, "reviewers": [],
 "deployment_branch_policy": {"protected_branches": false, "custom_branch_policies": true}}
EOF
if ! api "repos/$REPO/environments/bot/deployment-branch-policies" \
     --jq '.branch_policies[] | select(.name == "main" and .type == "branch") | .id' | grep -q .; then
  api -X POST "repos/$REPO/environments/bot/deployment-branch-policies" -f name=main -f type=branch >/dev/null
fi

echo "==> Creating the app from a manifest (in your browser)"
exec python3 -I - "$REPO" <<'PY'
import html, json, re, secrets, subprocess, sys, urllib.parse, urllib.request
from http.server import BaseHTTPRequestHandler, HTTPServer

repo = sys.argv[1]
state = secrets.token_urlsafe(24)
result = {}


def open_url(url):
    print(f"Opening {url}\n(if no browser opens, open it yourself)", flush=True)
    try:
        subprocess.Popen(["xdg-open", url], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except OSError:
        pass


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):  # the query string holds the one-time code
        pass

    def reply(self, status, text):
        self.send_response(status)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.end_headers()
        self.wfile.write(text.encode())

    def do_GET(self):
        url = urllib.parse.urlsplit(self.path)
        if url.path == "/":
            return self.reply(200, page)
        if url.path != "/callback":
            return self.reply(404, "Not found")
        query = urllib.parse.parse_qs(url.query)
        code = query.get("code", [""])[0]
        if not secrets.compare_digest(query.get("state", [""])[0].encode(), state.encode()):
            return self.reply(400, "Bad state")
        if not re.fullmatch(r"[0-9A-Za-z_-]+", code):
            return self.reply(400, "Bad code")
        try:
            req = urllib.request.Request(
                f"https://api.github.com/app-manifests/{code}/conversions", data=b"", method="POST",
                headers={"Accept": "application/vnd.github+json", "X-GitHub-Api-Version": "2022-11-28"})
            with urllib.request.urlopen(req, timeout=30) as resp:
                result["app"] = json.load(resp)
        except Exception as e:
            result["error"] = str(e)
            return self.reply(500, "Conversion failed, see the terminal")
        self.reply(200, "App created. You can close this tab and go back to the terminal.")


server = HTTPServer(("127.0.0.1", 0), Handler)
port = server.server_address[1]
manifest = {
    "name": f"{repo.split('/')[1]}-bot-{secrets.token_hex(2)}",  # app names are global
    "url": f"https://github.com/{repo}",
    "hook_attributes": {"url": f"https://github.com/{repo}", "active": False},
    "redirect_url": f"http://127.0.0.1:{port}/callback",
    "public": False,
    "default_permissions": {"contents": "write", "pull_requests": "write"},
    "default_events": [],
}
page = f"""<!doctype html><title>Create bot app</title>
<form method="post" action="https://github.com/settings/apps/new?state={state}">
<input type="hidden" name="manifest" value="{html.escape(json.dumps(manifest))}">
<button>Create GitHub App {html.escape(manifest["name"])}</button></form>
<script>document.forms[0].submit()</script>
"""
open_url(f"http://127.0.0.1:{port}/")
while not result:
    server.handle_request()
server.server_close()
if "error" in result:
    sys.exit(f"Manifest conversion failed: {result['error']}")

app = result["app"]
subprocess.run(["gh", "secret", "set", "BOT_APP_PRIVATE_KEY", "--env", "bot", "-R", repo],
               input=app["pem"].encode(), check=True)
subprocess.run(["gh", "variable", "set", "BOT_APP_CLIENT_ID", "--env", "bot", "-R", repo,
                "--body", app["client_id"]], check=True)
print(f"\nCreated app {app['slug']} (id {app['id']}); key and client ID stored in environment 'bot'.")
print(f"Now install it on {repo} ONLY: 'Only select repositories' -> {repo.split('/')[1]}.")
open_url(f"https://github.com/apps/{app['slug']}/installations/new")
print("Nothing to back up: if the key is ever lost, generate a new one in the app's settings and "
      "pipe it into `gh secret set BOT_APP_PRIVATE_KEY --env bot`.")
PY
