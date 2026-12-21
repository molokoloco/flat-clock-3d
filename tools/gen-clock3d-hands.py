"""Aiguilles du widget « Horloge 3D » (res/drawable-nodpi/clock3d_hand_*.png) et leurs mises en page
(res/layout/widget_clock3d_*.xml), une par jeu d'aiguilles.

Le lanceur HyperOS (Flutter) refuse les aiguilles envoyées en bitmap (setIcon : « not in whitelist ») ; il ne
prend que des ressources. Ce script refait donc FlatClockRenderer.drawHand à l'identique (cotes de
css/myClock.css : rectangle arrondi de `top` à 146 px CSS, ombre 0 0 3px hors de l'aiguille, moyeu rond pour les
aiguilles pleines et la trotteuse rouge), dans un carré de WIDGET_SIDE px, axe au centre, à la même échelle que les
calques que FlatClockRenderer.renderWidget dessine en ImageView. Changer une cote ou une couleur ici = la changer
dans le renderer (constantes du companion et Palette).

Jeux : 4 encres x 3 trotteuses = 12 mises en page. « translucide assortie » est la montre de 2013 :
layout/widget_clock3d.xml (écrit à la main) et les aiguilles d'heure et de minute *_v3, que ce script ne touche pas.

Trotteuses (3.1, suffixe SECOND_VERSION) : tracées plus longues puis coupées sur le cercle du cadran intérieur
(rayon INNER_R), comme FlatClockRenderer.secondPath ; leur bout suit ce bord sur toute leur largeur. Couverture
calculée sur la distance signée à la forme, au pixel près, sans l'arrondi des coordonnées de ImageDraw.

    python tools/gen-clock3d-hands.py            # PNG (nouveaux) + mises en page
    python tools/gen-clock3d-hands.py --check    # refait les heures et minutes de 2013 et les compare aux *_v3
    python tools/gen-clock3d-hands.py --measure  # bout des trotteuses contre bord du cadran, à toutes les tailles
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
SECOND_VERSION = 'v5'   # trotteuses coupées sur le cadran intérieur (3.1), les quatre encres et la rouge

RES = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'app', 'src', 'main', 'res')
OUT = os.path.join(RES, 'drawable-nodpi')

HOUR, MINUTE, SECOND = (8, 64), (4, 52), (2, 36)        # largeur, top (px CSS)
CAP, RED_CAP = 6, 3.5                                   # moyeux (rayon)
INNER_R = 94.0          # FlatClockRenderer.INNER_R : cadran intérieur (130 - SECOND top)
SECOND_OVER = 4.0       # trotteuse de 2013 allongée d'autant puis coupée sur le cercle : FlatClockRenderer.secondPath
RED = (0xE2, 0x23, 0x1A)

# encre : couleur, opacité de l'aiguille, opacité de l'ombre, moyeu (Palette du renderer)
INKS = {
    'clair': ((255, 255, 255), 0.4, 0.25, 0),            # translucide sur cadran foncé (2013)
    'sombre': ((0, 0, 0), 0.5, 0.25, 0),                 # translucide sur cadran clair
    'blanc': ((255, 255, 255), 1.0, 0.45, CAP),
    'noir': ((0, 0, 0), 1.0, 0.45, CAP),
}


def hand(dims, color, alpha, shadow, cap=0):
    return compose(hand_mask(dims, cap), color, alpha, shadow)


def hand_mask(dims, cap=0):
    """Aiguille de 2013 : ImageDraw suréchantillonné, réduit en LANCZOS (heures, minutes)."""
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
    return mask.resize((WIDGET_SIDE, WIDGET_SIDE), Image.LANCZOS)


def second_mask(cap=0, side=WIDGET_SIDE):
    """
    Trotteuse coupée sur le cadran intérieur, couverture de chaque pixel = 0,5 - distance signée de son centre à la
    forme (en px) : rectangle arrondi de (SECOND top - SECOND_OVER) à 146, ∩ disque INNER_R, ∪ moyeu. Le pixel i
    couvre [i, i+1] : l'axe tombe en side / 2, entre deux pixels, comme le centre du drawable dans AnalogClock.
    Rendu en float (0..1) ; [side] autre que WIDGET_SIDE : la même forme, dessinée directement à cette taille.
    """
    s = fs * side / WIDGET_SIDE
    o = side / 2.0
    y, x = np.mgrid[0:side, 0:side] + 0.5
    x, y = x - o, y - o                                     # repère centré sur l'axe, en px
    w, top = SECOND
    r = min(4.0, w / 2) * s
    y0, y1 = (top - SECOND_OVER - 130) * s, (146 - 130) * s
    hx, hy = w / 2 * s, (y1 - y0) / 2
    qx = np.abs(x) - (hx - r)
    qy = np.abs(y - (y0 + y1) / 2) - (hy - r)
    box = np.hypot(np.maximum(qx, 0), np.maximum(qy, 0)) + np.minimum(np.maximum(qx, qy), 0) - r
    d = np.maximum(box, np.hypot(x, y) - INNER_R * s)       # ∩ disque du cadran
    if cap:
        d = np.minimum(d, np.hypot(x, y) - cap * s)         # ∪ moyeu
    return np.clip(0.5 - d, 0, 1)


def compose(mask, color, alpha, shadow):
    """L'aiguille (masque PIL L ou float 0..1) et son ombre noire 0 0 3px découpée hors d'elle, en RGBA."""
    if isinstance(mask, np.ndarray):
        m = mask
        mask = Image.fromarray(np.rint(m * 255).astype(np.uint8), 'L')
    else:
        m = np.asarray(mask, dtype=np.float64) / 255
    # box-shadow 0 0 3px : sigma = 3 / 2 px CSS (BlurMaskFilter du renderer : même sigma)
    blurred = mask.filter(ImageFilter.GaussianBlur(1.5 * fs))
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


def save(img, name, version=VERSION):
    """Écrit le PNG, sauf s'il existe déjà avec les mêmes pixels : les aiguilles en place restent octet pour octet."""
    path = os.path.join(OUT, f'clock3d_hand_{name}_{version}.png')
    if os.path.exists(path) and np.array_equal(np.asarray(Image.open(path).convert('RGBA')), np.asarray(img)):
        print(os.path.basename(path), 'inchangé')
        return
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
    """Nom de la ressource ; heure et minute translucides claires : celles de la 2.1, déjà en place."""
    if part == 'second':
        return f'clock3d_hand_second_{ink}_{SECOND_VERSION}'
    return f'clock3d_hand_{part}_{VERSION_2013}' if ink == 'clair' else f'clock3d_hand_{part}_{ink}_{VERSION}'


