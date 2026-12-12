<p align="center"><img src="desktop/pulse_desktop/assets/pulse-logo-128.png" alt="Logo Pulse" width="96"></p>
<h1 align="center">Pulse</h1>
<p align="center"><b>Ta musique, sans publicité et sans compte.</b><br>Un lecteur pour Android, Windows et Linux qui réunit tes fichiers et YouTube, et apprend tes goûts sur ton appareil.</p>
<p align="center"><a href="../../releases/latest"><b>⬇️ Télécharger la dernière version</b></a></p>

<p align="center">
  <img src="docs/android-accueil.png" alt="Accueil Android" width="240">
  <img src="docs/android-recherche.png" alt="Recherche Android" width="240">
  <img src="docs/android-lecteur.png" alt="Lecteur Android" width="240">
</p>

## Ce que fait Pulse

### 🎵 Écouter
- Recherche et lecture YouTube sans publicité ni compte
- Tes fichiers locaux (MP3, FLAC, AAC, OGG…)
- Si un titre existe chez toi, ta version locale passe avant celle de YouTube
- File d'attente, aléatoire, répétition, fondu entre les titres
- Hors connexion : télécharge un titre ou une liste, à la demande (Android et PC)
- Favoris, playlists, historique
- Like d'un album entier depuis sa page, et liste des albums dans les favoris
- Partager vers Pulse : un lien Spotify, Deezer, YouTube, Shazam, SoundCloud ou Bandcamp partagé depuis une autre appli (ou collé dans la recherche sur PC) retrouve le morceau
- Import de playlists Spotify, Deezer et YouTube (sur Spotify, jusqu'à environ 100 titres)
- Liste des titres reconnus
- ♪ Reconnaître un titre : Pulse écoute (micro, ou son de l'ordinateur sur Linux), trouve le titre et propose de le lire ou de l'ajouter aux favoris
- Sur Android, une bulle animée (le logo Pulse) dans l'app pour reconnaître le titre qui passe, et une notification avec un bouton qui reste 10 minutes après usage pour réessayer depuis une autre appli (à activer dans les réglages)

### ♾️ Découvrir
- **Radio infinie** : quand la file se termine, Pulse enchaîne selon tes goûts du moment
- Réglage de la part de nouveautés : connu, équilibré ou nouveau
- 👍 / 👎 pour corriger le tir, et un bouton pour régénérer la suite
- Mix du jour, découvertes, titres à redécouvrir
- Les recommandations sont calculées sur ton appareil

### 🎉 Mode soirée (Android et PC)
- Un QR code s'affiche : tes potes ajoutent des titres depuis le navigateur de leur téléphone, sans rien installer
- Chacun son tour, et tu peux retirer un titre
- Sans demande, la suite est tirée des titres de la soirée, pas de tes goûts
- La playlist de la soirée est gardée et se partage le lendemain (liens, page web)
- Fonctionne uniquement sur le même Wi-Fi (ou le partage de connexion du téléphone)

### 🔊 Plusieurs enceintes (PC)
- Jouer en même temps sur plusieurs sorties : casque filaire, écouteurs et enceintes Bluetooth
- Un volume et un retard réglables par sortie

### 🎨 À ton goût
- Deux thèmes : **Violet** et **Noir & blanc**
- Sauvegarde et restauration en un fichier, compatible entre téléphone et PC

### 📱 + 💻 Téléphone et PC ensemble (même Wi-Fi)
- Télécommande du PC depuis le téléphone
- Synchronisation des favoris, playlists et historique
- Appairage par code, liaison chiffrée

## Les plus de chaque version

| Android | Linux |
|---|---|
| Lecture écran éteint, notification média | Pause automatique quand une autre appli joue du son, puis reprise |
| Boutons du casque : 1 appui lecture/pause, 2 suivant, 3 précédent | Volume baissé pendant les appels |
| Normalisation ReplayGain des fichiers | Normalisation du volume des fichiers locaux |
| Import et scan de la musique du téléphone | Touches multimédia, pause au verrouillage ou si le casque se débranche |
| | Recherche Audius et SoundCloud, liens Bandcamp |
| | Page album du titre en cours |
| | Extension Chrome/Brave : ajouter une vidéo YouTube aux favoris |

<p align="center">
  <img src="docs/pc-violet.png" alt="Pulse sur Linux, thème violet" width="49%">
  <img src="docs/pc-noir-blanc.png" alt="Pulse sur Linux, thème noir et blanc" width="49%">
</p>

## Installation

### Android (8.0 ou plus)
1. Sur le téléphone, ouvre la [dernière release](../../releases/latest) et télécharge `pulse.apk`.
2. Ouvre le fichier et autorise l'installation depuis ton navigateur.

### Windows 10 ou 11 (version bêta)
Télécharge `Pulse-Setup.exe` et lance-le : l'installation se fait sans droits administrateur. Windows affichera « Windows a protégé votre ordinateur » parce que le programme n'est pas signé : clique sur **Informations complémentaires**, puis **Exécuter quand même**.

Sur Windows, les touches multimédia, la pause automatique quand une autre appli joue, la pause si le casque est débranché et les enceintes multiples et la reconnaissance de titre ne sont pas encore disponibles. Le reste fonctionne comme sur Linux.

### Linux (testé sur base Ubuntu)
```bash
sudo apt install vlc python3-venv python3-gi
```
Télécharge `pulse-desktop.tar.gz`, décompresse-le à son emplacement définitif, puis :
```bash
./install.sh
```
Pulse apparaît dans le menu des applications.

### Mettre à jour
Android : installe le nouvel APK par-dessus l'ancien, sans désinstaller. Windows : relance `Pulse-Setup.exe`. Linux : remplace le dossier `pulse-desktop` puis relance `./install.sh`. Tes favoris et playlists sont conservés.

### Extension navigateur (facultative)
Télécharge le code du dépôt, ouvre `chrome://extensions`, active le mode développeur et charge le dossier `chrome-extension` avec « Charger l'extension non empaquetée ».

## Vie privée
Pas de compte, pas de serveur Pulse, pas de statistiques envoyées : favoris, playlists et historique restent sur tes appareils. Les recherches et la musique en ligne passent bien sûr par les services concernés (YouTube, Audius, SoundCloud…). La liaison avec le téléphone est désactivée par défaut sur PC. La seule fonction qui envoie du son hors de ton appareil est « Reconnaître un titre » : une empreinte de quelques secondes part vers Shazam, seulement quand tu le demandes et après ton accord. Partager ou importer un lien Spotify ou Deezer lit uniquement la page publique de ce lien.

## À savoir
- L'accès à Shazam (reconnaissance de titre) n'est pas officiel non plus : il peut cesser de marcher.
- L'accès à YouTube n'est pas officiel. Il enfreint probablement les conditions de YouTube, peut cesser de marcher du jour au lendemain, et certains titres restent indisponibles. À tes risques.
- Sur PC, un titre YouTube peut mettre quelques secondes à démarrer.
- Interface en français.
- Au premier lancement, un accueil propose le thème, l’import de ta musique et la liaison téléphone ↔ PC.

## Pour les curieux
Compiler Android (JDK 17+, SDK 34) : `cd android && ./gradlew assembleRelease`. L'installateur Windows est compilé par GitHub Actions (`.github/workflows/windows.yml`).

Pulse est un logiciel libre sous [GPL v3](LICENSE). Il s'appuie sur NewPipeExtractor, ZXing, segno, Media3, Jetpack Compose, PyQt6, VLC, yt-dlp, ytmusicapi et mutagen.
