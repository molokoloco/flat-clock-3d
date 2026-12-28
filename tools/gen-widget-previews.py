"""
Aperçus des widgets « un modèle » dans la liste du lanceur : drawable-nodpi/widget_modele_<id>_v<n>.webp.

Source : les planches du vrai moteur, une par modèle (800 x 866), sorties du téléphone par PlancheMain (build debug) :

    python tools/gen-widget-previews.py <dossier des planches>

La montre occupe 65 % du cadre, comme clock3d_preview_v4.png. Le lanceur garde les images en cache par
nom : changer le suffixe _vN (VERSIONS et res/xml/widget_modele_*.xml) quand un modèle change d'allure. Seuls les modèles
dont la planche est dans le dossier sont refaits.
"""
import sys
from pathlib import Path
from PIL import Image

RES = Path(__file__).resolve().parent.parent / "app/src/main/res/drawable-nodpi"
MODELES = {"2013": "2013", "julien": "julien", "noir-et-blanc": "mono", "gare": "gare", "classique": "classique",
           "minimal": "minimal"}
VERSIONS = {"julien": 2}     # 1 pour les autres ; Julien v2 : trotteuse rouge (28/12/2026)
CADRE, MONTRE = (611, 662), (397, 430)

for source, nom in MODELES.items():
    planche = Path(sys.argv[1]) / f"{source}.png"
    if not planche.exists():
        continue
    im = Image.open(planche).convert("RGBA").resize(MONTRE, Image.LANCZOS)
    out = Image.new("RGBA", CADRE)
    out.paste(im, ((CADRE[0] - MONTRE[0]) // 2, (CADRE[1] - MONTRE[1]) // 2))
    f = RES / f"widget_modele_{nom}_v{VERSIONS.get(nom, 1)}.webp"
    out.save(f, "WEBP", quality=90, method=6)
    print(f.name, f.stat().st_size)