def bilinear(img, x, y):
    """Échantillon bilinéaire de img aux points (x, y) ; le pixel i couvre [i, i+1], son centre est en i + 0,5."""
    fx, fy = np.asarray(x, np.float64) - 0.5, np.asarray(y, np.float64) - 0.5
    x0, y0 = np.floor(fx).astype(int), np.floor(fy).astype(int)
    tx, ty = fx - x0, fy - y0
    h, w = img.shape

    def at(i, j):
        ok = (i >= 0) & (i < w) & (j >= 0) & (j < h)
        return np.where(ok, img[np.clip(j, 0, h - 1), np.clip(i, 0, w - 1)], 0.0)
    return (at(x0, y0) * (1 - tx) + at(x0 + 1, y0) * tx) * (1 - ty) + \
        (at(x0, y0 + 1) * (1 - tx) + at(x0 + 1, y0 + 1) * tx) * ty


def drawn(src, side, deg, mip=False):
    """
    Pixels de l'écran quand AnalogClock dessine [src] (carré, axe au centre) réduit à [side] px et tourné de [deg]
    (sens horaire) : chaque pixel prend un échantillon de src au point qui lui correspond, bilinéaire (filtre
    bitmap du rendu matériel) ou, [mip], trilinéaire entre niveaux de mipmap (moyennes 2x2 successives).
    Rend une fonction (x, y) -> opacité, interpolée entre ces pixels.
    """
    a = np.radians(deg)
    cs, sn = np.cos(a), np.sin(a)
    scale = src.shape[0] / side
    o, so = side / 2.0, src.shape[0] / 2.0
    levels = [src]
    while mip and levels[-1].shape[0] % 2 == 0 and 2 ** (len(levels) - 1) < scale:
        l = levels[-1]
        levels.append((l[0::2, 0::2] + l[1::2, 0::2] + l[0::2, 1::2] + l[1::2, 1::2]) / 4)
    lod = min(max(np.log2(scale), 0.0), len(levels) - 1) if mip else 0.0
    l0 = int(np.floor(lod))
    t = lod - l0

    def sample(x, y):
        v = bilinear(levels[l0], x / 2 ** l0, y / 2 ** l0)
        if t > 0:
            v = v * (1 - t) + bilinear(levels[l0 + 1], x / 2 ** (l0 + 1), y / 2 ** (l0 + 1)) * t
        return v

    def pixel(i, j):
        X, Y = i + 0.5 - o, j + 0.5 - o
        return sample((cs * X + sn * Y) * scale + so, (-sn * X + cs * Y) * scale + so)

    def f(x, y):
        fx, fy = np.asarray(x) - 0.5, np.asarray(y) - 0.5
        x0, y0 = np.floor(fx).astype(int), np.floor(fy).astype(int)
        tx, ty = fx - x0, fy - y0
        return (pixel(x0, y0) * (1 - tx) + pixel(x0 + 1, y0) * tx) * (1 - ty) + \
            (pixel(x0, y0 + 1) * (1 - tx) + pixel(x0 + 1, y0 + 1) * tx) * ty
    return f


