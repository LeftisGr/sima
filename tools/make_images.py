"""
Makes the pictures for the download page and the Google Play listing from screenshots of the app.

    python tools/make_images.py <folder with 01-home.png ... 07-map.png>

Writes site/template/img/*.webp, play/graphics/icon-512.png, play/graphics/feature-1024x500.png and
play/screenshots/*.png (1080x1920: Play refuses pictures more than twice as tall as they are wide).
"""
import os, sys
from PIL import Image, ImageDraw, ImageFont, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
src = sys.argv[1]
NAVY, RED, PAPER, WHITE = (31, 54, 71), (198, 40, 40), (244, 242, 236), (255, 255, 255)
BOLD = "C:/Windows/Fonts/segoeuib.ttf"
REG = "C:/Windows/Fonts/segoeui.ttf"


def mark(size, rounded):
    """The SIMA mark: a red dot with two rings of waves, drawn large and scaled down for clean edges."""
    k = 8
    S = size * k
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    u = S / 64
    if rounded:
        d.rounded_rectangle((0, 0, S - 1, S - 1), radius=15 * u, fill=NAVY)
    else:
        d.rectangle((0, 0, S, S), fill=NAVY)
    c = 32 * u
    d.ellipse((c - 7 * u, c - 7 * u, c + 7 * u, c + 7 * u), fill=RED)
    faint = tuple(round(255 * .55 + n * .45) for n in NAVY)
    w = 4.5 * u
    for r, colour in ((17 * u, WHITE), (27 * u, faint)):
        for a0, a1 in ((135, 225), (-45, 45)):
            d.arc((c - r, c - r, c + r, c + r), a0, a1, fill=colour, width=round(w))
            import math
            for a in (a0, a1):
                x = c + (r - w / 2) * math.cos(math.radians(a))
                y = c + (r - w / 2) * math.sin(math.radians(a))
                d.ellipse((x - w / 2, y - w / 2, x + w / 2, y + w / 2), fill=colour)
    return im.resize((size, size), Image.LANCZOS)


def font(path, px):
    return ImageFont.truetype(path, px)


def wrap(draw, text, f, width):
    lines, line = [], ""
    for word in text.split():
        trial = (line + " " + word).strip()
        if draw.textlength(trial, font=f) <= width:
            line = trial
        else:
            lines.append(line)
            line = word
    return lines + [line]


def rounded(im, radius):
    m = Image.new("L", im.size, 0)
    ImageDraw.Draw(m).rounded_rectangle((0, 0, im.width - 1, im.height - 1), radius=radius, fill=255)
    out = im.convert("RGBA")
    out.putalpha(m)
    return out


# Page pictures
for name in sorted(os.listdir(src)):
    if name.endswith(".png"):
        im = Image.open(os.path.join(src, name)).convert("RGB")
        im.resize((540, round(540 * im.height / im.width)), Image.LANCZOS).save(
            os.path.join(ROOT, "site", "template", "img", name[:-4] + ".webp"), quality=84)
mark(180, True).save(os.path.join(ROOT, "site", "template", "img", "mark-180.png"))

# Play icon: a full square, Play rounds the corners itself.
mark(512, False).convert("RGB").save(os.path.join(ROOT, "play", "graphics", "icon-512.png"))

# Feature graphic
fg = Image.new("RGB", (1024, 500), NAVY)
d = ImageDraw.Draw(fg)
for r, a in ((520, 18), (400, 26), (280, 36)):  # quiet rings behind, like the waves in the mark
    d.ellipse((860 - r, 250 - r, 860 + r, 250 + r), outline=tuple(min(255, n + a) for n in NAVY), width=3)
d.ellipse((860 - 46, 250 - 46, 860 + 46, 250 + 46), fill=RED)
fg.paste(mark(132, True), (72, 92), mark(132, True))
d.text((228, 104), "SIMA", font=font(BOLD, 96), fill=WHITE)
y = 262
for line in ("Βοήθεια από κινητό σε κινητό,", "ακόμα και χωρίς δίκτυο."):
    d.text((72, y), line, font=font(BOLD, 46), fill=WHITE)
    y += 60
d.text((72, y + 14), "Δωρεάν · Χωρίς λογαριασμό · Χωρίς διαφημίσεις", font=font(REG, 28), fill=(196, 208, 216))
fg.save(os.path.join(ROOT, "play", "graphics", "feature-1024x500.png"))
fg.save(os.path.join(ROOT, "site", "template", "img", "share.png"))

# Play screenshots with a caption
captions = {
    "01-home": "Ο χάρτης με όσους χρειάζονται βοήθεια, και ένα κουμπί SOS",
    "02-what": "Πες τι συμβαίνει με ένα πάτημα",
    "03-active": "Όροφος και άτομα, για να σε βρουν",
    "05-detail": "Απόσταση, κατεύθυνση, όροφος",
    "06-find": "«Ζεστό-κρύο» για να βρεις το κινητό του",
    "07-map": "Χάρτης της Ελλάδας, χωρίς ίντερνετ",
}
for key, text in captions.items():
    canvas = Image.new("RGB", (1080, 1920), PAPER)
    d = ImageDraw.Draw(canvas)
    f = font(BOLD, 66)
    lines = wrap(d, text, f, 920)
    y = 96
    for line in lines:
        d.text(((1080 - d.textlength(line, font=f)) / 2, y), line, font=f, fill=NAVY)
        y += 84
    top = y + 48
    h = 1920 - top - 70
    shot = Image.open(os.path.join(src, key + ".png")).convert("RGB")
    w = round(h * shot.width / shot.height)
    shot = rounded(shot.resize((w, h), Image.LANCZOS), 46)
    shadow = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle(((1080 - w) // 2, top + 14, (1080 + w) // 2, top + h + 14), radius=46, fill=(20, 30, 40, 70))
    canvas.paste(shadow.filter(ImageFilter.GaussianBlur(22)), (0, 0), shadow.filter(ImageFilter.GaussianBlur(22)))
    canvas.paste(shot, ((1080 - w) // 2, top), shot)
    canvas.save(os.path.join(ROOT, "play", "screenshots", key + ".png"))
print("ok")
