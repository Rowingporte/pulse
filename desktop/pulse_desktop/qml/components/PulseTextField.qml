import QtQuick
import QtQuick.Controls
import ".."

TextField {
    id: root
    property string iconName

    implicitHeight: 34
    leftPadding: iconName.length > 0 ? 34 : 12
    rightPadding: 12
    color: Theme.text
    placeholderTextColor: Theme.textTertiary
    selectionColor: Theme.accent
    selectedTextColor: Theme.accentText
    font.family: Theme.fontFamily
    font.pixelSize: Theme.fontSmall + 1
    verticalAlignment: TextInput.AlignVCenter

    background: Rectangle {
        radius: Theme.radiusS
        color: root.activeFocus ? "#2EFFFFFF" : "#1AFFFFFF"
        border.width: root.activeFocus ? 1 : 0
        border.color: Theme.tint(Theme.accent, 0.7)
        Icon {
            visible: root.iconName.length > 0
            name: root.iconName
            size: 18
            color: Theme.textSecondary
            anchors.left: parent.left
            anchors.leftMargin: 10
            anchors.verticalCenter: parent.verticalCenter
        }
    }
}
