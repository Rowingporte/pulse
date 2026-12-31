import QtQuick
import ".."

Rectangle {
    id: root
    property string text
    property string icon
    property bool checked: false
    signal clicked()

    implicitHeight: 30
    implicitWidth: row.implicitWidth + 24
    radius: height / 2
    color: checked ? Theme.accent : (mouse.containsMouse ? "#2EFFFFFF" : "#1FFFFFFF")
    border.width: checked ? 0 : 1
    border.color: "#1AFFFFFF"
    Behavior on color { ColorAnimation { duration: Theme.durationFast } }

    Row {
        id: row
        anchors.centerIn: parent
        spacing: 6
        Icon {
            visible: root.icon.length > 0
            name: root.icon
            size: 16
            color: root.checked ? Theme.accentText : Theme.text
            anchors.verticalCenter: parent.verticalCenter
        }
        Text {
            textFormat: Text.PlainText
            text: root.text
            color: root.checked ? Theme.accentText : Theme.text
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontSmall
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
