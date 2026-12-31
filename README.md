<p align="center"><img src="desktop/pulse_desktop/assets/pulse-logo-128.png" alt="Logo Pulse" width="96"></p>
<h1 align="center">Pulse</h1>
<p align="center"><b>Ta musique, sans publicité et sans compte.</b><br>Android, Linux et Windows. Tes fichiers, YouTube, SoundCloud, Bandcamp et Audius au même endroit, tes goûts appris sur ton appareil.</p>
<p align="center"><a href="../../releases/latest"><b>⬇️ Télécharger la dernière version</b></a></p>

<p align="center">
  <img src="docs/android-accueil.png" alt="Accueil Android" width="200">
  <img src="docs/android-lecteur.png" alt="Lecteur Android" width="200">
  <img src="docs/android-recherche.png" alt="Recherche Android" width="200">
  <img src="docs/android-bibliotheque.png" alt="Bibliothèque Android" width="200">
</p>

## Nouveau dans la 2.0

- 🎨 **Nouvelle interface** sur Android et Linux : grande pochette nette fondue dans son propre flou, couleurs qui suivent la pochette du morceau en cours, mini-lecteur flottant, file d'attente dans le lecteur.
- ♪ **Shazam partout** : un bouton sur chaque écran pour reconnaître le titre qui passe.
- 🔋 **Économe en batterie** : plus aucune animation ni calcul quand la musique est en pause ou l'appli en arrière-plan.
- ⬆️ **Mises à jour intégrées** : Pulse te prévient quand une nouvelle version sort et la télécharge pour toi.

## Ce que fait Pulse

- 🎵 **Écouter** : YouTube sans pub, tes fichiers (MP3, FLAC…), SoundCloud, Audius, Bandcamp. Favoris, playlists, albums likés en entier.
- ⤓ **Hors connexion** : télécharge un titre, un album ou une playlist.
- ♾️ **Radio infinie** : la suite est choisie selon tes goûts du moment. ♥ pour « plus comme ça », 👎 pour passer et éviter.
- ♪ **Reconnaître un titre** : Pulse écoute et trouve le morceau. Les titres reconnus sont gardés dans l'historique. Sur Android, une bulle dans l'app ; sur Linux, le micro ou le son de l'ordinateur.
- 🔗 **Partager vers Pulse** : un lien Spotify, Deezer, YouTube, Shazam, SoundCloud ou Bandcamp retrouve le morceau. Les playlists Spotify, Deezer et YouTube s'importent.
- 🎉 **Mode soirée** : tes potes ajoutent des titres en scannant un QR code, sans rien installer. La playlist de la soirée se partage le lendemain.
- 🔊 **Plusieurs enceintes** (Linux) : Bluetooth et casque en même temps, volume et retard par sortie.
- 📱 + 💻 **Téléphone et PC** : télécommande, « Lire sur le PC » depuis le téléphone et synchronisation sur le même Wi-Fi, sauvegarde en un fichier.

<p align="center">
  <img src="docs/pc-accueil.png" alt="Pulse sur Linux, accueil" width="49%">
  <img src="docs/pc-lecture.png" alt="Pulse sur Linux, écran En lecture" width="49%">
</p>

## Installation

- **Android (8.0 ou plus)** : télécharge `pulse.apk` depuis la [dernière version](../../releases/latest) et ouvre-le.
- **Linux** : `sudo apt install vlc python3-venv python3-gi`, décompresse `pulse-desktop.tar.gz` puis lance `./install.sh`.
- **Windows 10/11 (bêta)** : la 2.0 arrive bientôt. En attendant, `Pulse-Setup.exe` de la [version 0.1.9](../../releases/tag/v0.1.9). Le programme n'est pas signé : clique sur **Informations complémentaires**, puis **Exécuter quand même**.

**Mettre à jour** : à partir de la 2.0, Pulse le propose tout seul. Depuis une version plus ancienne, installe la nouvelle par-dessus : favoris, playlists, historique et titres téléchargés sont conservés. Sur Linux, remplace le dossier puis relance `./install.sh`.

## Vie privée

Pas de compte, pas de serveur Pulse, pas de statistiques. Tes données restent sur tes appareils. Seules les recherches, la musique en ligne et les liens que tu partages passent par les services concernés. La reconnaissance de titre envoie une empreinte sonore à Shazam, uniquement quand tu la lances. La recherche de mise à jour interroge GitHub au plus une fois par jour, sans rien envoyer d'autre ; elle se coupe dans les réglages.

## À savoir

- Les accès à YouTube et à Shazam ne sont pas officiels : ils peuvent cesser de marcher, à tes risques.
- Interface en français.
- Logiciel libre sous [GPL v3](LICENSE), basé sur NewPipeExtractor, Media3, Jetpack Compose, PyQt6, Qt Quick, VLC, yt-dlp, ytmusicapi, mutagen, ZXing et segno.
