import QtQuick
import QtQuick.Controls
import ".."

MenuItem {
    id: root
    property string iconName
    property bool danger: false

    height: visible ? implicitHeight : 0
    implicitHeight: 34
    padding: 0
    leftPadding: 10
    rightPadding: 10

    contentItem: Row {
        spacing: 10
        Icon {
            visible: root.iconName.length > 0
            name: root.iconName
            size: 16
            color: !root.enabled ? Theme.textTertiary : (root.danger ? Theme.danger : Theme.textSecondary)
            anchors.verticalCenter: parent.verticalCenter
        }
        Text {
            textFormat: Text.PlainText
            text: root.text
            color: !root.enabled ? Theme.textTertiary : (root.danger ? Theme.danger : Theme.text)
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontSmall + 1
            elide: Text.ElideRight
            anchors.verticalCenter: parent.verticalCenter
        }
    }

    arrow: Icon {
        x: root.width - width - 8
        y: (root.height - height) / 2
        visible: root.subMenu
        name: "chevronRight"
        size: 16
        color: Theme.textSecondary
    }

    indicator: Item {}

    background: Rectangle {
        implicitWidth: 220
        radius: 8
        color: root.highlighted && root.enabled ? "#2EFFFFFF" : "transparent"
    }
}
