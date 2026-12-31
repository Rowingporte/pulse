import QtQuick
import QtQuick.Controls
import ".."
import "../components"

PulseMenu {
    id: root
    objectName: "sidebar.playlistMenu"
    property int pid: -1
    property var host: null

    function openFor(playlistId, x, y) {
        pid = playlistId
        popup(x, y)
    }

    PulseMenuItem {
        objectName: "sidebar.playlistMenu.download"
        text: "⤓ Télécharger la playlist"
        iconName: "download"
        onTriggered: pulse.downloadPlaylist(root.pid)
    }
    PulseMenuItem {
        objectName: "sidebar.playlistMenu.share"
        text: "Partager…"
        onTriggered: if (root.host) root.host.openShare(root.pid)
    }
    PulseMenuItem {
        objectName: "sidebar.playlistMenu.rename"
        text: "Renommer…"
        onTriggered: {
            const pid = root.pid
            if (root.host)
                root.host.askText("Renommer", "Nouveau nom :", pulse.playlists.nameOf(pid), name => pulse.renamePlaylist(pid, name))
        }
    }
    PulseMenuItem {
        objectName: "sidebar.playlistMenu.delete"
        text: "Supprimer…"
        danger: true
        onTriggered: if (root.host) root.host.deletePlaylist(root.pid)
    }
}
