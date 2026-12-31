import QtQuick
import QtQuick.Controls
import ".."
import "../components"
import "../menus"

Item {
    id: root
    objectName: "view.albums"
    property string kind
    property var arg
    readonly property real cardSize: 176
    readonly property real gap: 24

    Component.onCompleted: pulse.library.loadAlbums()

    AlbumMenu { id: albumMenu }

    GridView {
        id: grid
        objectName: "albums.grid"
        anchors.fill: parent
        anchors.leftMargin: 32
        anchors.rightMargin: 16
        clip: true
        boundsBehavior: Flickable.StopAtBounds
        readonly property int columns: Math.max(1, Math.floor((width + root.gap) / (root.cardSize + root.gap)))
        cellWidth: Math.floor(width / columns)
        cellHeight: root.cardSize + 76
        model: pulse.library.albums
        ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

        header: Column {
            width: grid.width
            topPadding: 28
            bottomPadding: 22
            spacing: 4
            Text {
                textFormat: Text.PlainText
                objectName: "albums.title"
                width: parent.width
                text: "Albums"
                color: Theme.text
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontTitle
                font.weight: Font.Bold
                font.letterSpacing: -0.6
            }
            Text {
                textFormat: Text.PlainText
                objectName: "albums.subtitle"
                width: parent.width
                text: pulse.library.subtitle
                visible: grid.count > 0
                color: Theme.textSecondary
                elide: Text.ElideRight
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontSmall + 1
            }
        }

        delegate: Item {
            id: cell
            required property int index
            required property string artist
            required property string name
            required property string art
            required property int count
            width: grid.cellWidth
            height: grid.cellHeight
            CoverCard {
                objectName: "albums.card." + cell.index
                size: Math.min(root.cardSize, grid.cellWidth - root.gap)
                art: cell.art
                title: cell.name
                subtitle: cell.artist
                onClicked: pulse.library.openAlbum(cell.index)
                onMenuRequested: (x, y) => {
                    const p = mapToItem(root, x, y)
                    albumMenu.openFor(cell.index, p.x, p.y)
                }
            }
        }
    }

    EmptyState {
        objectName: "albums.empty"
        anchors.centerIn: parent
        width: parent.width - 64
        visible: grid.count === 0
        icon: "album"
        text: pulse.library.emptyText
    }
}
