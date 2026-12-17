"""Aiguilles du widget « Horloge 3D » : res/drawable-nodpi/clock3d_hand_{hour,minute,second}.png.

Le lanceur HyperOS (Flutter) refuse les aiguilles envoyées en bitmap (setIcon : « not in whitelist ») ; il ne
prend que des ressources. Ce script refait donc FlatClockRenderer.drawHand à l'identique (cotes de
css/myClock.css : rectangle arrondi blanc .4 de `top` à 146 px CSS, ombre 0 0 3px rgba(0,0,0,.25) hors de
l'aiguille), dans un carré de WIDGET_SIDE px, axe au centre, à la même échelle que les calques que
FlatClockRenderer.renderWidget dessine en ImageView. Changer une cote ici = la changer dans le renderer.

    python tools/gen-clock3d-hands.py
"""
import os
from PIL import Image, ImageDraw, ImageFilter

WIDGET_SIDE = 1280      # FlatClockRenderer.WIDGET_SIDE
WIDGET_HALF = 133.0     # FlatClockRenderer.WIDGET_HALF (demi-largeur de la boîte du widget, px CSS)
SS = 4                  # suréchantillonnage de l'anticrénelage

k = WIDGET_SIDE / (2 * WIDGET_HALF)
n = round(260 * k)      # rebuildBitmaps : n = round(SIZE * k), fs = n / SIZE
fs = n / 260.0
c = WIDGET_SIDE / 2.0   # l'axe (130,130) CSS tombe au centre du carré

# Le lanceur HyperOS garde en cache les aiguilles par nom de ressource, même après une mise à jour de l'appli :
# toute nouvelle échelle doit changer de nom (suffixe VERSION), et layout/widget_clock3d.xml avec.
VERSION = 'v3'

OUT = os.path.join(os.path.dirname(__file__), '..', 'app', 'src', 'main', 'res', 'drawable-nodpi')


def hand(name, w, top):
    big = WIDGET_SIDE * SS
    mask = Image.new('L', (big, big), 0)
    x0 = (c + (-w / 2) * fs) * SS
    x1 = (c + (w / 2) * fs) * SS
    y0 = (c + (top - 130) * fs) * SS
    y1 = (c + (146 - 130) * fs) * SS
    r = min(4.0, w / 2) * fs * SS
    ImageDraw.Draw(mask).rounded_rectangle([x0, y0, x1, y1], radius=r, fill=255)
    mask = mask.resize((WIDGET_SIDE, WIDGET_SIDE), Image.LANCZOS)
    # box-shadow 0 0 3px : sigma = 3 / 2 px CSS (BlurMaskFilter du renderer : même sigma)
    blurred = mask.filter(ImageFilter.GaussianBlur(1.5 * fs))
    m = mask.load(); b = blurred.load()
    img = Image.new('RGBA', (WIDGET_SIDE, WIDGET_SIDE), (0, 0, 0, 0))
    px = img.load()
    for y in range(WIDGET_SIDE):
        for x in range(WIDGET_SIDE):
            mh = m[x, y] / 255.0
            bs = b[x, y] / 255.0
            if mh == 0 and bs == 0:
                continue
            a_h = 0.4 * mh                      # aiguille blanche .4
            a_s = 0.25 * bs * (1 - mh)          # ombre noire .25, découpée hors de l'aiguille
            a = a_h + a_s * (1 - a_h)
            v = round(255 * a_h / a) if a > 0 else 0
            px[x, y] = (v, v, v, round(255 * a))
    path = os.path.join(OUT, f'clock3d_hand_{name}_{VERSION}.png')
    img.save(path, optimize=True)
    print(path, os.path.getsize(path), 'octets')


os.makedirs(OUT, exist_ok=True)
print(f'k={k:.4f} n={n} fs={fs:.4f}')
hand('hour', 8, 64)
hand('minute', 4, 52)
hand('second', 2, 36)
