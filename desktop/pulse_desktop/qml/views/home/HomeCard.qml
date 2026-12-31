import QtQuick
import "../.."
import "../../components"

Item {
    id: root
    required property int index
    required property string title
    required property string artist
    required property string art
    required property string reason
    required property bool isFav
    required property bool isCurrent
    required property string kind

    property string rowName
    property real size: 208
    readonly property bool hovered: mouse.containsMouse || playMouse.containsMouse || moreMouse.containsMouse || artistMouse.containsMouse
    signal play()
    signal menuRequested(real x, real y)
    signal artistClicked()

    objectName: "home." + rowName + ".card." + index
    width: size
    height: size + 100

    CoverImage {
        id: cover
        y: 4
        source: root.art
        size: root.size
        scale: root.hovered ? 1.02 : 1
        Behavior on scale { NumberAnimation { duration: Theme.durationFast; easing.type: Easing.OutCubic } }

        Rectangle {
            anchors.fill: parent
            radius: cover.cornerRadius
            color: root.isCurrent ? "#66000000" : "#33000000"
            opacity: root.hovered || root.isCurrent ? 1 : 0
            Behavior on opacity { NumberAnimation { duration: Theme.durationFast } }
        }

        Icon {
            anchors.centerIn: parent
            visible: root.isCurrent && !root.hovered
            name: "equalizer"
            size: 34
            color: Theme.accent
        }

        Rectangle {
            id: playButton
            objectName: "home." + root.rowName + ".play." + root.index
            width: 44
            height: 44
            radius: 22
            anchors.left: parent.left
            anchors.bottom: parent.bottom
            anchors.margins: 12
            color: playMouse.pressed ? Qt.darker(Theme.accent, 1.15) : Theme.accent
            opacity: root.hovered ? 1 : 0
            visible: opacity > 0
            Behavior on opacity { NumberAnimation { duration: Theme.durationFast } }
            Icon {
                anchors.centerIn: parent
                anchors.horizontalCenterOffset: 1
                name: "play"
                size: 22
                color: Theme.accentText
            }
            MouseArea {
                id: playMouse
                anchors.fill: parent
                hoverEnabled: true
                cursorShape: Qt.PointingHandCursor
                onClicked: root.play()
            }
        }

        Rectangle {
            objectName: "home." + root.rowName + ".more." + root.index
            width: 32
            height: 32
            radius: 16
            anchors.right: parent.right
            anchors.bottom: parent.bottom
            anchors.margins: 12
            color: moreMouse.containsMouse ? "#CC3A3A3C" : "#992C2C2E"
            opacity: root.hovered ? 1 : 0
            visible: opacity > 0
            Behavior on opacity { NumberAnimation { duration: Theme.durationFast } }
            Icon {
                anchors.centerIn: parent
                name: "more"
                size: 18
                color: Theme.text
            }
            MouseArea {
                id: moreMouse
                anchors.fill: parent
                hoverEnabled: true
                cursorShape: Qt.PointingHandCursor
                onClicked: (event) => {
                    const p = mapToItem(root, event.x, event.y)
                    root.menuRequested(p.x, p.y)
                }
            }
        }
    }

    MouseArea {
        id: mouse
        anchors.fill: cover
        z: -1
        hoverEnabled: true
        acceptedButtons: Qt.LeftButton | Qt.RightButton
        cursorShape: Qt.PointingHandCursor
        onClicked: (event) => {
            if (event.button === Qt.RightButton)
                root.menuRequested(event.x, event.y)
            else
                root.play()
        }
    }

    Column {
        anchors.top: cover.bottom
        anchors.topMargin: 10
        width: root.size
        spacing: 2

        Row {
            width: parent.width
            spacing: 5
            Icon {
                visible: root.isFav
                name: "heart"
                size: 12
                color: Theme.heart
                anchors.verticalCenter: parent.verticalCenter
            }
            Text {
                textFormat: Text.PlainText
                width: parent.width - (root.isFav ? 17 : 0)
                text: root.title
                color: root.isCurrent ? Theme.accent : Theme.text
                elide: Text.ElideRight
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontSmall + 1
                font.weight: Font.DemiBold
            }
        }
        Text {
            textFormat: Text.PlainText
            width: Math.min(implicitWidth, parent.width)
            text: root.artist
            color: artistMouse.containsMouse ? Theme.text : Theme.textSecondary
            font.underline: artistMouse.containsMouse
            elide: Text.ElideRight
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontSmall
            MouseArea {
                id: artistMouse
                anchors.fill: parent
                enabled: root.artist.length > 0 && root.kind === "track"
                hoverEnabled: true
                cursorShape: Qt.PointingHandCursor
                onClicked: root.artistClicked()
            }
        }
        Text {
            textFormat: Text.PlainText
            objectName: "home." + root.rowName + ".reason." + root.index
            width: parent.width
            topPadding: 2
            text: root.reason
            visible: text.length > 0
            color: Theme.textTertiary
            wrapMode: Text.WordWrap
            maximumLineCount: 2
            elide: Text.ElideRight
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontTiny + 1
        }
    }
}
