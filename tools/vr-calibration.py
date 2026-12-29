"""Generate short, silent local test clips. Requires Pillow and ffmpeg with x264/x265."""
from pathlib import Path
from tempfile import TemporaryDirectory
import subprocess
import sys
from PIL import Image, ImageDraw, ImageFont

out = Path(sys.argv[1]).resolve()
if out.is_relative_to(Path(__file__).resolve().parents[1]):
    sys.exit("Choose an output directory outside this repository")
out.mkdir(parents=True, exist_ok=True)


def eye(name, degrees):
    w, h = degrees * 6, 1080
    im = Image.new("RGB", (w, h), "#083660" if name == "L" else "#602408")
    draw = ImageDraw.Draw(im)
    font = ImageFont.truetype("DejaVuSans.ttf", 33)
    for x in range(0, w, 90):
        draw.line((x, 0, x, h), "#93b7b9", 2)
    for y in range(0, h, 90):
        draw.line((0, y, w, y), "#93b7b9", 2)
    for x in range(90, w, 180):
        for y in range(90, h, 180):
            draw.ellipse((x-70, y-70, x+70, y+70), outline="white", width=3)
            draw.text((x, y), f"{name} {(x-w//2)//6:+d}", "yellow", font, anchor="mm")
    for y, label in [(33, "UP"), (1047, "DOWN"), (540, f"< LEFT    {name}    RIGHT >")]:
        draw.text((w//2, y), label, "white", font, anchor="mm")
    return im


with TemporaryDirectory() as tmp:
    for label, deg, packing in [
        ("VR180_SBS", 180, "SBS"), ("VR180_mono", 180, "mono"),
        ("VR360", 360, "mono"), ("VR360_TB", 360, "TB"),
        ("VR360_SBS", 360, "SBS"), ("flat", 180, "mono"),
    ]:
        left = eye("L", deg)
        w, h = left.size
        im = Image.new("RGB", (w * (1 + (packing == "SBS")), h * (1 + (packing == "TB"))))
        im.paste(left)
        if packing != "mono":
            im.paste(eye("R", deg), (w, 0) if packing == "SBS" else (0, h))
        if label == "flat":
            im = im.resize((1920, 1080))
        path = Path(tmp) / "grid.png"
        im.save(path)
        codec = ["-c:v", "libx264"] if packing != "TB" else [
            "-c:v", "libx265", "-x265-params", "pools=4:log-level=error",
            "-b:v", "35M", "-maxrate", "35M", "-bufsize", "35M",
        ]
        subprocess.run(["ffmpeg", "-v", "error", "-n", "-loop", "1", "-i", str(path),
                        "-vf", "drawbox=x=20:y=20:w=64:h=64:color=lime:t=fill:enable='lt(mod(t,1),0.5)'",
                        "-t", "4", "-pix_fmt", "yuv420p", *codec, "-preset", "ultrafast",
                        str(out / (label + ".mp4"))], check=True)
