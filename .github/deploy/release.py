"""Switch a Compose release and restore the running image and configuration on failure."""
import hashlib
import json
import os
import re
from pathlib import Path
import shutil
import signal
import subprocess
import sys
import tempfile
import time
from urllib.request import urlopen

COMPOSE = "docker-compose.prod.yml"
FILES = (COMPOSE, "tag-suggestions/worker.py", "tag-suggestions/image_worker.py", ".github/deploy/release.py")
READER = "/etc/camnect/readers/camnect-v1.3.1.zip"
CHECKSUM = "a988b4c1209582541db1df0bcc18c2c5fcf334440aa00dc21a9b83e02762f4b9"


def run(*cmd, env=None, output=False):
    return subprocess.run(cmd, env=env, check=True, text=True,
                          stdout=subprocess.PIPE if output else None, timeout=600).stdout


def compose(env, *args, output=False):
    cli = ["docker-compose"] if shutil.which("docker-compose") else ["docker", "compose"]
    return run(*cli, "-f", COMPOSE, *args, env=env, output=output)


def digest(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def install(source, target):
    target.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=target.parent, delete=False) as temporary:
        temp = Path(temporary.name)
    try:
        shutil.copy2(source, temp)
        temp.replace(target)
    finally:
        temp.unlink(missing_ok=True)


def wait_for(check, attempts):
    for attempt in range(attempts):
        try:
            check()
            return
        except (OSError, subprocess.CalledProcessError):
            if attempt + 1 == attempts:
                raise
            time.sleep(2)


OCR_TRANSPORT_CHECK = """from urllib.request import Request, urlopen
from urllib.error import HTTPError
try:
    urlopen(Request('http://127.0.0.1:8081/suggest', data=b'{}'), timeout=5)
except HTTPError as error:
    if error.code != 400:
        raise
else:
    raise RuntimeError('unexpected transport response')
"""


def ready(env, address):
    for name in ("tag-reader", "tag-image-reader"):
        if name == "tag-image-reader" and not env.get("COMPOSE_PROFILES"):
            continue
        container = compose(env, "ps", "-q", name, output=True).strip()
        if not container:
            raise RuntimeError("Missing worker: " + name)
        wait_for(lambda: run("docker", "exec", container, "python", "-Ic",
                             "from urllib.request import urlopen; "
                             "urlopen('http://127.0.0.1:8081/ready', timeout=3).close()"), 25)
        if name == "tag-image-reader" and env.get("CAMNECT_OCR_WORKER_SHA"):
            run("docker", "exec", container, "python", "-Ic", OCR_TRANSPORT_CHECK)
    wait_for(lambda: urlopen(address, timeout=3).close(), 60)


def configure_ocr(env, previous, container, stage):
    mode = env.get("CAMNECT_OCR_MODE") or "preserve"
    if mode not in ("enabled", "disabled", "preserve"):
        raise ValueError("CAMNECT_OCR_MODE must be enabled, disabled or preserve")
    enabled = bool(container) if mode == "preserve" else mode == "enabled"
    env["COMPOSE_PROFILES"] = "image-suggestions" if enabled else ""
    if not enabled:
        print("OCR disabled")
        return
    expected = env.get("CAMNECT_OCR_IMAGE_ID") or previous.get("CAMNECT_OCR_PIN")
    if not expected and container:
        expected = run("docker", "inspect", "--format", "{{.Image}}", container, output=True).strip()
    if not expected or not re.fullmatch(r"sha256:[a-f0-9]{64}", expected):
        raise ValueError("Enabling OCR requires a provisioned image and its full SHA-256 ID")
    found = run("docker", "image", "inspect", "--format", "{{.Id}}", expected, output=True).strip()
    if found != expected:
        raise RuntimeError("Private OCR image does not match the expected ID")
    env["CAMNECT_OCR_PIN"] = expected
    env["CAMNECT_OCR_IMAGE"] = "camnect-local-ocr:" + expected.split(":")[1]
    run("docker", "image", "tag", expected, env["CAMNECT_OCR_IMAGE"])
    env["CAMNECT_OCR_WORKER_SHA"] = digest(stage / "tag-suggestions/image_worker.py")
    print("OCR enabled", expected, "worker", env["CAMNECT_OCR_WORKER_SHA"])


