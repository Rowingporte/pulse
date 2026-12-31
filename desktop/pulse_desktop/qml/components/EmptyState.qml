import QtQuick
import ".."

Item {
    id: root
    property string text
    property string icon: "note"

    implicitWidth: 360
    implicitHeight: column.implicitHeight

    Column {
        id: column
        anchors.centerIn: parent
        width: Math.min(parent.width, 420)
        spacing: Theme.spacingM
        Icon {
            anchors.horizontalCenter: parent.horizontalCenter
            name: root.icon
            size: 40
            color: Theme.textTertiary
        }
        Text {
            textFormat: Text.PlainText
            width: parent.width
            text: root.text
            color: Theme.textSecondary
            horizontalAlignment: Text.AlignHCenter
            wrapMode: Text.WordWrap
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontBody
            lineHeight: 1.2
        }
    }
}
