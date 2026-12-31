import QtQuick
import QtQuick.Controls
import ".."
import "../components"
import "../shell"
import "../menus"
import "search"

Item {
    id: root
    objectName: "view.search"
    property string kind
    property var arg

    function askImport(title, text) {
        const host = ApplicationWindow.window ? ApplicationWindow.window.dialogs : null
        if (host)
            host.confirm(title, text, () => pulse.search.importLinkedPlaylist())
    }

    Connections {
        target: pulse.search
        function onImportQuestion(title, text) { root.askImport(title, text) }
    }

    Item {
        id: header
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.top: parent.top
        anchors.leftMargin: 32
        anchors.rightMargin: 32
        anchors.topMargin: 32
        height: headerColumn.implicitHeight

        Column {
            id: headerColumn
            anchors.left: parent.left
            anchors.right: importButton.visible ? importButton.left : parent.right
            anchors.rightMargin: importButton.visible ? 16 : 0
            spacing: 4
            Text {
                textFormat: Text.PlainText
                objectName: "search.title"
                width: parent.width
                text: pulse.search.title
                color: Theme.text
                elide: Text.ElideRight
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontTitle
                font.weight: Font.Bold
                font.letterSpacing: -0.6
            }
            Row {
                width: parent.width
                spacing: 8
                SearchSpinner {
                    objectName: "search.busy"
                    running: pulse.search.busy
                    visible: running
                    anchors.verticalCenter: parent.verticalCenter
                }
                Text {
                    textFormat: Text.PlainText
                    objectName: "search.subtitle"
                    width: parent.width - (pulse.search.busy ? 22 : 0)
                    text: pulse.search.subtitle
                    color: Theme.textSecondary
                    elide: Text.ElideRight
                    font.family: Theme.fontFamily
                    font.pixelSize: Theme.fontSmall + 1
                    anchors.verticalCenter: parent.verticalCenter
                }
            }
        }

        PulseButton {
            id: importButton
            objectName: "search.import"
            anchors.right: parent.right
            anchors.verticalCenter: headerColumn.verticalCenter
            visible: pulse.search.isLink && pulse.search.canImport
            primary: true
            icon: "playlistAdd"
            text: "Importer dans une playlist"
            onClicked: pulse.search.importLinkedPlaylist()
        }
    }

    ScopeChips {
        id: chips
        objectName: "search.chips"
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.top: header.bottom
        anchors.topMargin: 18
        anchors.leftMargin: 32
        anchors.rightMargin: 32
        visible: !pulse.search.isLink
        height: visible ? implicitHeight : 0
    }

    MultiSelectMenu { id: searchMultiMenu }

    TrackList {
        id: list
        objectName: "search.list"
        anchors.top: chips.bottom
        anchors.topMargin: 16
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.bottom: parent.bottom
        anchors.leftMargin: 32
        anchors.rightMargin: 24
        model: pulse.search.results
        quickActions: true
        onMenuRequested: (row, x, y, multi) => {
            if (!multi)
                return
            const p = list.mapToItem(root, x, y)
            searchMultiMenu.openFor(pulse.search.results, p.x, p.y)
        }
        visible: count > 0
    }

    Column {
        anchors.centerIn: list
        width: Math.min(list.width - 32, 460)
        spacing: Theme.spacingM
        visible: list.count === 0 && !pulse.search.busy

        EmptyState {
            objectName: "search.empty"
            width: parent.width
            icon: pulse.search.errorText.length > 0 ? "close" : "search"
            text: pulse.search.emptyText.length > 0 ? pulse.search.emptyText : "Tape un titre, un artiste ou colle un lien."
        }
        Text {
            textFormat: Text.PlainText
            objectName: "search.error"
            width: parent.width
            visible: text.length > 0
            text: pulse.search.errorText
            color: Theme.danger
            horizontalAlignment: Text.AlignHCenter
            wrapMode: Text.WordWrap
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontSmall
        }
    }
}
