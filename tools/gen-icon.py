"""
Icône « Flat Clock 3D » : la montre 2013 sans date, à 10:08:37 (pose classique des horlogers), qui remplit le rond.

Entrée : tools/icone-rendu.png, la montre entière dessinée par le moteur (FlatClockRenderer.renderStill, 800 x 866, ombre
comprise, axe au centre). Pour la refaire, sans installer l'APK, par PlancheMain (build debug), avec les arguments : <dossier> 'icone=
    #026873,translucide,assortie,orbitron,12,non,100'

Sorties :
- res/drawable-nodpi/ic_launcher_3d.png : calque avant de l'icône adaptative, 108 dp en xxxhdpi (432 px) ;
- icone-512.png, à la racine (non versionnée) : icône de la fiche Google Play, les 72 dp visibles de la norme, sans transparence.

Disque de 67 dp : le lanceur HyperOS montre un cercle d'environ 66,5 dp, donc la montre et rien d'autre. Les lanceurs qui montrent 72 dp voient autour un anneau de la couleur
icon_ground, turquoise comme le bord du cadran, avec l'ombre de la montre.

Usage : python tools/gen-icon.py
"""
import os
import re

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.join(HERE, '..')
RES = os.path.join(ROOT, 'app', 'src', 'main', 'res')
DISC_D = 67                         # dp
SIDE = 108                          # dp, calque entier d'une icône adaptative
SHOWN = 72                          # dp montrés par la norme
PX = 4                              # px par dp en xxxhdpi

render = Image.open(os.path.join(HERE, 'icone-rendu.png')).convert('RGBA')
disc = 260 * render.width / 266     # diamètre du disque dans le rendu : 260 px CSS sur une boîte de 266
with open(os.path.join(RES, 'values', 'colors.xml'), encoding='utf-8') as f:
    ground = re.search(r'name="icon_ground">(#[0-9A-Fa-f]{6})<', f.read()).group(1)


def watch(side, px_per_dp):
    """La montre, axe au centre d'un carré transparent de [side] px."""
    f = DISC_D * px_per_dp / disc
    small = render.resize((round(render.width * f), round(render.height * f)), Image.LANCZOS)
    out = Image.new('RGBA', (side, side), (0, 0, 0, 0))
    out.paste(small, (round((side - small.width) / 2), round((side - small.height) / 2)))
    return out


def save(img, path):
    img.save(path, optimize=True)
    print(os.path.relpath(path, ROOT), img.size, img.mode, os.path.getsize(path), 'octets')


save(watch(SIDE * PX, PX), os.path.join(RES, 'drawable-nodpi', 'ic_launcher_3d.png'))
play = Image.new('RGBA', (512, 512), ground)
play.alpha_composite(watch(512, 512 / SHOWN))
save(play, os.path.join(ROOT, 'icone-512.png'))
