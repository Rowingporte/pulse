import QtQuick
import QtQuick.Controls
import ".."
import "../components"

PulseMenu {
    id: root
    objectName: "moremenu"
    property var host: null
    readonly property var player: pulse.player

    PulseMenuItem {
        objectName: "moremenu.quality"
        visible: root.player.quality.length > 0
        enabled: false
        text: root.player.quality
    }
    PulseMenuSeparator { visible: root.player.quality.length > 0 }
    PulseMenuItem {
        objectName: "moremenu.dislike"
        text: "👎 Je n'aime pas"
        iconName: "dislike"
        enabled: root.player.hasTrack
        onTriggered: root.player.dislike()
    }
    PulseMenuItem {
        objectName: "moremenu.download"
        visible: root.player.hasTrack && root.player.downloadState !== "local"
        enabled: root.player.downloadState === "none"
        iconName: root.player.downloadState === "done" ? "check" : "download"
        text: root.player.downloadState === "done" ? "✓ Téléchargé"
              : root.player.downloadState === "pending" ? "Téléchargement…" : "⤓ Télécharger"
        onTriggered: root.player.download()
    }
    PulseMenu {
        id: playlists
        title: "Ajouter à une playlist"
        enabled: root.player.hasTrack
        Instantiator {
            model: pulse.playlists
            delegate: PulseMenuItem {
                required property int pid
                required property string name
                text: name
                onTriggered: pulse.actions.addCurrentToPlaylist(pid)
            }
            onObjectAdded: (index, object) => playlists.insertItem(index, object)
            onObjectRemoved: (index, object) => playlists.removeItem(object)
        }
        PulseMenuSeparator {}
        PulseMenuItem {
            objectName: "moremenu.newPlaylist"
            text: "＋ Nouvelle playlist…"
            iconName: "add"
            onTriggered: if (root.host) root.host.askText("Nouvelle playlist", "Nom :", "", name => pulse.actions.newPlaylistWithCurrent(name))
        }
    }
    PulseMenuSeparator {}
    PulseMenuItem {
        objectName: "moremenu.album"
        text: "Voir l'album"
        iconName: "album"
        enabled: root.player.hasTrack
        onTriggered: root.player.openAlbum()
    }
    PulseMenuItem {
        objectName: "moremenu.artist"
        text: "Chercher l'artiste"
        iconName: "search"
        enabled: root.player.hasTrack && root.player.artist.length > 0
        onTriggered: root.player.searchArtist()
    }
}
