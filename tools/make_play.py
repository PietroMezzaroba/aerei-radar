#!/usr/bin/env python3
"""Draws the Google Play icon (512) and feature graphic (1024x500) from the app's own icon, font, colours and map."""
import json, math, struct, subprocess, tempfile, time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RES, ASSETS, OUT = ROOT/"app/src/main/res", ROOT/"app/src/main/assets", ROOT/"play/immagini"
CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
PLANE = "M32,3 C34.6,3 36,7 36,12 L36,24 L60,39 L60,44 L36,36.5 L36,50 L43,55.5 L43,59.5 L32,56.5 L21,59.5 L21,55.5 L28,50 L28,36.5 L4,44 L4,39 L28,24 L28,12 C28,7 29.4,3 32,3 Z"
SCALE = ["#FF703A", "#FFC41C", "#A8E234", "#26DEB2", "#54B2FF", "#BE9AFF"]
W, H = 1024, 500

def shot(svg, name, w, h):
    html = f"""<!doctype html><meta charset=utf-8><style>@font-face{{font-family:Flex;src:url('file://{RES}/font/google_sans_flex.ttf');font-weight:1 1000;font-stretch:25% 151%}}
    *{{margin:0}}body{{width:{w}px;height:{h}px;overflow:hidden;background:#000}}svg{{display:block}}</style>{svg}"""
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as d:
        page = Path(d)/"p.html"; page.write_text(html)
        out = OUT/name; out.unlink(missing_ok=True)
        # Headless Chrome often stays alive after writing the picture: wait for the file, not for the process
        c = subprocess.Popen([CHROME, "--headless=new", f"--user-data-dir={d}/profile", "--no-first-run", "--disable-background-networking", "--hide-scrollbars",
                              "--allow-file-access-from-files", "--force-device-scale-factor=1", f"--window-size={w},{h}", f"--screenshot={out}", page.as_uri()],
                             stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        for _ in range(100):
            if out.exists() and out.read_bytes()[-8:-4] == b"IEND": break
            time.sleep(.2)
        c.kill(); c.wait(); time.sleep(.3)
    assert struct.unpack(">II", (OUT/name).read_bytes()[16:24]) == (w, h)

def colour(ft):
    at = min(max(ft/40000, 0), 1)*5; i = min(int(at), 4)
    a, b = ([int(c[k:k+2], 16) for k in (1, 3, 5)] for c in SCALE[i:i+2])
    return "#%02X%02X%02X" % tuple(round(x+(y-x)*(at-i)) for x, y in zip(a, b))

# The launcher shows the central 72 of the 108 units; Play wants the full square and rounds it by itself.
# Same order as Android's VectorDrawable: scale, then rotate about the pivot, then translate.
def icon(dx, dy):
    return f'<svg width="512" height="512" viewBox="18 18 72 72"><rect x="0" y="0" width="108" height="108" fill="#FFC41C"/><path transform="translate({54+dx} {54+dy}) rotate(45) scale(.75) translate(-54 -54)" fill="#0B0B0E" d="{PLANE}"/></svg>'

# Feature graphic: Mercator window over Italy, land from the offline map
LON0, LAT0, K = 12.6, 42.0, 50.0
def xy(lon, lat):
    m = lambda v: math.degrees(math.log(math.tan(math.pi/4+math.radians(v)/2)))
    return 690+(lon-LON0)*K, 250-(m(lat)-m(LAT0))*K

def shapes(name):
    out = []
    for f in json.load(open(ASSETS/name))["features"]:
        g = f["geometry"]
        if "Polygon" not in g["type"]: continue
        parts = g["coordinates"] if g["type"].startswith("Multi") else [g["coordinates"]]
        for part in parts:
            for ring in part:
                p = [xy(*c[:2]) for c in ring]
                if max(a[0] for a in p) < -50 or min(a[0] for a in p) > W+50 or max(a[1] for a in p) < -50 or min(a[1] for a in p) > H+50: continue
                out.append("M"+"L".join(f"{a:.1f},{b:.1f}" for a, b in p)+"Z")
    return "".join(out)

# lon, lat, course, ft now, ft at the start of the trail, trail length in px, size
PLANES = [(12.2, 43.6, 155, 37000, 37000, 230, 1.05), (8.4, 44.7, 80, 30000, 9000, 150, .9), (14.3, 40.7, 320, 9000, 27000, 150, 1.0),
          (16.9, 42.4, 300, 35000, 35000, 200, .9), (11.0, 40.6, 35, 24000, 3000, 150, .9), (17.6, 40.0, 20, 15000, 1500, 110, .85), (12.6, 46.2, 215, 4000, 22000, 120, .85)]

def feature():
    s = [f'<svg width="{W}" height="{H}" viewBox="0 0 {W} {H}"><rect width="{W}" height="{H}" fill="#08090B"/>',
         f'<path fill="#24262B" fill-rule="evenodd" d="{shapes("land.geojson")}"/>', f'<path fill="#08090B" d="{shapes("water.geojson")}"/>']
    s.append('<defs><linearGradient id="fade"><stop offset=".30" stop-color="#000"/><stop offset=".56" stop-color="#000" stop-opacity="0"/></linearGradient>'
             '<linearGradient id="scale">'+"".join(f'<stop offset="{i/5}" stop-color="{c}"/>' for i, c in enumerate(SCALE))+'</linearGradient></defs>')
    s.append(f'<rect width="{W}" height="{H}" fill="url(#fade)"/>')
    for lon, lat, course, ft, before, length, size in PLANES:
        x, y = xy(lon, lat); r = math.radians(course); n = 40
        for i in range(n):
            a, b = length*i/n, length*(i+1)/n
            s.append(f'<path d="M{x-math.sin(r)*a:.1f},{y+math.cos(r)*a:.1f}L{x-math.sin(r)*b:.1f},{y+math.cos(r)*b:.1f}" stroke="{colour(ft+(before-ft)*i/n)}" stroke-width="4" opacity="{1-.8*i/n:.2f}"/>')
        s.append(f'<path transform="translate({x:.1f} {y:.1f}) rotate({course}) scale({size}) translate(-32 -32)" fill="{colour(ft)}" stroke="#08090B" stroke-width="5" paint-order="stroke" d="{PLANE}"/>')
    t = "font-family:Flex;fill:#fff"
    s.append(f'<text x="56" y="212" style="{t};font-weight:800;font-stretch:78%;font-size:118px;letter-spacing:-.005em">Aerei</text>'
             f'<text x="56" y="316" style="{t};font-weight:800;font-stretch:78%;font-size:118px;letter-spacing:-.005em">Radar</text>'
             f'<text x="60" y="372" style="{t};font-weight:600;font-size:27px;fill:#B9B9C2">Dalla tua antenna, sul telefono</text>'
             '<rect x="60" y="404" width="330" height="14" rx="7" fill="url(#scale)"/></svg>')
    return "".join(s)

if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    import sys
    dx, dy = (float(v) for v in sys.argv[1:3]) if len(sys.argv) > 2 else (2.7, 20.7)
    shot(icon(dx, dy), "icona-512.png", 512, 512)
    shot(feature(), "grafica-1024x500.png", 1024, 500)
