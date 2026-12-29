"""One paired TV, one hardware encoder. Serve only Stash scene IDs."""
import hmac
import json
import math
import os
import re
import signal
import subprocess
import tempfile
import threading
import time
import urllib.request
from fractions import Fraction
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

BASE = os.environ.get("STASH_URL", "").rstrip("/")
CACHE = Path(os.environ.get("VR_CACHE_DIR", "/tmp"))
ROUTE = re.compile(r"/eye/([0-9]{1,12})/(left|right)/(h264|hevc|av1)/(index\.m3u8|cache\.json|init\.mp4|[0-9]{1,7}\.m4s)")
# The TV requests segments ahead of its playhead. Allow for that lead on rewind.
EXTRA_SECONDS = 300
PLAYER_LEAD_SECONDS = 120
LOCK = threading.Lock()
current = None


def ram_cache(mounts, directory=CACHE):
    for line in mounts.splitlines():
        _, target, fs, options, *_ = line.split()
        if target == str(directory):
            return fs == "tmpfs" and "noswap" in options.split(",")
    return False


def geometry(width, height, side):
    # Scale the SBS frame to fit 3840x2160, but only process the chosen half.
    scale = min(1, 3840 / width, 2160 / height)
    w, h = 2 * round(width * scale / 4), 2 * round(height * scale / 2)
    x = "0" if side == "left" else "iw/2"
    return f"vpp_qsv=cw=iw/2:ch=ih:cx={x}:cy=0:w={w}:h={h}:format=nv12,setsar=1"


class Stream:
    def __init__(self, key):
        self.key = key
        scene, side, self.codec = key
        self.source = f"{BASE}/scene/{scene}/stream"
        # Probe what Stash actually serves, including any generated replacement.
        data = json.loads(subprocess.check_output([
            "ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries",
            "stream=width,height,avg_frame_rate:format=duration", "-of", "json", self.source,
        ], stderr=subprocess.DEVNULL, timeout=9))
        video = data["streams"][0]
        self.filter = geometry(video["width"], video["height"], side)
        rate = Fraction(video["avg_frame_rate"]).limit_denominator(1001)
        self.duration = float(data["format"]["duration"])
        if not (1 <= rate <= 61 and 0 < self.duration <= 86400):
            raise ValueError()
        self.rate = str(rate)
        self.gop = round(rate * 2)
        self.step = self.gop / float(rate)
        self.ahead = 8 + math.ceil(EXTRA_SECONDS / self.step)
        self.behind = 3 + math.ceil((EXTRA_SECONDS + PLAYER_LEAD_SECONDS) / self.step)
        self.count = math.ceil(self.duration / self.step - 0.00001)
        self.last = time.monotonic()
        self.temp = tempfile.TemporaryDirectory(dir=CACHE, prefix="stash-eye-")
        self.root = Path(self.temp.name)
        self.proc = None
        self.paused = False
        self.start = self.wanted = 0

    def playlist(self):
        lines = ["#EXTM3U", "#EXT-X-VERSION:7", "#EXT-X-PLAYLIST-TYPE:VOD",
                 f"#EXT-X-TARGETDURATION:{math.ceil(self.step)}", "#EXT-X-MEDIA-SEQUENCE:0",
                 '#EXT-X-MAP:URI="init.mp4"']
        for i in range(self.count):
            length = min(self.step, self.duration - i * self.step)
            lines.extend([f"#EXTINF:{length:.6f},", f"{i}.m4s"])
        return ("\n".join(lines) + "\n#EXT-X-ENDLIST\n").encode()

    def stop(self):
        if self.proc is not None:
            self.proc.kill()
            self.proc.wait()
            self.proc = None
        self.temp.cleanup()

    def launch(self, index):
        self.stop()
        self.temp = tempfile.TemporaryDirectory(dir=CACHE, prefix="stash-eye-")
        self.root = Path(self.temp.name)
        self.start = index
        self.paused = False
        args = [
            "ffmpeg", "-nostdin", "-loglevel", "error", "-init_hw_device",
            "vaapi=va:/dev/dri/renderD128", "-init_hw_device", "qsv=hw@va",
            "-filter_hw_device", "hw", "-hwaccel", "qsv", "-hwaccel_output_format", "qsv",
            "-ss", str(index * self.step), "-i", self.source, "-map", "0:v:0", "-map", "0:a:0?",
            "-vf", self.filter, "-r", self.rate, "-fps_mode", "cfr", "-c:v", self.codec + "_qsv",
            "-b:v", "12M", "-maxrate", "16M", "-bufsize", "24M", "-bf", "0",
            "-g", str(self.gop), "-force_key_frames", f"expr:gte(n,n_forced*{self.gop})",
        ]
        if self.codec == "h264":
            args.extend(["-forced_idr", "1"])
        if self.codec == "hevc":
            args.extend(["-tag:v", "hvc1"])
        args.extend(["-c:a", "aac", "-ac", "2", "-f", "hls", "-hls_segment_type", "fmp4",
                     "-hls_flags", "temp_file", "-hls_time", str(self.step * .95),
                     "-start_number", str(index), "-hls_segment_filename", "%d.m4s", "local.m3u8"])
        self.proc = subprocess.Popen(args, cwd=self.root, stderr=subprocess.DEVNULL)

    def cache_range(self):
        # FFmpeg atomically renames completed fragments. Never count .tmp or
        # report a gap as seekable, even while a cold seek changes the window.
        ready = {int(p.stem) for p in self.root.glob("*.m4s") if p.stem.isdecimal()}
        if self.wanted not in ready:
            return None
        first = last = self.wanted
        while first - 1 in ready:
            first -= 1
        while last + 1 in ready:
            last += 1
        return {"startMs": round(first * self.step * 1000),
                "endMs": round(min(self.duration, (last + 1) * self.step) * 1000)}

    def throttle(self):
        if self.proc is None or self.proc.poll() is not None:
            return
        ahead = time.monotonic() - self.last > 75 or (self.root / f"{self.wanted + self.ahead}.m4s").exists()
        if ahead != self.paused:
            self.proc.send_signal(signal.SIGSTOP if ahead else signal.SIGCONT)
            self.paused = ahead

    def fetch(self, name):
        self.last = time.monotonic()
        if name == "index.m3u8":
            return "application/vnd.apple.mpegurl", self.playlist()
        init = name == "init.mp4"
        index = self.wanted if init else int(name.split(".")[0])
        if index >= self.count:
            raise ValueError()
        previous = self.wanted
        self.wanted = index
        if not (self.root / name).exists() and (
            self.proc is None or index < self.start or index < previous or index > previous + 3
        ):
            self.launch(index)
        self.throttle()
        path = self.root / name
        while not path.exists() or (init and not (self.root / f"{self.start}.m4s").exists()):
            if self.proc.poll() is not None or time.monotonic() - self.last > 14:
                raise TimeoutError()
            time.sleep(.04)
        for part in self.root.glob("*.m4s"):
            if int(part.stem) < index - self.behind:
                part.unlink()
        self.last = time.monotonic()
        return "video/mp4", path.read_bytes()


