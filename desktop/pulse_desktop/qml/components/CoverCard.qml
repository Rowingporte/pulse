import QtQuick
import ".."

Item {
    id: root
    property string art
    property string title
    property string subtitle
    property real size: Theme.cardSize
    signal clicked()
    signal menuRequested(real x, real y)

    implicitWidth: size
    implicitHeight: size + 52

    CoverImage {
        id: cover
        source: root.art
        size: root.size
        scale: mouse.containsMouse ? 1.03 : 1
        Behavior on scale { NumberAnimation { duration: Theme.durationFast; easing.type: Easing.OutCubic } }
    }

    Column {
        anchors.top: cover.bottom
        anchors.topMargin: 8
        width: root.size
        spacing: 2
        Text {
            textFormat: Text.PlainText
            width: parent.width
            text: root.title
            color: Theme.text
            elide: Text.ElideRight
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontSmall
            font.weight: Font.DemiBold
        }
        Text {
            textFormat: Text.PlainText
            width: parent.width
            text: root.subtitle
            visible: text.length > 0
            color: Theme.textSecondary
            elide: Text.ElideRight
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontTiny + 1
        }
    }

    MouseArea {
        id: mouse
        anchors.fill: parent
        hoverEnabled: true
        acceptedButtons: Qt.LeftButton | Qt.RightButton
        cursorShape: Qt.PointingHandCursor
        onClicked: (event) => {
            if (event.button === Qt.RightButton)
                root.menuRequested(event.x, event.y)
            else
                root.clicked()
        }
    }
}
