"""Release a single tested main commit, retaining the other live components."""

from contextlib import contextmanager
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import time
from urllib.error import HTTPError
from urllib.request import Request, urlopen

from smoke import check

PROJECT = "algoventure-515620"
REGION = "asia-southeast1"
SERVICE = "algoventure-portal"
RUN = f"https://run.googleapis.com/v2/projects/{PROJECT}/locations/{REGION}/services/{SERVICE}"
REGISTRY = f"{REGION}-docker.pkg.dev"
IMAGES = f"{REGISTRY}/{PROJECT}/algoventure-releases"
MODEL_IMAGE = (f"{REGISTRY}/{PROJECT}/cloud-run-source-deploy/algoventure-ai@sha256:"
               "ccc5b0b3eb8efb8e5d77f925ebf09a4c2326c8d0a36751b8b1ab20888f36a577")
BUCKET = f"{PROJECT}-deploy-lock"
LOCK = f"https://storage.googleapis.com/storage/v1/b/{BUCKET}/o/portal"
UPLOAD = f"https://storage.googleapis.com/upload/storage/v1/b/{BUCKET}/o"
BACKEND, ADMIN, AI = "AlgoVenture_Backend", "AlgoVenture_AdminUI", "Algoventure_AI"
# Tested public main snapshots used only for the first release from the legacy image.
INITIAL = {BACKEND: "fa682289ba7db143eaec262b399bd96bd2fa0589",
           ADMIN: "4a1074ec87f5aa8923d754121f0e8c57d963db2b",
           AI: "adb9d143cbf6b0929f707512629eb2808a8f6086"}
SHA_VARS = {BACKEND: "AV_BACKEND_SHA", ADMIN: "AV_ADMIN_SHA", AI: "AV_AI_SHA"}
TOKEN = os.environ.pop("RELEASE_TOKEN", "")


def cloud(url, method="GET", data=None):
    headers = {"Authorization": f"Bearer {TOKEN}"}
    if isinstance(data, dict):
        data = json.dumps(data).encode()
        headers["Content-Type"] = "application/json"
    elif data is not None:
        headers["Content-Type"] = "application/octet-stream"
    req = Request(url, data=data, method=method, headers=headers)
    try:
        with urlopen(req, timeout=45) as response:
            return json.loads(response.read() or b"{}")
    except HTTPError as error:
        if error.code not in (404, 409, 412):
            # Avoid logging service configuration, response bodies or credentials.
            print(f"Google Cloud {method} {req.host} failed: HTTP {error.code}")
        raise


def unlock(generation):
    cloud(f"{LOCK}?ifGenerationMatch={generation}", "DELETE")


@contextmanager
def release_lock():
    # GitHub concurrency groups cannot exclude jobs from another repository.
    deadline = time.monotonic() + 24 * 60
    while True:
        try:
            lock = cloud(f"{UPLOAD}?uploadType=media&name=portal&ifGenerationMatch=0",
                         "POST", os.environ["GITHUB_RUN_ID"].encode())
            break
        except HTTPError as error:
            if error.code != 412:
                raise
        try:
            old = cloud(LOCK)
            created = datetime.fromisoformat(old["timeCreated"].replace("Z", "+00:00"))
            # The entire Actions job is terminated after 40 minutes.
            if (datetime.now(timezone.utc) - created).total_seconds() > 42 * 60:
                unlock(old["generation"])
                continue
        except HTTPError as error:
            if error.code not in (404, 412):
                raise
        if time.monotonic() >= deadline:
            raise TimeoutError("Another release is still active. Retry this run.")
        print("Waiting for the other repository to finish its release.")
        time.sleep(15)
    try:
        yield
    finally:
        unlock(lock["generation"])


def git_url(repo):
    return f"https://github.com/nhatminh1008/{repo}.git"


def is_current(repo, sha):
    head = subprocess.check_output(["git", "ls-remote", "--exit-code", git_url(repo),
                                    "refs/heads/main"], text=True).split()[0]
    if head != sha:
        print(f"Skipping superseded commit {sha}. Current main is {head}.")
        return False
    return True


def checkout(repo, sha):
    if not re.fullmatch("[0-9a-f]{40}", sha):
        raise ValueError(f"Invalid commit for {repo}")
    subprocess.run(["git", "init", "-q", repo], check=True)
    subprocess.run(["git", "fetch", "--quiet", "--depth=1", git_url(repo), sha],
                   check=True, cwd=repo)
    subprocess.run(["git", "checkout", "-q", "--detach", sha], check=True, cwd=repo)


def build(repo, versions, tag):
    if repo == AI:
        checkout(AI, versions[AI])
        context, name = AI, "adaptive-ai"
        options = ["--build-arg", f"MODEL_IMAGE={MODEL_IMAGE}"]
    else:
        for project in (BACKEND, ADMIN):
            checkout(project, versions[project])
        ui = Path(ADMIN, "algoventure-admin").resolve()
        subprocess.run(["docker", "run", "--rm", "-v", f"{ui}:/ui", "-w", "/ui",
                        "node:24-bookworm-slim", "sh", "-ec", "npm ci && npm run build"],
                       check=True)
        shutil.copytree(ui / "dist", Path(BACKEND, "src/main/resources/static"),
                        dirs_exist_ok=True)
        context, name, options = BACKEND, "portal", []
    image = f"{IMAGES}/{name}:{tag}"
    with tempfile.TemporaryDirectory() as config:
        env = dict(os.environ, DOCKER_CONFIG=config)
        subprocess.run(["docker", "login", "-u", "oauth2accesstoken", "--password-stdin",
                        REGISTRY], input=TOKEN, text=True, env=env, check=True)
        subprocess.run(["docker", "build", *options, "-t", image, context], env=env, check=True)
        subprocess.run(["docker", "push", image], env=env, check=True)
        digest = subprocess.check_output(
            ["docker", "image", "inspect", "--format", "{{index .RepoDigests 0}}", image],
            text=True, env=env).strip()
    if not re.fullmatch(re.escape(f"{IMAGES}/{name}@sha256:") + "[0-9a-f]{64}", digest):
        raise RuntimeError("Could not pin the published image")
    return name, digest


