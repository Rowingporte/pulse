import QtQuick
import QtQuick.Controls
import ".."
import "../components"
import "../menus"
import "../shell"
import "home"

Item {
    id: root
    objectName: "view.home"
    property string kind
    property var arg

    function openMenu(listModel, row, source, x, y) {
        const p = source.mapToItem(root, x, y)
        trackMenu.openFor(listModel, row, p.x, p.y)
    }

    TrackMenu { id: trackMenu }

    Flickable {
        id: page
        objectName: "home.page"
        anchors.fill: parent
        contentWidth: width
        contentHeight: column.implicitHeight + 48
        clip: true
        boundsBehavior: Flickable.StopAtBounds
        ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

        Column {
            id: column
            width: page.width
            topPadding: 36
            spacing: 34

            Item {
                width: parent.width
                height: greetingColumn.implicitHeight

                Column {
                    id: greetingColumn
                    anchors.left: parent.left
                    anchors.leftMargin: 32
                    anchors.right: shazam.left
                    anchors.rightMargin: 20
                    spacing: 6
                    Text {
                        textFormat: Text.PlainText
                        objectName: "home.greeting"
                        width: parent.width
                        text: pulse.home.greeting
                        color: Theme.text
                        elide: Text.ElideRight
                        font.family: Theme.fontFamily
                        font.pixelSize: 44
                        font.weight: Font.Bold
                        font.letterSpacing: -1
                    }
                    Text {
                        textFormat: Text.PlainText
                        objectName: "home.subtitle"
                        width: parent.width
                        text: pulse.home.subtitle
                        visible: text.length > 0
                        color: Theme.textSecondary
                        wrapMode: Text.WordWrap
                        maximumLineCount: 2
                        elide: Text.ElideRight
                        font.family: Theme.fontFamily
                        font.pixelSize: Theme.fontSmall + 1
                    }
                }

                RecognizeButton {
                    id: shazam
                    objectName: "home.shazam"
                    variant: "labelled"
                    visible: pulse.recognizeAvailable
                    width: visible ? implicitWidth : 0
                    anchors.right: parent.right
                    anchors.rightMargin: 32
                    anchors.top: parent.top
                    anchors.topMargin: 12
                }
            }

            EmptyState {
                objectName: "home.empty"
                visible: pulse.home.isEmpty
                width: parent.width
                height: visible ? 260 : 0
                text: pulse.home.emptyText
            }

            HomeRow {
                objectName: "home.row.mix"
                visible: !pulse.home.isEmpty
                width: parent.width
                name: "mix"
                title: "Mix du jour"
                refreshTooltip: "Nouveau mix"
                model: pulse.home.mix
                emptyText: pulse.home.emptyText
                onMenuRequested: (listModel, row, source, x, y) => root.openMenu(listModel, row, source, x, y)
            }

            HomeRow {
                objectName: "home.row.discoveries"
                visible: !pulse.home.isEmpty
                width: parent.width
                name: "discoveries"
                title: "Découvertes"
                subtitle: pulse.home.discoveriesSubtitle
                refreshTooltip: "Actualiser les découvertes (F5)"
                busy: pulse.home.discoveryBusy
                model: pulse.home.discoveries
                emptyText: pulse.home.discoveriesEmptyText
                onMenuRequested: (listModel, row, source, x, y) => root.openMenu(listModel, row, source, x, y)
            }

            HomeRow {
                objectName: "home.row.rediscover"
                visible: !pulse.home.isEmpty
                width: parent.width
                name: "rediscover"
                title: "À redécouvrir"
                subtitle: pulse.home.rediscoverSubtitle
                refreshTooltip: "Autres suggestions"
                model: pulse.home.rediscover
                emptyText: pulse.home.rediscoverEmptyText
                onMenuRequested: (listModel, row, source, x, y) => root.openMenu(listModel, row, source, x, y)
            }
        }
    }
}
