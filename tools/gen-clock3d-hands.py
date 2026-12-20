"""Aiguilles du widget « Horloge 3D » (res/drawable-nodpi/clock3d_hand_*.png) et leurs mises en page
(res/layout/widget_clock3d_*.xml), une par jeu d'aiguilles.

Le lanceur HyperOS (Flutter) refuse les aiguilles envoyées en bitmap (setIcon : « not in whitelist ») ; il ne
prend que des ressources. Ce script refait donc FlatClockRenderer.drawHand à l'identique (cotes de
css/myClock.css : rectangle arrondi de `top` à 146 px CSS, ombre 0 0 3px hors de l'aiguille, moyeu rond pour les
aiguilles pleines et la trotteuse rouge), dans un carré de WIDGET_SIDE px, axe au centre, à la même échelle que les
calques que FlatClockRenderer.renderWidget dessine en ImageView. Changer une cote ou une couleur ici = la changer
dans le renderer (constantes du companion et Palette).

Jeux : 4 encres x 3 trotteuses = 12 mises en page. « translucide assortie » est la montre de 2013 :
layout/widget_clock3d.xml et les PNG *_v3, écrits à la main ou par la 2.1, que ce script ne touche pas.

    python tools/gen-clock3d-hands.py            # PNG (nouveaux) + mises en page
    python tools/gen-clock3d-hands.py --check    # refait aussi les aiguilles de 2013 et les compare aux *_v3
"""
import os
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

WIDGET_SIDE = 1280      # FlatClockRenderer.WIDGET_SIDE
WIDGET_HALF = 133.0     # FlatClockRenderer.WIDGET_HALF (demi-largeur de la boîte du widget, px CSS)
SS = 4                  # suréchantillonnage de l'anticrénelage

k = WIDGET_SIDE / (2 * WIDGET_HALF)
n = round(260 * k)      # rebuildBitmaps : n = round(SIZE * k), fs = n / SIZE
fs = n / 260.0
c = WIDGET_SIDE / 2.0   # l'axe (130,130) CSS tombe au centre du carré

# Le lanceur HyperOS garde en cache les aiguilles par nom de ressource, même après une mise à jour de l'appli :
# toute nouvelle échelle ou couleur doit changer de nom (suffixe VERSION).
VERSION = 'v4'
VERSION_2013 = 'v3'

RES = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'app', 'src', 'main', 'res')
OUT = os.path.join(RES, 'drawable-nodpi')

HOUR, MINUTE, SECOND = (8, 64), (4, 52), (2, 36)        # largeur, top (px CSS)
CAP, RED_CAP = 6, 3.5                                   # moyeux (rayon)
RED = (0xE2, 0x23, 0x1A)

# encre : couleur, opacité de l'aiguille, opacité de l'ombre, moyeu (Palette du renderer)
INKS = {
    'clair': ((255, 255, 255), 0.4, 0.25, 0),            # translucide sur cadran foncé (2013)
    'sombre': ((0, 0, 0), 0.5, 0.25, 0),                 # translucide sur cadran clair
    'blanc': ((255, 255, 255), 1.0, 0.45, CAP),
    'noir': ((0, 0, 0), 1.0, 0.45, CAP),
}


def hand(dims, color, alpha, shadow, cap=0):
    w, top = dims
    big = WIDGET_SIDE * SS
    mask = Image.new('L', (big, big), 0)
    x0 = (c + (-w / 2) * fs) * SS
    x1 = (c + (w / 2) * fs) * SS
    y0 = (c + (top - 130) * fs) * SS
    y1 = (c + (146 - 130) * fs) * SS
    r = min(4.0, w / 2) * fs * SS
    d = ImageDraw.Draw(mask)
    d.rounded_rectangle([x0, y0, x1, y1], radius=r, fill=255)
    if cap:
        d.ellipse([(c - cap * fs) * SS, (c - cap * fs) * SS, (c + cap * fs) * SS, (c + cap * fs) * SS], fill=255)
    mask = mask.resize((WIDGET_SIDE, WIDGET_SIDE), Image.LANCZOS)
    # box-shadow 0 0 3px : sigma = 3 / 2 px CSS (BlurMaskFilter du renderer : même sigma)
    blurred = mask.filter(ImageFilter.GaussianBlur(1.5 * fs))
    m = np.asarray(mask, dtype=np.float64) / 255
    b = np.asarray(blurred, dtype=np.float64) / 255
    a_h = alpha * m                             # l'aiguille
    a_s = shadow * b * (1 - m)                  # son ombre noire, découpée hors d'elle
    a = a_h + a_s * (1 - a_h)
    cover = np.divide(a_h, a, out=np.zeros_like(a), where=a > 0)
    px = np.zeros((WIDGET_SIDE, WIDGET_SIDE, 4), dtype=np.uint8)
    for i in range(3):
        px[..., i] = np.rint(color[i] * cover)
    px[..., 3] = np.rint(255 * a)
    return Image.fromarray(px, 'RGBA')


