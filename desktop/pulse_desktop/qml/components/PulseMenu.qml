import QtQuick
import QtQuick.Controls
import ".."

Menu {
    id: root
    padding: 6
    implicitWidth: Math.max(240, contentItem ? contentItem.implicitWidth + leftPadding + rightPadding : 240)
    delegate: PulseMenuItem {}
    overlap: 4

    background: Rectangle {
        implicitWidth: 240
        radius: Theme.radiusS + 2
        color: "#F2232326"
        border.width: 1
        border.color: "#26FFFFFF"
    }
}