def app_memory_limit(peak, host_total, ocr_enabled, configured_mib, previous_limit=0):
    mib = 1024 * 1024
    # Leave the worker limits and 384 MiB for the kernel, Docker and host services.
    available = host_total - (192 + (384 if ocr_enabled else 0) + 384) * mib
    if configured_mib:
        limit = int(configured_mib) * mib
    elif previous_limit:
        limit = previous_limit
    elif peak:
        limit = ((peak * 5 // 4 + mib - 1) // mib) * mib
    else:
        raise ValueError("Set CAMNECT_APP_MEMORY_MIB after measuring the app under load")
    minimum = max(1, previous_limit, peak)
    if not minimum <= limit <= available:
        raise ValueError(f"App memory limit {limit} bytes is outside the allowed range "
                         f"({minimum} to {available} bytes)")
    return str(limit)


def configure_memory(env, previous, app):
    running = app and app["State"]["Running"]
    result = run("docker", "exec", "camnect-server", "sh", "-c",
                 "cat /sys/fs/cgroup/memory.peak 2>/dev/null || "
                 "cat /sys/fs/cgroup/memory/memory.max_usage_in_bytes 2>/dev/null || true", output=True).strip() if running else ""
    peak = int(result) if result.isdigit() else 0
    meminfo = Path("/proc/meminfo").read_text().splitlines()
    total = int(next(line.split()[1] for line in meminfo if line.startswith("MemTotal:"))) * 1024
    manual = env.get("CAMNECT_APP_MEMORY_MIB")
    container_limit = app["HostConfig"]["Memory"] if app else None
    previous_limit = max(container_limit or 0, int(previous.get("CAMNECT_APP_MEMORY_BYTES") or 0))
    # An uncapped JVM sizes its heap against the host. Its peak is not a floor for a tested capped JVM.
    first_explicit_limit = manual and container_limit == 0 and previous_limit == 0
    required_peak = 0 if first_explicit_limit else peak
    env["CAMNECT_APP_MEMORY_BYTES"] = app_memory_limit(required_peak, total, bool(env["COMPOSE_PROFILES"]),
                                                       manual, previous_limit)
    print("App memory in bytes: observed peak", peak, "limit", env["CAMNECT_APP_MEMORY_BYTES"])


def verify_mount_access(env):
    compose(env, "run", "--rm", "--no-deps", "--entrypoint", "sh", "app", "-ec",
            'test "$(id -u)" = 10001 && test -r /var/app/secrets/firebase-admin.json '
            '&& test -f /var/app/secrets/firebase-admin.json && test -d /var/app/exports/gifticon '
            '&& test -w /var/app/exports/gifticon && test -x /var/app/exports/gifticon')


def release(stage):
    if not Path(".env.prod").is_file() or digest(READER) != CHECKSUM:
        raise RuntimeError("Production environment or private reader package failed preflight")
    for name in FILES:
        if not (stage / name).is_file():
            raise RuntimeError("Incomplete release: " + name)
    env = os.environ.copy()
    old_id = run("docker", "ps", "-aq", "--filter", "name=^/camnect-server$", output=True).strip()
    app = json.loads(run("docker", "inspect", old_id, output=True))[0] if old_id else None
    running = bool(app and app["State"]["Running"])
    previous = dict(env)
    last_file = Path(".camnect-release.json")
    saved = json.loads(last_file.read_text()) if last_file.exists() else {}
    if saved:
        previous.update({key: value for key, value in saved.items() if key in RELEASE_SETTINGS})
    elif Path("tag-suggestions/worker.py").is_file():
        previous["CAMNECT_TAG_WORKER_SHA"] = digest("tag-suggestions/worker.py")
    if app:
        if not Path(COMPOSE).exists():
            raise RuntimeError("Cannot restore the existing container without its Compose file")
        previous["CAMNECT_SERVER_IMAGE"] = "camnect-release-rollback:" + app["Image"].split(":")[-1]
        run("docker", "image", "tag", app["Image"], previous["CAMNECT_SERVER_IMAGE"])
    previous_image = compose(previous, "--profile", "image-suggestions", "ps", "-q",
                             "tag-image-reader", output=True).strip() if Path(COMPOSE).exists() else ""
    if last_file.exists() and previous.get("COMPOSE_PROFILES") and not previous_image:
        raise RuntimeError("Previously enabled OCR worker is missing")
    previous["COMPOSE_PROFILES"] = "image-suggestions" if previous_image else ""
    configure_ocr(env, previous, previous_image, stage)
    configure_memory(env, previous, app)
    env["CAMNECT_TAG_WORKER_SHA"] = digest(stage / "tag-suggestions/worker.py")
    base = "http://127.0.0.1:"
    health = base + "8082/actuator/health/readiness"
    old_health = health if app and app["NetworkSettings"]["Ports"].get("8082/tcp") else base + "8080/api/activity?size=1"
    snapshot = Path(tempfile.mkdtemp(prefix=".release-backup-", dir="."))
    for name in FILES:
        if Path(name).is_file():
            install(Path(name), snapshot / name)
    switched = False
    try:
        for name in FILES:
            install(stage / name, Path(name))
        run("python3", str(stage / ".github/deploy/check-phone-deployment.py"),
            "--compose", COMPOSE, "--check-network", env=env)
        compose(env, "pull", "app", "tag-reader")
        verify_mount_access(env)
        switched = True
        compose(env, "up", "-d", "--remove-orphans")
        if not env["COMPOSE_PROFILES"] and previous_image:
            compose(env, "--profile", "image-suggestions", "stop", "tag-image-reader")
        ready(env, health)
        manifest = snapshot / "new-release.json"
        settings = {key: env[key] for key in env if key in RELEASE_SETTINGS}
        settings["app_digest"] = env["CAMNECT_SERVER_IMAGE"]
        if app:
            settings["rollback_tag"] = previous["CAMNECT_SERVER_IMAGE"]
        manifest.write_text(json.dumps(settings))
        install(manifest, last_file)
    except BaseException:
        print("Release failed. Restoring configuration from " + str(snapshot), file=sys.stderr)
        if switched and not app:
            compose(env, "stop", "app", "tag-reader")
            if env["COMPOSE_PROFILES"] and not previous_image:
                compose(env, "--profile", "image-suggestions", "stop", "tag-image-reader")
        for name in FILES:
            if (snapshot / name).exists():
                install(snapshot / name, Path(name))
            else:
                Path(name).unlink(missing_ok=True)
        if switched and app:
            compose(previous, "up", "-d", "--remove-orphans")
            if not previous_image and env["COMPOSE_PROFILES"]:
                compose(env, "--profile", "image-suggestions", "stop", "tag-image-reader")
            if running:
                ready(previous, old_health)
            else:
                compose(previous, "stop", "app")
        raise
    else:
        shutil.rmtree(snapshot)
        old_tag = saved.get("rollback_tag", "")
        if (re.fullmatch(r"camnect-release-rollback:[a-f0-9]{64}", old_tag)
                and old_tag != settings.get("rollback_tag")):
            try:
                run("docker", "image", "rm", old_tag)
            except (OSError, subprocess.SubprocessError):
                print("Previous rollback tag could not be retired", file=sys.stderr)
        # Remove only the known uploaded files from a successful SHA-specific staging directory.
        if stage.parent == Path("incoming") and re.fullmatch(r"[a-f0-9]{40}", stage.name):
            for name in (*FILES, ".github/deploy/check-phone-deployment.py"):
                (stage / name).unlink(missing_ok=True)
            for name in (".github/deploy", ".github", "tag-suggestions", "."):
                try:
                    (stage / name).rmdir()
                except OSError:
                    pass


RELEASE_SETTINGS = {"CAMNECT_APP_MEMORY_BYTES", "CAMNECT_TAG_WORKER_SHA", "COMPOSE_PROFILES", "CAMNECT_OCR_PIN",
                    "CAMNECT_OCR_IMAGE", "CAMNECT_OCR_WORKER_SHA"}


def restart_current():
    saved = json.loads(Path(".camnect-release.json").read_text())
    image = saved["app_digest"]
    if not re.fullmatch(r"[^\s@\\]+@sha256:[a-f0-9]{64}", image):
        raise ValueError("Current release has no immutable app image")
    env = dict(os.environ)
    env.update({key: value for key, value in saved.items() if key in RELEASE_SETTINGS})
    env["CAMNECT_SERVER_IMAGE"] = image
    compose(env, "up", "-d", "--remove-orphans")
    ready(env, "http://127.0.0.1:8082/actuator/health/readiness")


class ReleaseInterrupted(Exception):
    pass


def interrupt(signum, frame):
    raise ReleaseInterrupted("Release interrupted")


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, interrupt)
    signal.signal(signal.SIGHUP, interrupt)
    if sys.argv[1:] == ["--restart-current"]:
        restart_current()
    else:
        release(Path(sys.argv[1]))
