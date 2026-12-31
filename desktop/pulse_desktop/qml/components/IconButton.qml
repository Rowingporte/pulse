import QtQuick
import QtQuick.Controls
import ".."

Item {
    id: root
    property string icon
    property real iconSize: 20
    property string tooltip
    property bool checked: false
    property bool highlighted: false
    property color iconColor: !enabled ? Theme.textTertiary : (checked || highlighted ? Theme.accent : Theme.text)
    property bool round: true
    property color backgroundColor: "transparent"
    signal clicked()
    signal rightClicked(real x, real y)

    implicitWidth: 36
    implicitHeight: 36
    opacity: enabled ? 1 : 0.5
    activeFocusOnTab: true

    Rectangle {
        anchors.fill: parent
        radius: root.round ? width / 2 : Theme.radiusS
        color: mouse.pressed ? Theme.pressed : (mouse.containsMouse || root.activeFocus ? Theme.hover : root.backgroundColor)
        Behavior on color { ColorAnimation { duration: Theme.durationFast } }
    }

    Icon {
        anchors.centerIn: parent
        name: root.icon
        size: root.iconSize
        color: root.iconColor
        scale: mouse.pressed ? 0.92 : 1
        Behavior on scale { NumberAnimation { duration: 90 } }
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

    Keys.onReturnPressed: root.clicked()
    Keys.onSpacePressed: root.clicked()

    PulseToolTip {
        objectName: root.objectName.length > 0 ? root.objectName + ".tooltip" : ""
        visible: root.tooltip.length > 0 && mouse.containsMouse
        text: root.tooltip
    }
}