def save(img, name):
    path = os.path.join(OUT, f'clock3d_hand_{name}_{VERSION}.png')
    img.save(path, optimize=True)
    print(os.path.basename(path), os.path.getsize(path), 'octets')


LAYOUT = """<?xml version="1.0" encoding="utf-8"?>
<!-- Généré par tools/gen-clock3d-hands.py : widget_clock3d.xml avec d'autres aiguilles. Ne pas modifier à la main. -->
<FrameLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:layout_width="match_parent"
    android:layout_height="match_parent">

    <ImageView
        android:id="@+id/body3d"
        android:layout_width="match_parent"
        android:layout_height="match_parent"
        android:importantForAccessibility="no"
        android:scaleType="centerInside" />

    <AnalogClock
        android:id="@+id/clock3d"
        android:layout_width="match_parent"
        android:layout_height="match_parent"
        android:dial="@drawable/clock3d_dial_v3"
        android:hand_hour="@drawable/{hour}"
        android:hand_minute="@drawable/{minute}"{second} />

    <ImageView
        android:id="@+id/reflet3d"
        android:layout_width="match_parent"
        android:layout_height="match_parent"
        android:importantForAccessibility="no"
        android:scaleType="centerInside" />
</FrameLayout>
"""


def res(ink, part):
    """Nom de la ressource ; les aiguilles translucides claires sont celles de la 2.1, déjà en place."""
    return f'clock3d_hand_{part}_{VERSION_2013}' if ink == 'clair' else f'clock3d_hand_{part}_{ink}_{VERSION}'


def main():
    print(f'k={k:.4f} n={n} fs={fs:.4f}')
    if '--check' in sys.argv:
        color, alpha, shadow, _ = INKS['clair']
        for part, dims in (('hour', HOUR), ('minute', MINUTE), ('second', SECOND)):
            ref = np.asarray(Image.open(os.path.join(OUT, f'clock3d_hand_{part}_{VERSION_2013}.png')).convert('RGBA'), int)
            new = np.asarray(hand(dims, color, alpha, shadow), int)
            print(part, 'écart max avec', VERSION_2013, ':', np.abs(ref - new).max())
        return
    for ink, (color, alpha, shadow, cap) in INKS.items():
        if ink == 'clair':
            continue
        save(hand(HOUR, color, alpha, shadow), f'hour_{ink}')
        save(hand(MINUTE, color, alpha, shadow, cap), f'minute_{ink}')
        save(hand(SECOND, color, alpha, shadow), f'second_{ink}')
    save(hand(SECOND, RED, 1.0, 0.45, RED_CAP), 'second_rouge')
    for ink in INKS:
        for second in ('assortie', 'rouge', 'sans'):
            if (ink, second) == ('clair', 'assortie'):
                continue        # layout/widget_clock3d.xml
            name = {'assortie': res(ink, 'second'), 'rouge': f'clock3d_hand_second_rouge_{VERSION}', 'sans': None}[second]
            attr = f'\n        android:hand_second="@drawable/{name}"' if name else ''
            path = os.path.join(RES, 'layout', f'widget_clock3d_{ink}_{second}.xml')
            with open(path, 'w', encoding='utf-8', newline='\n') as f:
                f.write(LAYOUT.format(hour=res(ink, 'hour'), minute=res(ink, 'minute'), second=attr))
            print(os.path.basename(path))


main()
