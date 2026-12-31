import QtQuick
import ".."
import "../components"

Column {
    property string title
    property string subtitle
    spacing: 4
    Text {
        textFormat: Text.PlainText
        width: parent.width
        text: parent.title
        color: Theme.text
        elide: Text.ElideRight
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontTitle
        font.weight: Font.Bold
        font.letterSpacing: -0.6
    }
    Text {
        textFormat: Text.PlainText
        width: parent.width
        text: parent.subtitle
        visible: text.length > 0
        color: Theme.textSecondary
        elide: Text.ElideRight
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontSmall + 1
    }
}
