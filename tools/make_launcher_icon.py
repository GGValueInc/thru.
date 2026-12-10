"""Schreibt den gewählten Entwurf (B, Bogen) als Launcher-Icon in alle Dichten.

Aufruf: python3 tools/make_launcher_icon.py [A|B|C|D]
"""
import os
import sys

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(os.path.dirname(HERE), "branding"))
import logo_gen  # noqa: E402

VARIANTS = {"A": logo_gen.variant_route, "B": logo_gen.variant_arc,
            "C": logo_gen.variant_bars, "D": logo_gen.variant_line}
DENSITIES = [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)]


def main():
    pick = (sys.argv[1] if len(sys.argv) > 1 else "B").upper()
    fn = VARIANTS[pick]
    try:
        master = fn().resize((1024, 1024), Image.LANCZOS)
        small_master = fn(small=True).resize((1024, 1024), Image.LANCZOS)
    except TypeError:            # Entwürfe ohne Kleingrößen-Anpassung
        master = small_master = fn().resize((1024, 1024), Image.LANCZOS)
    res = os.path.join(os.path.dirname(HERE), "android", "res")
    for name, px in DENSITIES:
        d = os.path.join(res, "mipmap-" + name)
        os.makedirs(d, exist_ok=True)
        out = os.path.join(d, "ic_launcher.png")
        src = small_master if px <= 72 else master
        src.resize((px, px), Image.LANCZOS).save(out)
        print("%-8s %3d px  %s" % (name, px, out))
    master.save(os.path.join(os.path.dirname(HERE), "branding", "launcher_master_%s.png" % pick))


if __name__ == "__main__":
    main()