def edge(f, tip, ray, across, u, reach=6.0, step=0.125):
    """Position du bord le long d'un rayon (px depuis le bout théorique) : début + somme de l'opacité, au 1/8 de px."""
    t = np.arange(-reach, 6.0, step)
    a = f(tip[0] + t * ray[0] + u * across[0], tip[1] + t * ray[1] + u * across[1])
    if a[0] < 0.05:
        return None
    return -reach + (a / a[0]).sum() * step


def disc(side=WIDGET_SIDE):
    """Le cadran intérieur du calque du corps, bitmap de [side] px : couverture 0,5 - distance signée au cercle."""
    y, x = np.mgrid[0:side, 0:side] + 0.5
    return np.clip(0.5 - (np.hypot(x - side / 2, y - side / 2) - INNER_R * fs * side / WIDGET_SIDE), 0, 1)


def across_hand(half):
    """Rayons répartis sur la largeur de l'aiguille, à 1,5 px au moins de ses flancs (pixels à demi couverts)."""
    return [0.0] if half < 2 else list(np.arange(-(half - 1.5), half - 1.5 + 1e-9, 0.25))


def measure():
    """
    Bout de la trotteuse contre bord du cadran intérieur, tel que le widget les montre : de 352 px de large (110 dp,
    minResizeWidth) à 1280, sous 5 angles, le long de rayons répartis sur la largeur de l'aiguille. Le corps (le
    cercle) et les aiguilles sont deux images de 1280 px que le lanceur réduit à la taille du widget, les aiguilles
    tournées : les deux passent ici par le même filtre, « mipmap » (trilinéaire entre moyennes 2x2) ou
    « bilinéaire seul » (un échantillon de 4 pixels source). Écart positif : la trotteuse s'arrête avant le bord ;
    négatif : elle le dépasse.
    """
    hands = (('2013 (bout arrondi)', np.asarray(hand_mask(SECOND), np.float64) / 255),
             ('3.1 (coupée sur le cercle)', second_mask()))
    for label, m in hands:
        for filt in ('mipmap', 'bilinéaire seul'):
            worst, at, count = 0.0, '', 0
            for side in range(352, 1281, 8):
                g_ = drawn(disc(), side, 0, mip=filt == 'mipmap')
                s = fs * side / WIDGET_SIDE
                R = INNER_R * s
                for deg in (0, 6, 45, 90, 174):
                    f = drawn(m, side, deg, mip=filt == 'mipmap')
                    a = np.radians(deg)
                    ray, across = (np.sin(a), -np.cos(a)), (np.cos(a), np.sin(a))
                    tip = (side / 2 + R * ray[0], side / 2 + R * ray[1])
                    us = across_hand(s)
                    for u in us:
                        e, d = edge(f, tip, ray, across, u), edge(g_, tip, ray, across, u)
                        if e is None or d is None:
                            continue
                        g = d - e
                        count += 1
                        if abs(g) > abs(worst):
                            worst, at = g, f'montre de {side} px, {deg}°, à {u:+.2f} px de son axe'
            print(f'{label}, {filt} : {count} mesures, pire écart {worst:+.3f} px ({at})')


def main():
    print(f'k={k:.4f} n={n} fs={fs:.4f}')
    if '--measure' in sys.argv:
        measure()
        return
    if '--check' in sys.argv:
        color, alpha, shadow, _ = INKS['clair']
        for part, dims in (('hour', HOUR), ('minute', MINUTE)):
            ref = np.asarray(Image.open(os.path.join(OUT, f'clock3d_hand_{part}_{VERSION_2013}.png')).convert('RGBA'), int)
            new = np.asarray(hand(dims, color, alpha, shadow), int)
            print(part, 'écart max avec', VERSION_2013, ':', np.abs(ref - new).max())
        return
    for ink, (color, alpha, shadow, cap) in INKS.items():
        if ink == 'clair':
            continue
        save(hand(HOUR, color, alpha, shadow), f'hour_{ink}')
        save(hand(MINUTE, color, alpha, shadow, cap), f'minute_{ink}')
    for ink, (color, alpha, shadow, cap) in INKS.items():
        save(compose(second_mask(), color, alpha, shadow), f'second_{ink}', SECOND_VERSION)
    save(compose(second_mask(RED_CAP), RED, 1.0, 0.45), 'second_rouge', SECOND_VERSION)
    for ink in INKS:
        for second in ('assortie', 'rouge', 'sans'):
            if (ink, second) == ('clair', 'assortie'):
                continue        # layout/widget_clock3d.xml
            name = {'assortie': res(ink, 'second'), 'rouge': f'clock3d_hand_second_rouge_{SECOND_VERSION}',
                    'sans': None}[second]
            attr = f'\n        android:hand_second="@drawable/{name}"' if name else ''
            path = os.path.join(RES, 'layout', f'widget_clock3d_{ink}_{second}.xml')
            with open(path, 'w', encoding='utf-8', newline='\n') as f:
                f.write(LAYOUT.format(hour=res(ink, 'hour'), minute=res(ink, 'minute'), second=attr))
            print(os.path.basename(path))


main()
