"""
Icône adaptative « Flat Clock 3D » : l'écusson du widget, aiguilles à 10:08:37 (pose classique des horlogers).

Entrées : les calques du widget en pleine résolution (1280 x 1386, axe au centre), écrits dans files/ par la build
debug (adb shell am broadcast -n fr.julienweb.horloge/.DebugReceiver --es cmd calques) ; on les récupère par
  adb exec-out run-as fr.julienweb.horloge cat files/layer_body.png > <dossier>/layer_body.png   (idem layer_reflet)
Aiguilles : res/drawable-nodpi/clock3d_hand_*_<VERSION>.png (tools/gen-clock3d-hands.py), même échelle.

Sortie : res/drawable-nodpi/ic_launcher_3d.png, calque avant de 108 dp en xxxhdpi (432 px), disque de 60 dp.
Usage : python tools/gen-icon.py <dossier des calques>
"""
import os
import sys

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, '..', 'app', 'src', 'main', 'res', 'drawable-nodpi')
VERSION = 'v3'
DISC_R = 130 * 1280 / 266          # rayon du disque dans les calques (130 css, k = 1280/266)
SIDE = 432                          # 108 dp en xxxhdpi
DISC_D = 240                        # 60 dp : HyperOS découpe un cercle plus serré que les 72 dp de la norme (vu le 17/12)

src = sys.argv[1] if len(sys.argv) > 1 else '.'
body = Image.open(os.path.join(src, 'layer_body.png')).convert('RGBA')
reflet = Image.open(os.path.join(src, 'layer_reflet.png')).convert('RGBA')
W, H = body.size
canvas = body.copy()


def hand(name, deg):
    h = Image.open(os.path.join(RES, f'clock3d_hand_{name}_{VERSION}.png')).convert('RGBA')
    h = h.rotate(-deg, resample=Image.BICUBIC, center=(h.width / 2, h.height / 2))
    layer = Image.new('RGBA', (W, H), (0, 0, 0, 0))
    layer.paste(h, ((W - h.width) // 2, (H - h.height) // 2))
    return layer


h, m, s = 10, 8, 37
canvas.alpha_composite(hand('hour', (h % 12 + m / 60) * 30))
canvas.alpha_composite(hand('minute', (m + s / 60) * 6))
canvas.alpha_composite(hand('second', s * 6))
canvas.alpha_composite(reflet)

f = DISC_D / (2 * DISC_R)
small = canvas.resize((round(W * f), round(H * f)), Image.LANCZOS)
out = Image.new('RGBA', (SIDE, SIDE), (0, 0, 0, 0))
out.alpha_composite(small, (round(SIDE / 2 - small.width / 2), round(SIDE / 2 - small.height / 2)))
path = os.path.join(RES, 'ic_launcher_3d.png')
out.save(path, optimize=True)
print(path, os.path.getsize(path), 'octets')
