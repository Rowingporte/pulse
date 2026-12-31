import QtQuick
import ".."
import "../components"
import "../menus"
import "library"

Item {
    id: root
    objectName: "view.tracklist"
    property string kind
    property var arg

    property string loadedKey: ""

    function reload() {
        if (kind.length === 0)
            return
        pulse.library.load(kind, arg)
        const key = kind + "/" + JSON.stringify(arg === undefined ? null : arg)
        if (key !== loadedKey) {
            loadedKey = key
            list.positionViewAtBeginning()
        }
    }
    onKindChanged: Qt.callLater(reload)
    onArgChanged: Qt.callLater(reload)

    MultiSelectMenu { id: multiMenu }

    TrackList {
        id: list
        objectName: "tracklist.list"
        anchors.fill: parent
        anchors.leftMargin: 32
        anchors.rightMargin: 24
        model: pulse.library.model
        reorderable: root.kind === "playlist"
        onMenuRequested: (row, x, y, multi) => {
            if (!multi)
                return
            const p = list.mapToItem(root, x, y)
            multiMenu.openFor(pulse.library.model, p.x, p.y)
        }

        header: Component {
            LibraryHeader {
                width: list.width
                kind: root.kind
                reorderable: list.reorderable
                view: list
            }
        }

        footer: Component {
            Item {
                width: list.width
                height: list.count === 0 ? Math.max(220, list.height - (list.headerItem ? list.headerItem.height : 0) - 40) : 24
                EmptyState {
                    objectName: "library.empty"
                    anchors.centerIn: parent
                    width: parent.width - 32
                    visible: list.count === 0
                    icon: root.kind === "favorites" ? "heart" : (root.kind === "history" ? "history" : "note")
                    text: pulse.library.emptyText
                }
            }
        }
    }
}
