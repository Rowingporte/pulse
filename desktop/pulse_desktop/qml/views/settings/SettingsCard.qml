import QtQuick
import "../.."

Rectangle {
    id: root
    property string title
    default property alias rows: column.data

    width: parent ? parent.width : 600
    implicitHeight: card.y + card.height
    height: implicitHeight
    color: "transparent"

    Text {
        textFormat: Text.PlainText
        id: heading
        visible: root.title.length > 0
        x: 4
        text: root.title
        color: Theme.textSecondary
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontSmall
        font.weight: Font.DemiBold
        font.capitalization: Font.AllUppercase
        font.letterSpacing: 0.6
    }

    Rectangle {
        id: card
        y: heading.visible ? heading.implicitHeight + 8 : 0
        width: parent.width
        height: column.implicitHeight
        radius: Theme.radiusM
        color: "#14FFFFFF"
        border.width: 1
        border.color: "#12FFFFFF"

        Column {
            id: column
            width: parent.width
        }
    }
}
