import QtQuick
import QtQuick.Controls
import ".."
import "../components"

Item {
    id: root
    objectName: "queue"
    readonly property var player: pulse.player
    property alias list: list
    property int dragFrom: -1
    property int dropTarget: -1

    function insertionPoint(contentY) {
        const r = list.indexAt(10, contentY)
        if (r < 0)
            return contentY < 0 ? 0 : list.count
        const item = list.itemAtIndex(r)
        return item && contentY - item.y > item.height / 2 ? r + 1 : r
    }

    function finalRow(fromRow, insertAt) {
        if (fromRow < 0 || insertAt < 0 || insertAt === fromRow || insertAt === fromRow + 1)
            return -1
        return insertAt > fromRow ? insertAt - 1 : insertAt
    }

    function dropMarkerAt(insertAt) {
        return dragFrom >= 0 && dropTarget === insertAt && finalRow(dragFrom, insertAt) >= 0
    }

    function removeCurrent() {
        const item = list.currentItem
        if (item && item.kind === "track")
            root.player.removeAt(item.queueIndex)
    }

    GlassPanel {
        anchors.fill: parent
        radius: Theme.radiusL
        tintAlpha: 0.72
    }

    Item {
        id: header
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.top: parent.top
        anchors.margins: 18
        height: headRow.height + pills.height + 16

        Row {
            id: headRow
            width: parent.width
            spacing: 12
            CoverImage {
                source: root.player.art
                size: 44
            }
            Column {
                width: parent.width - 44 - 12 - 40
                anchors.verticalCenter: parent.verticalCenter
                spacing: 2
                Text {
                    textFormat: Text.PlainText
                    text: "À suivre"
                    color: Theme.text
                    font.family: Theme.fontFamily
                    font.pixelSize: Theme.fontBody + 2
                    font.weight: Font.Bold
                }
                Text {
                    textFormat: Text.PlainText
                    width: parent.width
                    text: root.player.hasTrack ? root.player.title + " · " + root.player.artist : ""
                    color: Theme.textSecondary
                    elide: Text.ElideRight
                    font.family: Theme.fontFamily
                    font.pixelSize: Theme.fontSmall
                }
            }
            IconButton {
                objectName: "queue.close"
                width: 32
                height: 32
                icon: "close"
                iconSize: 18
                anchors.verticalCenter: parent.verticalCenter
                tooltip: "Fermer la file d'attente"
                onClicked: pulse.nav.setQueueOpen(false)
            }
        }

        Flow {
            id: pills
            anchors.top: headRow.bottom
            anchors.topMargin: 14
            width: parent.width
            spacing: 8
            PillToggle {
                objectName: "queue.pill.shuffle"
                text: "Aléatoire"
                icon: "shuffle"
                checked: root.player.shuffle
                onClicked: root.player.setShuffle(!root.player.shuffle)
            }
            PillToggle {
                objectName: "queue.pill.repeat"
                text: root.player.repeat === 2 ? "Un titre" : (root.player.repeat === 1 ? "Toute la file" : "Répéter")
                icon: root.player.repeat === 2 ? "repeatOne" : "repeat"
                checked: root.player.repeat !== 0
                onClicked: root.player.cycleRepeat()
            }
            PillToggle {
                objectName: "queue.pill.radio"
                text: "Radio"
                icon: "infinity"
                checked: root.player.autoplay
                onClicked: root.player.setAutoplay(!root.player.autoplay)
            }
            PillToggle {
                objectName: "queue.pill.newTail"
                visible: root.player.autoplay
                text: "Nouvelle suite"
                icon: "refresh"
                onClicked: root.player.newTail()
            }
        }
    }

    ListView {
        id: list
        objectName: "queue.list"
        anchors.top: header.bottom
        anchors.topMargin: 8
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.bottom: parent.bottom
        anchors.margins: 10
        clip: true
        model: pulse.queue
        currentIndex: -1
        activeFocusOnTab: true
        keyNavigationEnabled: true
        boundsBehavior: Flickable.StopAtBounds
        ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

        Keys.onDeletePressed: root.removeCurrent()
        Keys.onReturnPressed: if (currentItem && currentItem.kind === "track") root.player.jump(currentItem.queueIndex)
        Keys.onEnterPressed: if (currentItem && currentItem.kind === "track") root.player.jump(currentItem.queueIndex)

        delegate: Item {
            id: row
            required property int index
            required property string title
            required property string artist
            required property string art
            required property bool isCurrent
            required property bool isAuto
            required property string kind
            required property string hint
            required property int queueIndex
            readonly property bool selected: ListView.isCurrentItem && list.activeFocus

            objectName: kind === "hint" ? "queue.hint." + index : "queue.row." + queueIndex
            width: ListView.view.width
            height: kind === "hint" ? 30 : 54

            Text {
                textFormat: Text.PlainText
                visible: row.kind === "hint"
                anchors.verticalCenter: parent.verticalCenter
                x: 10
                width: parent.width - 20
                text: row.hint
                color: Theme.textTertiary
                elide: Text.ElideRight
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontSmall
                font.italic: true
            }

            Rectangle {
                visible: row.kind === "track"
                anchors.fill: parent
                radius: Theme.radiusS
                color: row.selected ? Theme.selection : (rowMouse.containsMouse ? Theme.hover : (row.isCurrent ? "#0FFFFFFF" : "transparent"))
            }
            Rectangle {
                visible: root.dropMarkerAt(row.index)
                width: parent.width
                height: 2
                color: Theme.accent
            }
            Rectangle {
                visible: row.index === list.count - 1 && root.dropMarkerAt(list.count)
                width: parent.width
                height: 2
                color: Theme.accent
                anchors.bottom: parent.bottom
            }

            MouseArea {
                id: rowMouse
                anchors.fill: parent
                enabled: row.kind === "track"
                hoverEnabled: true
                onClicked: {
                    list.currentIndex = row.index
                    list.forceActiveFocus()
                    root.player.jump(row.queueIndex)
                }
            }

            Row {
                visible: row.kind === "track"
                anchors.left: parent.left
                anchors.leftMargin: 6
                anchors.right: parent.right
                anchors.rightMargin: 4
                anchors.verticalCenter: parent.verticalCenter
                spacing: 10

                Item {
                    width: 18
                    height: 40
                    anchors.verticalCenter: parent.verticalCenter
                    Icon {
                        anchors.centerIn: parent
                        name: "drag"
                        size: 16
                        color: dragMouse.containsMouse || dragMouse.pressed ? Theme.text : Theme.textTertiary
                        opacity: root.player.shuffle ? 0 : (rowMouse.containsMouse || dragMouse.pressed ? 1 : 0.4)
                    }
                    MouseArea {
                        id: dragMouse
                        objectName: "queue.handle." + row.queueIndex
                        anchors.fill: parent
                        enabled: !root.player.shuffle
                        hoverEnabled: true
                        preventStealing: true
                        cursorShape: pressed ? Qt.ClosedHandCursor : Qt.OpenHandCursor
                        onPositionChanged: (event) => {
                            if (!pressed)
                                return
                            const p = mapToItem(list.contentItem, event.x, event.y)
                            root.dragFrom = row.index
                            root.dropTarget = root.insertionPoint(p.y)
                        }
                        onReleased: {
                            const fromRow = root.dragFrom, insertAt = root.dropTarget
                            root.dragFrom = -1
                            root.dropTarget = -1
                            const finalRow = root.finalRow(fromRow, insertAt)
                            if (finalRow < 0)
                                return
                            const target = list.itemAtIndex(finalRow)
                            if (target && target.kind === "track")
                                root.player.moveQueue(row.queueIndex, target.queueIndex)
                        }
                    }
                }

                CoverImage {
                    source: row.art
                    size: 38
                    anchors.verticalCenter: parent.verticalCenter
                    Icon {
                        anchors.centerIn: parent
                        visible: row.isCurrent
                        name: "equalizer"
                        size: 16
                        color: Theme.accent
                    }
                }

                Column {
                    width: parent.width - 18 - 38 - 30 - (row.isAuto ? 26 : 0) - 40
                    anchors.verticalCenter: parent.verticalCenter
                    spacing: 1
                    Text {
                        textFormat: Text.PlainText
                        width: parent.width
                        text: (row.isCurrent ? "▶ " : "") + row.title
                        color: row.isCurrent ? Theme.accent : Theme.text
                        elide: Text.ElideRight
                        font.family: Theme.fontFamily
                        font.pixelSize: Theme.fontSmall + 1
                        font.weight: row.isCurrent ? Font.Bold : Font.Medium
                    }
                    Text {
                        textFormat: Text.PlainText
                        width: parent.width
                        text: row.artist
                        color: Theme.textSecondary
                        elide: Text.ElideRight
                        font.family: Theme.fontFamily
                        font.pixelSize: Theme.fontSmall - 1
                    }
                }

                Icon {
                    objectName: "queue.auto." + row.queueIndex
                    visible: row.isAuto
                    name: "infinity"
                    size: 16
                    color: Theme.textTertiary
                    anchors.verticalCenter: parent.verticalCenter
                }

                IconButton {
                    objectName: "queue.remove." + row.queueIndex
                    width: 28
                    height: 28
                    icon: "close"
                    iconSize: 15
                    iconColor: Theme.textSecondary
                    opacity: rowMouse.containsMouse || hovered ? 1 : 0
                    property bool hovered: false
                    tooltip: "Retirer de la file"
                    anchors.verticalCenter: parent.verticalCenter
                    onClicked: root.player.removeAt(row.queueIndex)
                }
            }
        }
    }
}
