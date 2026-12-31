import QtQuick
import ".."

Rectangle {
    property real tintAlpha: 0.55
    radius: Theme.radiusM
    color: Qt.rgba(Theme.bgBottom.r * 0.6 + Theme.bgTop.r * 0.4, Theme.bgBottom.g * 0.6 + Theme.bgTop.g * 0.4,
                   Theme.bgBottom.b * 0.6 + Theme.bgTop.b * 0.4, tintAlpha)
    border.width: 1
    border.color: "#14FFFFFF"
}
