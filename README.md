# Pulse

Lecteur musical (fichiers locaux et YouTube) pour Android et Linux. Logiciel libre sous licence GPL v3 (voir `LICENSE`).

## Android (8.0 ou plus)
Télécharge `pulse.apk` dans la release, ouvre-le sur le téléphone et autorise l'installation.

## Linux
```bash
sudo apt install vlc python3-venv python3-gi
```
Décompresse `pulse-desktop.tar.gz` à un endroit définitif, puis lance `./install.sh`.

L'extension Chrome/Brave (dossier `chrome-extension`) se charge via « Charger l'extension non empaquetée ».

## Bon à savoir
- YouTube n'est pas une API officielle : la lecture peut casser et enfreint probablement leurs conditions d'utilisation. À tes risques.
- Tes écoutes et favoris restent sur ton appareil. La liaison PC ↔ téléphone est désactivée par défaut sur PC.

## Compiler
Android : `cd android && ./gradlew assembleRelease` (JDK 17+, SDK 34).

## Bibliothèques principales
NewPipeExtractor (GPL v3), PyQt6 (GPL v3), mutagen (GPL v2+), python-vlc (LGPL), yt-dlp, ytmusicapi, Media3, Jetpack Compose.
