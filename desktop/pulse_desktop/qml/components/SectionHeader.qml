import QtQuick
import ".."

Item {
    id: root
    property string title
    property string actionIcon
    property string actionTooltip
    property bool busy: false
    signal actionClicked()

    implicitHeight: 36
    implicitWidth: 300

    Text {
        textFormat: Text.PlainText
        anchors.left: parent.left
        anchors.verticalCenter: parent.verticalCenter
        text: root.title
        color: Theme.text
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontHeading
        font.weight: Font.Bold
    }

    IconButton {
        id: action
        anchors.right: parent.right
        anchors.verticalCenter: parent.verticalCenter
        visible: root.actionIcon.length > 0
        icon: root.actionIcon
        tooltip: root.actionTooltip
        iconSize: 18
        enabled: !root.busy
        RotationAnimator on rotation {
            running: root.busy && action.visible && pulse.nav.windowShown
            from: 0
            to: 360
            duration: 1000
            loops: Animation.Infinite
        }
        onClicked: root.actionClicked()
    }
}
