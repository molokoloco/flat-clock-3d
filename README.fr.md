# Flat Clock 3D 3.7

[![Android 12 et plus](https://img.shields.io/badge/Android-12%2B-3DDC84?logo=android&logoColor=white)](https://play.google.com/store/apps/details?id=fr.julienweb.horloge "Android 12 et plus : Flat Clock 3D sur Google Play")
[![Kotlin 2.1](https://img.shields.io/badge/Kotlin-2.1-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org "Kotlin 2.1 : site officiel du langage")
[![Compilation](https://github.com/molokoloco/flat-clock-3d/actions/workflows/build.yml/badge.svg)](https://github.com/molokoloco/flat-clock-3d/actions/workflows/build.yml "Compilation : exécutions GitHub Actions de ce dépôt")
[![Licence : MIT](https://img.shields.io/badge/licence-MIT-green)](LICENSE "Licence : MIT, texte complet")
[![Fait par JulienWeb.fr](https://img.shields.io/badge/fait%20par-JulienWeb.fr-5A4095)](https://julienweb.fr "Fait par JulienWeb.fr : le site de l'auteur")

[English version](README.md "English version: this page in English")

![Trois montres dessinées par l'appli : Gare, 2013 et Classique](images/flat-clock-3d.jpg "Gare, 2013 et Classique, dessinées par le moteur de l'appli")

> **Une horloge en 3D qui penche avec le téléphone.** Fond d'écran animé et widgets d'accueil pour Android, en Kotlin,
> sans OpenGL, sans bibliothèque tierce et sans permission.

> **L'article sur JulienWeb.fr** : [julienweb.fr/flat-clock-3d](https://julienweb.fr/flat-clock-3d/ "julienweb.fr/flat-clock-3d : l'histoire de l'appli")

| | |
|---|---|
| **Fond d'écran animé** | La montre suit l'inclinaison du téléphone, sur l'accueil, le verrouillage ou les deux |
| **Widgets** | Un par modèle, chacun avec ses réglages, et un qui reprend la montre du fond animé. La trotteuse tourne. |
| **Six modèles** | 2013, Julien, Noir et blanc, Gare, Classique, Minimal |
| **Réglages** | Couleur du cadran, chiffres, 12 ou 24 heures, cinq polices, aiguilles, trotteuse, date, verre, brillance, force du mouvement 3D |
| **Placement** | Une place, une taille et une image de fond par écran, réglées au doigt dans un aperçu |
| **Mes montres** | Garder ses réglages sous un nom, les exporter dans un fichier, les reprendre sur un autre téléphone |
| **Vie privée** | Aucune permission, pas d'accès à Internet, ni publicité ni traceur ([règles de confidentialité](https://julienweb.fr/demo/horloge-3d-android-d1b7sd/confidentialite/ "Règles de confidentialité : page sur julienweb.fr")) |

**Technique** : Kotlin · vues XML · Canvas Android · sans AndroidX · Gradle 8 · `minSdk` 31 · `targetSdk` 36

L'interface de l'appli et les commentaires du code sont en français.

---

### Installer

**[Flat Clock 3D sur Google Play](https://play.google.com/store/apps/details?id=fr.julienweb.horloge "Flat Clock 3D sur Google Play : installer l'appli")**, gratuit, Android 12 ou plus récent.

La version 3.7, celle de ce dépôt, date du 31 décembre 2026. L'APK signé de chaque version depuis la 2.1 est dans les
[releases](https://github.com/molokoloco/flat-clock-3d/releases "Releases : APK signé de chaque version sur GitHub") ; Google Play reçoit chaque nouvelle version après
l'examen de Google.

La suite est dans le [tutoriel pas à pas](https://julienweb.fr/demo/horloge-3d-android-d1b7sd/tutoriel/ "Tutoriel pas à pas : page sur julienweb.fr, avec captures"), avec des captures. En bref :

1. **Le plus rapide** : appui long sur un endroit vide de l'accueil, **Widgets**, **Flat Clock 3D**, choisir un modèle.
2. **En 3D** : ouvrir l'appli et poser le fond animé sur l'accueil, le verrouillage ou les deux.
3. Poser le widget invisible sur la montre animée : un toucher y ouvre les alarmes.

---

### Captures

Les six modèles, dessinés par le moteur de l'appli :

![Les six modèles : 2013, Julien, Noir et blanc, Gare, Classique, Minimal](images/models.jpg "Les six modèles")

La même montre, téléphone de face, puis penché :

![La montre 2013 de face, puis penchée](images/tilt.jpg "De face, puis penchée")

Réglages et tutoriel :

![Modèles, réglages du cadran et tutoriel](images/settings.jpg "Modèles, réglages du cadran et tutoriel")

Vidéo :

[![Flat Clock 3D sur YouTube](images/youtube.jpg)](https://www.youtube.com/watch?v=i0Cu_cX1sX8 "Flat Clock 3D sur YouTube : voir la vidéo")

---

### Compiler

Il faut le JDK 17 et le SDK Android (plateforme 36). Android Studio est facultatif.

```bash
git clone https://github.com/molokoloco/flat-clock-3d.git
cd flat-clock-3d
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

Si Gradle ne trouve pas le SDK, définir `ANDROID_HOME`, ou créer un fichier `local.properties` à la racine :

```properties
sdk.dir=/chemin/vers/Android/Sdk
# Facultatif : envoyer les dossiers de compilation ailleurs, utile quand le projet est dans un dossier synchronisé
build.root=/chemin/vers/builds
```

**Version release.** `./gradlew assembleRelease` donne un APK non signé. Pour le signer avec sa propre clé, créer
`signing/keystore.properties` avec `storeFile` (un fichier du dossier `signing/`), `storePassword`, `keyAlias` et
`keyPassword`. Git ignore ce dossier.

Un APK compilé soi-même n'a pas la signature de celui de Google Play : désinstaller d'abord ce dernier. Pour publier
sa propre version, changer l'`applicationId`, le nom et l'icône (voir [Licence](#licence "Licence : section de cette page")).

---

### Structure du projet

```
app/src/main/java/fr/julienweb/horloge/
  MainActivity.kt        écran des réglages
  GuideActivity.kt       tutoriel dans l'appli
  ClockStyle.kt          la montre : réglages, six modèles, place sur chaque écran
  wallpaper/
    FlatClockRenderer.kt le moteur 3D : ombre, tranche, cadran, verre
    M4.kt                matrices 4x4 qui suivent les transformations CSS
    TiltModel.kt         de la gravité à l'angle de la montre, sans code Android
    TiltTracker.kt       accéléromètre
    FlatClockWallpaperService.kt   fond animé : images, écrans, réveil
  widget3d/              widgets d'accueil
  settings/              aperçu en direct, montres enregistrées, fonds du téléphone
app/src/debug/           outils de contrôle : images, films et mouvements
tools/                   scripts qui dessinent l'icône, les aiguilles et les aperçus des widgets
licenses/                licences des polices et de l'icône réveil
```

---

### Comment marche la 3D

L'appli reprend [flatClock3d](https://github.com/molokoloco/flatClock3d "flatClock3d : l'original de 2013 sur GitHub"), une horloge en jQuery et CSS3 de 2013. Il n'y a ni scène 3D ni maillage : quelques
calques plats, placés dans l'espace comme le CSS les placerait.

**1. Les matrices du CSS, en Kotlin.** `M4` réécrit `translate3d`, `rotateX`, `rotateY`, `scale` et `perspective` en
matrices 4x4. Les cotes restent en pixels CSS de l'original : un cadran de 260 px vu à 700 px.

**2. Une homographie par calque.** Un calque plat vu en perspective est un quadrilatère. Le moteur projette ses quatre
coins, `Matrix.setPolyToPoly` trouve la matrice qui correspond, et `Canvas.drawBitmap` fait le reste. Pour un plan, le
résultat est exact.

```kotlin
private fun rotator(rx: Double, ry: Double) =
    M4.mul(perspective(), M4.around(HALF, HALF, M4.mul(M4.rx(rx), M4.ry(ry))))
```

**3. Quatre calques, du fond vers l'avant.** L'ombre, 400 px derrière le cadran. La tranche de la montre, en 50
facettes : celles qui tournent le dos sont sautées. Le cadran. Le verre, 1 px devant, dont le reflet glisse quand la
montre tourne.

**4. Un cadran peint une fois par seconde.** Chiffres, aiguilles et date vont dans un bitmap. Pendant que la montre
bouge, seules les matrices changent.

**5. Un ressort amorti.** `TiltModel` lisse la gravité lue par l'accéléromètre, et laisse un ressort la
rattraper. À 100 % de force, la montre prend 60 % de l'inclinaison du téléphone et s'arrête à 20°. À 200 %, elle
amplifie l'inclinaison 1,5 fois et s'arrête à 29°. La montre revient ensuite
lentement de face, quelle que soit la façon de tenir le téléphone.

**6. Dessiner le moins possible.** Fond caché : capteur coupé, aucune image. Montre au repos : une image par seconde.
Montre en mouvement : une par rafraîchissement de l'écran. Une zone morte de 0,4° évite que le bruit du capteur
relance l'animation sans fin.

Un widget ne peut pas jouer d'animation. Le même moteur y dessine une montre fixe, et l'`AnalogClock` d'Android fait
tourner les aiguilles, trotteuse comprise.

---

### Dépannage

| Problème | Solution |
|---|---|
| Le fond animé n'est pas dans les fonds d'écran du téléphone (Xiaomi, Redmi, POCO) | HyperOS ne liste pas les fonds animés des autres applis : passer par le bouton de Flat Clock 3D |
| La montre ne bouge pas | Vérifier la force du mouvement 3D dans les réglages : à 0, le capteur est coupé. Les widgets ne penchent jamais. |
| `SDK location not found` | Définir `ANDROID_HOME` ou `sdk.dir`, voir [Compiler](#compiler "Compiler : section de cette page") |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | Désinstaller la version de Google Play : la clé de signature est différente |
| `Unable to delete directory` pendant la compilation | Le projet est dans un dossier synchronisé : définir `build.root` |

---

### Versions

Chaque version depuis la 2.1 a son commit et son étiquette (`v2.1` à `v3.7`). Le détail est dans
[CHANGELOG.md](CHANGELOG.md "CHANGELOG.md : ce qui change dans chaque version").

Bugs et idées : [ouvrir un ticket](https://github.com/molokoloco/flat-clock-3d/issues "Ouvrir un ticket : issues de ce dépôt"), en français ou en anglais.

---

### Licence

Le code est sous [licence MIT](LICENSE "Licence MIT : texte complet"). Elle ne couvre **pas** les noms Flat Clock 3D et JulienWeb, l'icône de l'appli,
les images ni les captures. Les polices sont sous SIL Open Font License, une icône sous Apache 2.0. Le détail est dans [NOTICE.md](NOTICE.md "NOTICE.md : ce que la licence MIT ne couvre pas, en anglais") (en anglais).

---

### Auteur

**Julien Guézennec**, développeur web indépendant depuis 1998, consultant IA, Pantin (93).
Activateur **France Num** certifié.

[JulienWeb.fr](https://julienweb.fr "JulienWeb.fr : le site de l'auteur") crée des sites WordPress, des boutiques en ligne et des outils sur mesure, et s'occupe de référencement
local, de publicité en ligne et de formation au numérique pour les artisans, les indépendants et les petites
entreprises.

Besoin d'une appli Android ou d'un outil sur mesure ? [julienweb.fr/contact](https://julienweb.fr/contact "julienweb.fr/contact : écrire à Julien")

Aussi sur GitHub : [Lead Scraper Pro](https://github.com/molokoloco/lead-scraper-pro "Lead Scraper Pro : outil de prospection B2B sur GitHub") · [flatClock3d, l'original de 2013](https://github.com/molokoloco/flatClock3d "flatClock3d, l'original de 2013 sur GitHub")

---

<sub>Fait à Pantin (93) · © 2026 Julien Guézennec, JulienWeb.fr</sub>
