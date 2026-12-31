import QtQuick
import QtQuick.Controls
import ".."

Slider {
    id: root
    property real trackPosition: 0
    property real trackDuration: 0
    signal seekRequested(real fraction)

    from: 0
    to: 1
    live: true
    padding: 0
    implicitHeight: 16
    focusPolicy: Qt.NoFocus

    function sync() {
        if (!pressed)
            value = trackDuration > 0 ? Math.min(1, trackPosition / trackDuration) : 0
    }
    onTrackPositionChanged: sync()
    onTrackDurationChanged: sync()
    onPressedChanged: if (!pressed) seekRequested(value)

    background: Item {
        x: root.leftPadding
        width: root.availableWidth
        height: root.height
        Rectangle {
            anchors.verticalCenter: parent.verticalCenter
            width: parent.width
            height: root.hovered || root.pressed ? 6 : 4
            radius: height / 2
            color: "#33FFFFFF"
            Rectangle {
                width: root.visualPosition * parent.width
                height: parent.height
                radius: height / 2
                color: root.hovered || root.pressed ? Theme.accent : Theme.text
            }
        }
    }

    handle: Rectangle {
        x: root.leftPadding + root.visualPosition * (root.availableWidth - width)
        y: (root.height - height) / 2
        width: 12
        height: 12
        radius: 6
        color: Theme.text
        visible: root.hovered || root.pressed
    }
}
