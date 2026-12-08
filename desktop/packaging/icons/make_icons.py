"""Draws the desktop app icon and the .rrdf file-type icon (same design as the Android launcher icon).

Run from anywhere:  python desktop/packaging/icons/make_icons.py   (needs Pillow)
Writes raceride.png/.ico and rrdf-file.png/.ico next to this script. The outputs are committed,
so this only needs to run again when the design changes.
"""
import os
from PIL import Image, ImageDraw, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
ORANGE = (255, 90, 31, 255)
WHITE = (255, 255, 255, 255)
DARK = (13, 14, 17, 255)
SS = 4  # supersampling for smooth edges


def logo(draw, ox, oy, scale):
    """The launcher foreground paths (108-unit viewport) at offset/scale."""
    def poly(points, color):
        draw.polygon([(ox + x * scale, oy + y * scale) for x, y in points], fill=color)
    poly([(30, 66), (62, 34), (78, 34), (46, 66)], ORANGE)
    poly([(50, 74), (82, 42), (86, 42), (54, 74)], WHITE)
    poly([(24, 58), (40, 42), (46, 42), (30, 58)], WHITE)


def app_icon(size):
    s = size * SS
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([0, 0, s - 1, s - 1], radius=int(s * 0.22), fill=DARK)
    # the logo spans roughly x 24..86, y 34..74 of 108: centre it
    scale = s / 84
    logo(d, s / 2 - 55 * scale, s / 2 - 54 * scale, scale)
    return img.resize((size, size), Image.LANCZOS)


def file_icon(size):
    s = size * SS
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    left, right, top, bottom = s * 0.16, s * 0.84, s * 0.04, s * 0.96
    fold = s * 0.2
    d.polygon([(left, top), (right - fold, top), (right, top + fold), (right, bottom), (left, bottom)], fill=DARK)
    d.polygon([(right - fold, top), (right - fold, top + fold), (right, top + fold)], fill=(60, 62, 70, 255))
    scale = s / 110
    logo(d, s / 2 - 55 * scale, s * 0.42 - 54 * scale, scale)
    if size >= 32:
        try:
            font = ImageFont.truetype("arialbd.ttf", int(s * 0.17))
        except OSError:
            font = ImageFont.load_default()
        text = "RRDF"
        w = d.textlength(text, font=font)
        d.text((s / 2 - w / 2, s * 0.68), text, font=font, fill=ORANGE)
    return img.resize((size, size), Image.LANCZOS)


def save(name, draw_fn):
    big = draw_fn(512)
    big.save(os.path.join(HERE, name + ".png"))
    if name == "raceride":  # window icon, loaded at runtime
        big.resize((256, 256), Image.LANCZOS).save(os.path.join(HERE, "..", "..", "src", "main", "resources", "raceride.png"))
    sizes = [16, 24, 32, 48, 64, 128, 256]
    frames = [draw_fn(n) for n in sizes]
    frames[-1].save(os.path.join(HERE, name + ".ico"), sizes=[(n, n) for n in sizes], append_images=frames[:-1])


if __name__ == "__main__":
    save("raceride", app_icon)
    save("rrdf-file", file_icon)
    print("icons written to", HERE)
