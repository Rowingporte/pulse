import QtQuick
import ".."

Rectangle {
    id: root
    property string text
    property string icon
    property bool primary: false
    property bool danger: false
    signal clicked()

    implicitHeight: 36
    implicitWidth: row.implicitWidth + 32
    radius: height / 2
    opacity: enabled ? 1 : 0.45
    color: primary ? (mouse.pressed ? Qt.darker(Theme.accent, 1.15) : Theme.accent)
                   : (mouse.pressed ? Theme.pressed : (mouse.containsMouse ? "#2EFFFFFF" : "#1FFFFFFF"))
    activeFocusOnTab: true
    Keys.onReturnPressed: root.clicked()
    Keys.onSpacePressed: root.clicked()

    Row {
        id: row
        anchors.centerIn: parent
        spacing: 6
        Icon {
            visible: root.icon.length > 0
            name: root.icon
            size: 16
            color: label.color
            anchors.verticalCenter: parent.verticalCenter
        }
        Text {
            textFormat: Text.PlainText
            id: label
            text: root.text
            color: root.primary ? Theme.accentText : (root.danger ? Theme.danger : Theme.text)
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontSmall + 1
            font.weight: Font.DemiBold
            anchors.verticalCenter: parent.verticalCenter
        }
    }

    MouseArea {
        id: mouse
        anchors.fill: parent
        hoverEnabled: true
        cursorShape: Qt.PointingHandCursor
        onClicked: root.clicked()
    }
}
