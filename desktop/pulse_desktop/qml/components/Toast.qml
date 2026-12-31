import QtQuick
import ".."

Rectangle {
    id: root
    property alias text: label.text
    property bool shown: false

    function show(message, ms) {
        label.text = message
        timer.interval = Math.max(1000, ms)
        timer.restart()
        shown = true
    }

    width: Math.min(label.implicitWidth + 40, parent ? parent.width - 40 : 600)
    height: label.implicitHeight + 20
    radius: height / 2
    color: "#E61C1C1E"
    border.width: 1
    border.color: "#1FFFFFFF"
    opacity: shown ? 1 : 0
    visible: opacity > 0
    scale: shown ? 1 : 0.96
    Behavior on opacity { NumberAnimation { duration: 180 } }
    Behavior on scale { NumberAnimation { duration: 180; easing.type: Easing.OutCubic } }

    Text {
        textFormat: Text.PlainText
        id: label
        anchors.centerIn: parent
        width: Math.min(implicitWidth, root.parent ? root.parent.width - 80 : 560)
        color: Theme.text
        wrapMode: Text.WordWrap
        horizontalAlignment: Text.AlignHCenter
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontSmall
    }

    Timer {
        id: timer
        onTriggered: root.shown = false
    }

    MouseArea {
        anchors.fill: parent
        onClicked: root.shown = false
    }
}
