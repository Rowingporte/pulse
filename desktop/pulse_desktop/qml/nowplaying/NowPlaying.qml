import QtQuick
import QtQuick.Controls
import ".."
import "../components"

FocusScope {
    id: root
    objectName: "nowplaying"
    readonly property var player: pulse.player
    readonly property bool queueOpen: pulse.nav.queueOpen
    readonly property real stageWidth: width - (queueOpen ? queuePanel.width + 24 : 0)
    property alias flow: coverFlow
    property alias queuePanel: queuePanel

    function focusFlow() {
        coverFlow.view.forceActiveFocus()
    }

    Item {
        id: stage
        anchors.left: parent.left
        anchors.top: parent.top
        anchors.bottom: parent.bottom
        width: root.stageWidth
        Behavior on width { NumberAnimation { duration: Theme.durationPanel; easing.type: Easing.OutCubic } }

        Column {
            id: info
            readonly property real widest: parent.width - 88 - actions.width - 20
            anchors.left: parent.left
            anchors.leftMargin: 44
            width: Math.min(widest, Math.max(titleText.implicitWidth, artistText.implicitWidth, metaRow.implicitWidth))
            anchors.bottom: coverFlow.top
            anchors.bottomMargin: 18
            spacing: 6

            Text {
                textFormat: Text.PlainText
                id: titleText
                objectName: "nowplaying.title"
                width: Math.min(implicitWidth, parent.width)
                text: root.player.title
                color: Theme.text
                elide: Text.ElideRight
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontTitle + 10
                font.weight: Font.Bold
                font.letterSpacing: -1
                font.underline: titleMouse.containsMouse
                style: Text.Raised
                styleColor: "#40000000"
                MouseArea {
                    id: titleMouse
                    anchors.fill: parent
                    hoverEnabled: true
                    cursorShape: Qt.PointingHandCursor
                    onClicked: root.player.openAlbum()
                }
            }

            Row {
                width: parent.width
                Column {
                    width: parent.width
                    spacing: 4
                    Text {
                        textFormat: Text.PlainText
                        id: artistText
                        objectName: "nowplaying.artist"
                        width: Math.min(implicitWidth, parent.width)
                        text: root.player.artist
                        color: artistMouse.containsMouse ? Theme.text : "#D9FFFFFF"
                        elide: Text.ElideRight
                        font.family: Theme.fontFamily
                        font.pixelSize: Theme.fontHeading
                        font.weight: Font.DemiBold
                        font.underline: artistMouse.containsMouse
                        MouseArea {
                            id: artistMouse
                            anchors.fill: parent
                            hoverEnabled: true
                            cursorShape: Qt.PointingHandCursor
                            onClicked: root.player.searchArtist()
                        }
                    }
                    Row {
                        id: metaRow
                        spacing: 10
                        Text {
                            textFormat: Text.PlainText
                            text: root.player.album
                            visible: text.length > 0
                            color: Theme.textSecondary
                            elide: Text.ElideRight
                            width: Math.min(implicitWidth, info.widest * 0.6)
                            font.family: Theme.fontFamily
                            font.pixelSize: Theme.fontBody
                            anchors.verticalCenter: parent.verticalCenter
                        }
                        Rectangle {
                            objectName: "nowplaying.quality"
                            visible: root.player.quality.length > 0
                            readonly property bool hiRes: root.player.quality.indexOf("Hi-Res") >= 0
                            width: qualityText.implicitWidth + 16
                            height: 22
                            radius: 6
                            color: hiRes ? "transparent" : "#26FFFFFF"
                            border.width: hiRes ? 1 : 0
                            border.color: Theme.accent
                            anchors.verticalCenter: parent.verticalCenter
                            Text {
                                textFormat: Text.PlainText
                                id: qualityText
                                anchors.centerIn: parent
                                text: root.player.quality
                                color: parent.hiRes ? Theme.accent : Theme.textSecondary
                                font.family: Theme.fontFamily
                                font.pixelSize: Theme.fontTiny
                                font.weight: Font.DemiBold
                            }
                        }
                    }
                }
            }
        }

        Row {
            id: actions
            spacing: 8
            anchors.left: info.right
            anchors.leftMargin: 20
            anchors.verticalCenter: info.verticalCenter
            IconButton {
                objectName: "nowplaying.fav"
                width: 44
                height: 44
                iconSize: 24
                icon: root.player.isFav ? "heart" : "heartOutline"
                iconColor: root.player.isFav ? Theme.heart : Theme.text
                backgroundColor: "#33FFFFFF"
                tooltip: root.player.isFav ? "Retirer des favoris" : "Ajouter aux favoris"
                onClicked: root.player.toggleFav()
            }
            IconButton {
                id: moreButton
                objectName: "nowplaying.more"
                width: 44
                height: 44
                iconSize: 24
                icon: "more"
                backgroundColor: "#33FFFFFF"
                tooltip: "Plus d'options"
                onClicked: {
                    const menu = ApplicationWindow.window.moreMenu
                    menu.popup(moreButton, moreButton.width - menu.implicitWidth, -menu.implicitHeight - 8)
                }
            }
        }

        CoverFlow {
            id: coverFlow
            anchors.left: parent.left
            anchors.right: parent.right
            anchors.bottom: parent.bottom
            anchors.bottomMargin: 8
            height: Math.max(110, Math.min(170, parent.height * 0.26))
            focus: true
        }
    }

    Row {
        anchors.top: parent.top
        anchors.right: stage.right
        anchors.margins: 18
        spacing: 6
        IconButton {
            objectName: "nowplaying.queue"
            icon: "queue"
            tooltip: "File d'attente"
            checked: root.queueOpen
            backgroundColor: "#33000000"
            onClicked: pulse.nav.setQueueOpen(!root.queueOpen)
        }
    }

    Rectangle {
        id: backPill
        objectName: "nowplaying.close"
        anchors.top: parent.top
        anchors.left: parent.left
        anchors.margins: 18
        height: 34
        width: backRow.implicitWidth + 26
        radius: height / 2
        color: backMouse.pressed ? "#59000000" : (backMouse.containsMouse ? "#4D000000" : "#33000000")
        border.width: 1
        border.color: "#1FFFFFFF"
        Row {
            id: backRow
            anchors.centerIn: parent
            spacing: 4
            Icon {
                name: "chevronRight"
                rotation: 180
                size: 18
                color: Theme.text
                anchors.verticalCenter: parent.verticalCenter
            }
            Text {
                textFormat: Text.PlainText
                text: "Bibliothèque"
                color: Theme.text
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontSmall + 1
                font.weight: Font.DemiBold
                anchors.verticalCenter: parent.verticalCenter
            }
        }
        MouseArea {
            id: backMouse
            anchors.fill: parent
            hoverEnabled: true
            cursorShape: Qt.PointingHandCursor
            onClicked: pulse.nav.closeNowPlaying()
        }
        ToolTip.visible: backMouse.containsMouse
        ToolTip.delay: 600
        ToolTip.text: "Fermer (Échap)"
    }

    QueuePanel {
        id: queuePanel
        width: Math.min(360, root.width * 0.45)
        anchors.top: parent.top
        anchors.bottom: parent.bottom
        anchors.topMargin: 12
        anchors.bottomMargin: 8
        x: root.queueOpen ? root.width - width - 12 : root.width + 24
        visible: x < root.width
        Behavior on x { NumberAnimation { duration: Theme.durationPanel; easing.type: Easing.OutCubic } }
    }
}
