import QtQuick
import "../.."
import "../../components"

Item {
    id: root
    property bool running: false
    implicitWidth: 14
    implicitHeight: 14

    Icon {
        anchors.centerIn: parent
        name: "refresh"
        size: 14
        color: Theme.textSecondary
        RotationAnimator on rotation {
            running: root.running && root.visible && pulse.nav.windowShown
            from: 0
            to: 360
            duration: 1000
            loops: Animation.Infinite
        }
    }
}
