import QtQuick
import QtQuick.Controls
import ".."
import "../components"

PulseMenu {
    id: root
    objectName: "albummenu"
    property int row: -1

    function openFor(albumRow, x, y) {
        row = albumRow
        popup(x, y)
    }

    PulseMenuItem {
        objectName: "albummenu.open"
        text: "Ouvrir l'album"
        iconName: "album"
        onTriggered: pulse.library.openAlbum(root.row)
    }
    PulseMenuItem {
        objectName: "albummenu.play"
        text: "▶ Lire l'album"
        iconName: "play"
        onTriggered: pulse.library.playAlbum(root.row)
    }
    PulseMenuItem {
        objectName: "albummenu.download"
        text: "⤓ Télécharger l'album"
        iconName: "download"
        onTriggered: pulse.library.downloadAlbum(root.row)
    }
    PulseMenuSeparator {}
    PulseMenuItem {
        objectName: "albummenu.unlike"
        text: "Retirer l'album des favoris"
        iconName: "heartOutline"
        onTriggered: pulse.library.unlikeAlbum(root.row)
    }
}
