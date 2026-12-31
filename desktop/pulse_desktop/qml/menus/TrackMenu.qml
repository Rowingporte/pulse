import QtQuick
import QtQuick.Controls
import ".."
import "../components"

PulseMenu {
    id: root
    objectName: "trackmenu"
    property QtObject model: null
    property int row: -1
    property var info: ({})
    readonly property bool valid: info.valid === true
    readonly property bool placeholder: valid && info.isPlaceholder === true
    readonly property bool album: valid && info.isAlbum === true
    readonly property bool track: valid && !placeholder && !album
    readonly property string view: info.viewKind || ""

    function openFor(listModel, rowIndex, x, y) {
        model = listModel
        row = rowIndex
        info = pulse.actions.menuState(listModel, rowIndex)
        if (!valid)
            return
        if (album) {
            pulse.nav.go("fav_album", [info.artist, info.title])
            return
        }
        if (placeholder) {
            placeholderMenu.popup(x, y)
            return
        }
        popup(x, y)
    }

    property PulseMenu placeholderMenu: PulseMenu {
        objectName: "trackmenu.placeholder"
        parent: root.parent
        PulseMenuItem {
            objectName: "trackmenu.searchPlaceholder"
            text: "Chercher « " + (root.info.artist || "") + " — " + (root.info.title || "") + " »"
            iconName: "search"
            onTriggered: pulse.actions.searchPlaceholder(root.model, root.row)
        }
    }

    function dialogs() {
        return ApplicationWindow.window ? ApplicationWindow.window.dialogs : null
    }

    PulseMenuItem {
        objectName: "trackmenu.play"
        visible: root.track
        text: "Lire"
        iconName: "play"
        onTriggered: pulse.actions.activate(root.model, root.row)
    }
    PulseMenuItem {
        objectName: "trackmenu.playNext"
        visible: root.track
        text: "Lire ensuite"
        iconName: "next"
        onTriggered: pulse.actions.playNext(root.model, root.row)
    }
    PulseMenuItem {
        objectName: "trackmenu.enqueue"
        visible: root.track
        text: "Ajouter à la file d'attente"
        iconName: "queue"
        onTriggered: pulse.actions.enqueue(root.model, root.row)
    }
    PulseMenuSeparator { visible: root.track }
    PulseMenuItem {
        objectName: "trackmenu.fav"
        visible: root.track
        text: root.info.isFav ? "Retirer des favoris" : "Ajouter aux favoris"
        iconName: root.info.isFav ? "heart" : "heartOutline"
        onTriggered: pulse.actions.toggleFav(root.model, root.row)
    }

    PulseMenu {
        id: recommendations
        title: "Recommandations"
        PulseMenuItem {
            objectName: "trackmenu.dislike"
            text: "👎 Je n'aime pas"
            iconName: "dislike"
            enabled: (root.info.feedback || 0) >= 0
            onTriggered: pulse.actions.feedback(root.model, root.row, -1)
        }
        PulseMenuItem {
            objectName: "trackmenu.clearFeedback"
            text: "Retirer l'avis"
            enabled: (root.info.feedback || 0) !== 0
            onTriggered: pulse.actions.feedback(root.model, root.row, 0)
        }
    }

    PulseMenuItem {
        objectName: "trackmenu.searchArtist"
        visible: root.track && (root.info.artist || "").length > 0
        text: "Chercher « " + (root.info.artist || "") + " » (local + YouTube)"
        iconName: "search"
        onTriggered: pulse.actions.searchArtist(root.model, root.row)
    }
    PulseMenuItem {
        objectName: "trackmenu.filterArtist"
        visible: root.track && root.info.inListView === true && (root.info.artist || "").length > 0
        text: "Cet artiste dans cette liste"
        onTriggered: pulse.actions.filterArtist(root.model, root.row)
    }
    PulseMenuSeparator { visible: root.track }
    PulseMenuItem {
        objectName: "trackmenu.download"
        visible: root.track && !root.info.isLocal && !root.info.downloaded
        text: "⤓ Télécharger"
        iconName: "download"
        onTriggered: pulse.actions.download(root.model, [root.row])
    }
    PulseMenuItem {
        objectName: "trackmenu.freeSpace"
        visible: root.track && !root.info.isLocal && root.info.downloaded === true
        text: "Libérer l'espace"
        onTriggered: pulse.actions.deleteDownloads(root.model, [root.row])
    }
    PulseMenuItem {
        objectName: "trackmenu.downloadAll"
        visible: root.track && (root.view === "favorites" || root.view === "playlist")
        text: "⤓ Télécharger toute la liste"
        onTriggered: pulse.actions.downloadAll(root.model)
    }

    PulseMenu {
        id: playlistMenu
        title: "Ajouter à une playlist"
        Instantiator {
            model: pulse.playlists
            delegate: PulseMenuItem {
                required property int pid
                required property string name
                text: name
                onTriggered: pulse.actions.addToPlaylist(root.model, root.row, pid)
            }
            onObjectAdded: (index, object) => playlistMenu.insertItem(index, object)
            onObjectRemoved: (index, object) => playlistMenu.removeItem(object)
        }
        PulseMenuSeparator {}
        PulseMenuItem {
            objectName: "trackmenu.newPlaylist"
            text: "＋ Nouvelle playlist…"
            iconName: "add"
            onTriggered: {
                const host = root.dialogs()
                const model = root.model, row = root.row
                if (host)
                    host.askText("Nouvelle playlist", "Nom :", "", name => pulse.actions.newPlaylistWith(model, row, name))
            }
        }
    }

    PulseMenuSeparator { visible: root.track && (root.view === "playlist" || root.view === "library") }
    PulseMenuItem {
        objectName: "trackmenu.remove"
        visible: root.track && (root.view === "playlist" || root.view === "library")
        text: "Retirer"
        onTriggered: {
            if (root.view === "playlist")
                pulse.library.removeFromPlaylist([root.row])
            else
                pulse.library.removeFromLibrary(root.row)
        }
    }
    PulseMenuItem {
        objectName: "trackmenu.sharePlaylist"
        visible: root.track && root.view === "playlist"
        text: "Partager la playlist…"
        onTriggered: { const host = root.dialogs(); if (host) host.openShare(root.info.playlistId) }
    }
    PulseMenuItem {
        objectName: "trackmenu.renamePlaylist"
        visible: root.track && root.view === "playlist"
        text: "Renommer la playlist…"
        onTriggered: {
            const host = root.dialogs(), pid = root.info.playlistId
            if (host)
                host.askText("Renommer", "Nouveau nom :", pulse.playlists.nameOf(pid), name => pulse.renamePlaylist(pid, name))
        }
    }
    PulseMenuItem {
        objectName: "trackmenu.deletePlaylist"
        visible: root.track && root.view === "playlist"
        text: "Supprimer la playlist…"
        danger: true
        onTriggered: { const host = root.dialogs(); if (host) host.deletePlaylist(root.info.playlistId) }
    }
}
