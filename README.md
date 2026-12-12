<p align="center"><img src="desktop/pulse_desktop/assets/pulse-logo-128.png" alt="Logo Pulse" width="96"></p>
<h1 align="center">Pulse</h1>
<p align="center"><b>Ta musique, sans publicité et sans compte.</b><br>Android, Linux et Windows. Tes fichiers, YouTube, SoundCloud, Bandcamp et Audius au même endroit, tes goûts appris sur ton appareil.</p>
<p align="center"><a href="../../releases/latest"><b>⬇️ Télécharger la dernière version</b></a></p>

<p align="center">
  <img src="docs/android-accueil.png" alt="Accueil Android" width="240">
  <img src="docs/android-recherche.png" alt="Recherche Android" width="240">
  <img src="docs/android-lecteur.png" alt="Lecteur Android" width="240">
</p>

## Ce que fait Pulse

- 🎵 **Écouter** : YouTube sans pub, tes fichiers (MP3, FLAC…), SoundCloud, Audius, Bandcamp. Favoris, playlists, albums likés en entier.
- ⤓ **Hors connexion** : télécharge un titre, un album ou une playlist.
- ♾️ **Radio infinie** : la suite est choisie selon tes goûts du moment, avec 👍 / 👎 et un curseur « connu / nouveau ».
- ♪ **Reconnaître un titre** : Pulse écoute et trouve le morceau, comme Shazam. Les titres reconnus sont gardés dans une liste. Sur Android, une bulle dans l'app ; sur Linux, le micro ou le son de l'ordinateur.
- 🔗 **Partager vers Pulse** : un lien Spotify, Deezer, YouTube, Shazam, SoundCloud ou Bandcamp retrouve le morceau. Les playlists Spotify, Deezer et YouTube s'importent.
- 🎉 **Mode soirée** : tes potes ajoutent des titres en scannant un QR code, sans rien installer. La playlist de la soirée se partage le lendemain.
- 🔊 **Plusieurs enceintes** (Linux) : Bluetooth et casque en même temps, volume et retard par sortie.
- 📱 + 💻 **Téléphone et PC** : télécommande et synchronisation sur le même Wi-Fi, sauvegarde en un fichier.

<p align="center">
  <img src="docs/pc-violet.png" alt="Pulse sur Linux, thème violet" width="49%">
  <img src="docs/pc-noir-blanc.png" alt="Pulse sur Linux, thème noir et blanc" width="49%">
</p>

## Installation

- **Android (8.0 ou plus)** : télécharge `pulse.apk` depuis la [dernière version](../../releases/latest) et ouvre-le.
- **Windows 10/11 (bêta)** : lance `Pulse-Setup.exe`. Le programme n'est pas signé : clique sur **Informations complémentaires**, puis **Exécuter quand même**. Pas encore de reconnaissance de titre, de touches multimédia ni de multi-enceintes.
- **Linux** : `sudo apt install vlc python3-venv python3-gi`, décompresse `pulse-desktop.tar.gz` puis lance `./install.sh`.

Pour mettre à jour, installe la nouvelle version par-dessus : favoris et playlists sont conservés. Sur Linux, remplace le dossier puis relance `./install.sh`.

## Vie privée

Pas de compte, pas de serveur Pulse, pas de statistiques. Tes données restent sur tes appareils. Seules les recherches, la musique en ligne et les liens que tu partages passent par les services concernés. La reconnaissance de titre envoie une empreinte sonore à Shazam, uniquement quand tu la lances.

## À savoir

- Les accès à YouTube et à Shazam ne sont pas officiels : ils peuvent cesser de marcher, à tes risques.
- Interface en français.
- Logiciel libre sous [GPL v3](LICENSE), basé sur NewPipeExtractor, Media3, Jetpack Compose, PyQt6, VLC, yt-dlp, ytmusicapi, mutagen, ZXing et segno.
