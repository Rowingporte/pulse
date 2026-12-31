import QtQuick
import QtQuick.Controls
import ".."
import "../components"

PulseMenu {
    id: root
    objectName: "multiselectmenu"
    property QtObject model: null
    property var rows: []
    property var info: ({})
    readonly property string view: info.viewKind || ""

    function openFor(listModel, x, y) {
        model = listModel
        rows = listModel ? listModel.selectedRows() : []
        info = pulse.actions.selectionInfo(listModel)
        popup(x, y)
    }

    PulseMenuItem {
        objectName: "multiselectmenu.download"
        text: "⤓ Télécharger (" + (root.info.toDownload || 0) + ")"
        iconName: "download"
        enabled: (root.info.toDownload || 0) > 0
        onTriggered: pulse.actions.download(root.model, root.rows)
    }
    PulseMenuItem {
        objectName: "multiselectmenu.freeSpace"
        text: "Libérer l'espace (" + (root.info.saved || 0) + ")"
        enabled: (root.info.saved || 0) > 0
        onTriggered: pulse.actions.deleteDownloads(root.model, root.rows)
    }
    PulseMenuSeparator { visible: root.view === "favorites" || root.view === "playlist" }
    PulseMenuItem {
        objectName: "multiselectmenu.unfavorite"
        visible: root.view === "favorites"
        text: "Retirer des favoris (" + (root.info.count || 0) + ")"
        iconName: "heartOutline"
        onTriggered: pulse.library.removeFavorites(root.rows)
    }
    PulseMenuItem {
        objectName: "multiselectmenu.remove"
        visible: root.view === "playlist"
        text: "Retirer (" + (root.info.count || 0) + ")"
        onTriggered: pulse.library.removeFromPlaylist(root.rows)
    }
}