def maintain():
    global current
    while True:
        time.sleep(.3)
        with LOCK:
            if current:
                if time.monotonic() - current.last > 75 + EXTRA_SECONDS:
                    current.stop()
                    current = None
                else:
                    current.throttle()


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        global current
        if self.client_address[0] == "127.0.0.1":
            if self.path == "/healthz":
                self.reply("text/plain", b"ok")
            else:
                self.send_error(403)
            return
        match = ROUTE.fullmatch(self.path)
        if not match or not hmac.compare_digest(self.headers.get("X-VR-Key", ""), KEY):
            self.send_error(403)
            return
        key = match.groups()[:3]
        if match[4] == "cache.json":
            # Never start, replace or keep an encoder alive for UI polling.
            if not LOCK.acquire(timeout=.15):
                self.send_error(503)
                return
            try:
                window = current.cache_range() if current and current.key == key else None
            finally:
                LOCK.release()
            self.reply("application/json", json.dumps(window).encode())
            return
        with LOCK:
            try:
                if current is None or current.key != key:
                    if current:
                        current.stop()
                    current = None
                    current = Stream(key)
                mime, data = current.fetch(match[4])
            except (OSError, ValueError, KeyError, IndexError, subprocess.SubprocessError, ArithmeticError):
                if current:
                    current.stop()
                    current = None
                self.send_error(503)
                return
        self.reply(mime, data)

    def reply(self, mime, data):
        self.send_response(200)
        self.send_header("Content-Type", mime)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


class Server(ThreadingHTTPServer):
    def verify_request(self, request, address):
        request.settimeout(20)
        return address[0] in ("127.0.0.1", os.environ["TV_IP"])

    def handle_error(self, *args):
        pass


if __name__ == "__main__":
    if not ram_cache(Path("/proc/mounts").read_text()):
        raise SystemExit(f"VR cache requires a noswap tmpfs at {CACHE}")
    KEY = Path(os.environ.get("VR_KEY_FILE", "/app/key")).read_text().strip()
    if not BASE or not os.environ["TV_IP"] or len(KEY) < 32:
        raise SystemExit("Missing pairing configuration")
    threading.Thread(target=maintain, daemon=True).start()
    Server(("0.0.0.0", 19998), Handler).serve_forever()
