import QtQuick
import ".."

Rectangle {
    id: root
    property string text
    property bool checked: false
    signal clicked()

    implicitHeight: 32
    implicitWidth: label.implicitWidth + 28
    radius: height / 2
    color: checked ? Theme.text : (mouse.containsMouse ? "#2EFFFFFF" : "#1AFFFFFF")
    Behavior on color { ColorAnimation { duration: Theme.durationFast } }

    Text {
        textFormat: Text.PlainText
        id: label
        anchors.centerIn: parent
        text: root.text
        color: root.checked ? "#000000" : Theme.text
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontSmall
        font.weight: Font.DemiBold
    }

    MouseArea {
        id: mouse
        anchors.fill: parent
        hoverEnabled: true
        cursorShape: Qt.PointingHandCursor
        onClicked: root.clicked()
    }
}
