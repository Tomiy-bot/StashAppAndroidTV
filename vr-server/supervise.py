"""Run under Docker --init alongside the stock stash-s6 hwaccel entrypoint."""
import ipaddress
import os
from pathlib import Path
import shutil
import signal
import subprocess
import sys
import time
import urllib.request

ROOT = Path("/opt/stash-vr")
CACHE = Path("/run/stash-vr")
PORT = int(os.environ.get("STASH_PORT", "9999"))
STASH = f"http://127.0.0.1:{PORT}"
stopping = False


def health():
    client = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    for base in (STASH, "http://127.0.0.1:19998"):
        with client.open(base + "/healthz", timeout=3) as response:
            if response.status != 200:
                return 1
    return 0


def start_worker():
    tv = str(ipaddress.IPv4Address(os.environ["VR_TV_IP"]))
    # Only the private cache mount is used for transient files. Reclaim stale
    # fragments after an unexpected worker exit, even if FFmpeg was suspended.
    if not any(row.split()[1:3] == [str(CACHE), "tmpfs"] and "noswap" in row.split()[3].split(",")
               for row in Path("/proc/mounts").read_text().splitlines()):
        raise RuntimeError("Missing VR cache mount")
    for path in CACHE.glob("stash-eye-*"):
        if path.is_dir() and not path.is_symlink() and path.stat().st_uid == 65534:
            shutil.rmtree(path)
    env = {
        "HOME": str(CACHE), "TMPDIR": str(CACHE), "VR_CACHE_DIR": str(CACHE),
        "VR_KEY_FILE": str(ROOT / "key"), "TV_IP": tv, "STASH_URL": STASH,
        "PATH": "/usr/local/bin:/usr/bin:/bin", "LANG": "C.UTF-8",
    }
    return subprocess.Popen(
        ["/usr/bin/setpriv", "--no-new-privs", sys.executable, "-I", "-B", str(ROOT / "eye.py")],
        user=65534, group=65534, extra_groups=[os.stat("/dev/dri/renderD128").st_gid],
        env=env, cwd=CACHE, start_new_session=True, umask=0o077,
    )


def terminate(proc):
    if proc is None:
        return
    try:
        os.killpg(proc.pid, signal.SIGCONT)
        os.killpg(proc.pid, signal.SIGTERM)
        # Bash may exit before Stash has finished flushing the database.
        deadline = time.monotonic() + 6
        while time.monotonic() < deadline:
            proc.poll()
            os.killpg(proc.pid, 0)
            time.sleep(.05)
    except ProcessLookupError:
        proc.wait()
        return
    try:
        os.killpg(proc.pid, signal.SIGKILL)
    except ProcessLookupError:
        pass
    proc.wait()


def shutdown(*_):
    global stopping
    stopping = True


def main():
    signal.signal(signal.SIGTERM, shutdown)
    signal.signal(signal.SIGINT, shutdown)
    # Leave migrations, identity setup, dependencies and Stash itself to upstream.
    stash = subprocess.Popen(["/bin/bash", "/opt/entrypoint.sh"], start_new_session=True)
    worker = None
    retry = 0
    try:
        while not stopping and stash.poll() is None:
            if worker is not None and worker.poll() is not None:
                terminate(worker)
                worker = None
                retry = time.monotonic() + 5
                print("VR worker exited. Retrying in five seconds.", flush=True)
            if worker is None and time.monotonic() >= retry:
                try:
                    worker = start_worker()
                    print("VR worker started on port 19998", flush=True)
                except (OSError, KeyError, ValueError, RuntimeError) as exc:
                    print(f"VR worker unavailable ({type(exc).__name__}). Check mounts and VR_TV_IP.", flush=True)
                    retry = time.monotonic() + 15
            time.sleep(.5)
    finally:
        terminate(worker)
        terminate(stash)
    return 0 if stopping else stash.returncode


if __name__ == "__main__":
    if "--health" in sys.argv:
        try:
            sys.exit(health())
        except OSError:
            sys.exit(1)
    sys.exit(main())
