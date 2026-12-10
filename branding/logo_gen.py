"""Drei minimalistische Icon-Entwürfe für die Timeline-App.

Zeichnet jeden Entwurf bei 3072 px und skaliert auf 1024 herunter (Kantenglättung),
damit die kleinen Dichten sauber bleiben.
"""
import math
import os

from PIL import Image, ImageDraw

OUT = os.path.dirname(os.path.abspath(__file__))
S = 3                      # Übersampling
SIZE = 1024
W = SIZE * S

BG = (14, 17, 22, 255)     # #0E1116, Hintergrund der App
FG = (91, 228, 155, 255)   # #5BE49B, Akzent der App
RADIUS = int(W * 0.22)


def base():
    img = Image.new("RGBA", (W, W), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([0, 0, W - 1, W - 1], radius=RADIUS, fill=BG)
    return img, d


def bezier(p0, p1, p2, p3, n=260):
    pts = []
    for i in range(n + 1):
        t = i / n
        u = 1 - t
        x = u**3*p0[0] + 3*u*u*t*p1[0] + 3*u*t*t*p2[0] + t**3*p3[0]
        y = u**3*p0[1] + 3*u*u*t*p1[1] + 3*u*t*t*p2[1] + t**3*p3[1]
        pts.append((x, y))
    return pts


def stroke(d, pts, width, color=FG):
    """Robuste Strichzeichnung: Kreise an jedem Punkt plus Verbindungslinien.
    ImageDraw.line lässt bei breiten Strichen Lücken an den Fugen, die als
    dunkle Schraffur sichtbar werden."""
    r = width / 2
    for i in range(len(pts) - 1):
        d.line([pts[i], pts[i + 1]], fill=color, width=width)
    for (x, y) in pts:
        d.ellipse([x - r, y - r, x + r, y + r], fill=color)


def variant_route():
    """Eine Linie mit einer Kurve und einem Endpunkt: der Weg eines Tages."""
    img, d = base()
    w = int(W * 0.078)
    pts = bezier((0.285*W, 0.735*W), (0.285*W, 0.455*W), (0.695*W, 0.585*W), (0.695*W, 0.285*W))
    stroke(d, pts, w)
    # Endpunkt als Ring, damit Start und Ziel unterscheidbar sind
    cx, cy, r = 0.695*W, 0.28*W, W * 0.048
    d.ellipse([cx-r, cy-r, cx+r, cy+r], fill=BG, outline=FG, width=int(w*0.62))
    return img


def variant_arc(small=False):
    """Ein Bogen wie ein Tageslauf, mit einem Punkt als aktueller Stand.
    small=True verstärkt Strich und Punkt für winzige Anzeigegrößen (48/72 px),
    weil der Punkt dort sonst mit dem Bogen verschmilzt."""
    img, d = base()
    w = int(W * (0.094 if small else 0.078))
    r = W * 0.255
    cx, cy = W * 0.5, W * 0.66
    arc = [(cx + r*math.cos(math.radians(180 + i*180/180)),
            cy + r*math.sin(math.radians(180 + i*180/180))) for i in range(181)]
    stroke(d, arc, w)
    # Punkt oben auf dem Bogen
    k = 0.95 if small else 0.85
    d.ellipse([cx-w*k, cy-r-w*k, cx+w*k, cy-r+w*k], fill=FG)
    return img


def variant_bars():
    """Drei Balken wie Abschnitte eines Tages, abnehmend lang."""
    img, d = base()
    h = int(W * 0.088)
    left = int(W * 0.26)
    left = int(W * 0.245)
    widths = [0.51, 0.375, 0.24]
    tops = [0.315, 0.462, 0.609]
    for i, (wf, tf) in enumerate(zip(widths, tops)):
        y = int(W * tf)
        d.rounded_rectangle([left, y, left + int(W*wf), y + h], radius=h//2, fill=FG)
    return img


def variant_line():
    """Eine senkrechte Linie mit drei Halten — der Tagesverlauf als Route."""
    img, d = base()
    w = int(W * 0.072)
    x = W * 0.5
    top, bot = W * 0.245, W * 0.755
    stroke(d, [(x, top + i*(bot-top)/120) for i in range(121)], w)
    # zwei Zwischenhalte als Ringe, damit die Linie nicht wie ein Strich wirkt
    for y in (W * 0.415, W * 0.585):
        r = W * 0.052
        d.ellipse([x-r, y-r, x+r, y+r], fill=BG, outline=FG, width=int(w*0.62))
    return img


def save(img, name):
    small = img.resize((SIZE, SIZE), Image.LANCZOS)
    path = os.path.join(OUT, name + ".png")
    small.save(path)
    return path, small


def contact(smalls, names):
    pad, cell = 28, 240
    sheet = Image.new("RGBA", (cell*len(smalls) + pad*(len(smalls)+1), cell + 130), (24, 28, 34, 255))
    d = ImageDraw.Draw(sheet)
    for i, img in enumerate(smalls):
        x = pad + i*(cell+pad)
        for j, px in enumerate((192, 96, 48, 32, 16)):
            t = img.resize((px, px), Image.LANCZOS)
            off = x + (cell-px)//2
            y = 20 if j == 0 else 250 - (px if px > 40 else 44)  # grob, wird unten sauberer gesetzt
            if j == 0:
                sheet.alpha_composite(t, (off, 18))
            else:
                sheet.alpha_composite(t, (pad + sum((cell+pad) for k in range(i)) + (cell-px)//2, 226 + (44-px)//2 if i == 0 else 226))
        d.text((x + 6, 232), names[i], fill=(200, 210, 220, 255))
    path = os.path.join(OUT, "vorschau_alle.png")
    sheet.save(path)
    return path


if __name__ == "__main__":
    from PIL import ImageFont
    outs = []
    for fn, name in ((variant_route, "A_route"), (variant_arc, "B_bogen"),
                     (variant_bars, "C_balken"), (variant_line, "D_linie")):
        outs.append(save(fn(), name))

    labels = ["A  Route", "B  Bogen", "C  Balken", "D  Linie"]
    tile, pad, foot = 320, 26, 96
    sheet = Image.new("RGBA", (pad + 4*(tile+pad), tile + foot + 40), (18, 21, 26, 255))
    d = ImageDraw.Draw(sheet)
    try:
        font = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 26)
        fsmall = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 18)
    except Exception:
        font = fsmall = None
    for i, (path, img) in enumerate(outs):
        x = pad + i*(tile+pad)
        sheet.alpha_composite(img.resize((tile, tile), Image.LANCZOS), (x, 26))
        d.text((x + 4, 26 + tile + 10), labels[i], fill=(232, 237, 242, 255), font=font)
        sx = x + 4
        for px in (64, 48, 32):
            sheet.alpha_composite(img.resize((px, px), Image.LANCZOS), (sx, 26 + tile + 48))
            sx += px + 14
    out = os.path.join(OUT, "vorschau_alle.png")
    sheet.save(out)
    print("\n".join(p for p, _ in outs))
    print(out)
