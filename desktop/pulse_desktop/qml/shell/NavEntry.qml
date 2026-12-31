import QtQuick
import ".."
import "../components"

Rectangle {
    id: root
    property string text
    property string icon
    property bool active: false
    property int badge: -1
    signal clicked()
    signal rightClicked(real x, real y)

    implicitHeight: 34
    radius: Theme.radiusS
    color: active ? Theme.tint(Theme.accent, 0.22) : (mouse.containsMouse ? Theme.hover : "transparent")
    Behavior on color { ColorAnimation { duration: Theme.durationFast } }

    Icon {
        id: glyph
        visible: root.icon.length > 0
        anchors.left: parent.left
        anchors.leftMargin: 10
        anchors.verticalCenter: parent.verticalCenter
        name: root.icon
        size: 18
        color: root.active ? Theme.accent : Theme.textSecondary
    }

    Text {
        textFormat: Text.PlainText
        anchors.left: root.icon.length > 0 ? glyph.right : parent.left
        anchors.leftMargin: root.icon.length > 0 ? 12 : 12
        anchors.right: badgeText.visible ? badgeText.left : parent.right
        anchors.rightMargin: 8
        anchors.verticalCenter: parent.verticalCenter
        text: root.text
        color: Theme.text
        elide: Text.ElideRight
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontSmall + 1
        font.weight: root.active ? Font.DemiBold : Font.Normal
    }

    Text {
        textFormat: Text.PlainText
        id: badgeText
        visible: root.badge >= 0
        anchors.right: parent.right
        anchors.rightMargin: 10
        anchors.verticalCenter: parent.verticalCenter
        text: root.badge
        color: Theme.textTertiary
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontTiny + 1
    }

    MouseArea {
        id: mouse
        anchors.fill: parent
        hoverEnabled: true
        acceptedButtons: Qt.LeftButton | Qt.RightButton
        cursorShape: Qt.PointingHandCursor
        onClicked: (event) => {
            if (event.button === Qt.RightButton)
                root.rightClicked(event.x, event.y)
            else
                root.clicked()
        }
    }
}