def serving(service):
    active = [s for s in service["trafficStatuses"] if s.get("percent", 0) > 0]
    if len(active) != 1 or active[0]["percent"] != 100:
        raise RuntimeError("Manual traffic split detected. Review it before deploying.")
    return active[0]["revision"]


def template(service, live, versions, tag, name, digest):
    # Start with the serving containers. The latest template may be a failed candidate.
    result = dict(service["template"])
    for field in ("client", "clientVersion", "sandboxes"):
        result.pop(field, None)
    result.update(revision=f"{SERVICE}-{tag}", healthCheckDisabled=False)
    result["containers"] = live["containers"]
    for container in result["containers"]:
        container.pop("buildInfo", None)
        if container["name"] == name:
            container["image"] = digest
        if container["name"] == "portal":
            container["dependsOn"] = ["adaptive-ai", "cloud-sql-auth"]
            env = [item for item in container["env"] if item["name"] not in SHA_VARS.values()]
            container["env"] = env + [{"name": key, "value": versions[repo]}
                                      for repo, key in SHA_VARS.items()]
    if not any(c["name"] == name for c in result["containers"]):
        raise RuntimeError(f"Missing {name} container")
    return result


def patch(service, **fields):
    # ETag prevents overwriting a concurrent manual change in Cloud Run.
    cloud(f"{RUN}?updateMask={','.join(fields)}", "PATCH", {"etag": service["etag"], **fields})
    for _ in range(100):
        time.sleep(4)
        updated = cloud(RUN)
        if updated["generation"] == service["generation"] or updated.get("reconciling"):
            continue
        if updated["terminalCondition"]["state"] != "CONDITION_SUCCEEDED":
            raise RuntimeError("Cloud Run rollout failed. Inspect the revision logs.")
        return updated
    raise TimeoutError("Cloud Run did not settle")


def route(revision, percent=100, **extra):
    return {"type": "TRAFFIC_TARGET_ALLOCATION_TYPE_REVISION", "revision": revision,
            "percent": percent, **extra}


def release(repo, sha):
    if not is_current(repo, sha):
        return
    service = cloud(RUN)
    previous = serving(service)
    live = cloud(f"{RUN}/revisions/{previous}")
    portal = next(c for c in live["containers"] if c["name"] == "portal")
    existing = {e["name"]: e.get("value") for e in portal["env"]}
    versions = {key: existing.get(var, INITIAL[key]) for key, var in SHA_VARS.items()}
    versions[repo] = sha
    tag = f"ci-{sha[:8]}-{os.environ['GITHUB_RUN_ID']}-{os.environ['GITHUB_RUN_ATTEMPT']}"
    print(f"Serving {previous}. Building {versions}.")
    name, image = build(repo, versions, tag)
    if not is_current(repo, sha):
        return
    candidate = template(service, live, versions, tag, name, image)
    revision = candidate["revision"]
    tags = [r for r in service["traffic"] if r.get("tag") and not r.get("percent")]
    before = [route(previous), *tags]
    try:
        print(f"Probing {revision} before promoting it.")
        staged = patch(service, template=candidate, traffic=[*before, route(revision, 0, tag=tag)])
        if serving(staged) != previous:
            raise RuntimeError("Unexpected traffic change")
        target = next(t for t in staged["trafficStatuses"] if t.get("tag") == tag
                      and t["revision"] == revision)
        check(target["uri"])
        if not is_current(repo, sha):
            patch(staged, traffic=before)
            return
        promoted = patch(staged, traffic=[route(revision), *tags])
        if serving(promoted) != revision:
            raise RuntimeError("Traffic did not move to the tested revision")
        check(promoted["uri"])
    except Exception:
        current = cloud(RUN)
        if serving(current) == revision or (serving(current) == previous and
                any(t.get("tag") == tag for t in current.get("traffic", []))):
            print(f"Restoring traffic to {previous}.")
            patch(current, traffic=before)
        raise
    print(f"Production healthy: {revision} (previous: {previous})")
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
        print(f"### Cloud Run · {revision}\n\nPrevious revision \x60{previous}\x60\n", file=summary)
        for key, commit in versions.items():
            print(f"- {key} \x60{commit}\x60", file=summary)


if __name__ == "__main__":
    repo = os.environ["GITHUB_REPOSITORY"].split("/")[-1]
    if repo not in INITIAL or os.environ["GITHUB_REF"] != "refs/heads/main" or not TOKEN:
        raise RuntimeError("Expected an authenticated main release")
    with release_lock():
        release(repo, os.environ["GITHUB_SHA"])
