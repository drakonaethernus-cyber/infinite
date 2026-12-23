#!/usr/bin/env python3
"""Gera os icones do launcher a partir de androidApp/logo_infinite.b64."""
import base64
import io
from PIL import Image

logo = Image.open(io.BytesIO(base64.b64decode(open("androidApp/logo_infinite.b64").read()))).convert("RGB")
logo.resize((1024, 1024)).save("androidApp/logo_1024.png")
for density, px in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
    logo.resize((px, px)).save(f"androidApp/res/mipmap-{density}/ic_launcher.png")
    logo.resize((px, px)).save(f"androidApp/res/mipmap-{density}/ic_launcher_round.png")
    fg = int(px * 2.25)
    canvas = Image.new("RGB", (fg, fg), (0, 0, 0))
    inner = int(fg * 0.72)
    canvas.paste(logo.resize((inner, inner)), ((fg - inner) // 2, (fg - inner) // 2))
    canvas.save(f"androidApp/res/mipmap-{density}/ic_launcher_foreground.png")
    Image.new("RGB", (fg, fg), (0, 0, 0)).save(f"androidApp/res/mipmap-{density}/ic_launcher_background.png")
print("icones gerados")
