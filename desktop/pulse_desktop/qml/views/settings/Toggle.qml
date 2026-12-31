import QtQuick
import "../.."

Item {
    id: root
    property bool checked: false
    signal toggled(bool on)

    implicitWidth: 46
    implicitHeight: 28
    opacity: enabled ? 1 : 0.45
    activeFocusOnTab: true
    Keys.onSpacePressed: root.toggled(!root.checked)
    Keys.onReturnPressed: root.toggled(!root.checked)

    Rectangle {
        anchors.fill: parent
        radius: height / 2
        color: root.checked ? Theme.accent : "#33FFFFFF"
        border.width: root.activeFocus ? 2 : 0
        border.color: Theme.tint(Theme.text, 0.6)
        Behavior on color { ColorAnimation { duration: Theme.durationFast } }
    }

    Rectangle {
        width: parent.height - 4
        height: width
        radius: width / 2
        y: 2
        x: root.checked ? root.width - width - 2 : 2
        color: "#FFFFFF"
        Behavior on x { NumberAnimation { duration: Theme.durationFast; easing.type: Easing.OutCubic } }
    }

    MouseArea {
        anchors.fill: parent
        cursorShape: Qt.PointingHandCursor
        onClicked: root.toggled(!root.checked)
    }
}
