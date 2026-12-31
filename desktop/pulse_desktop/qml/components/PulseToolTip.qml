import QtQuick
import QtQuick.Controls
import ".."

ToolTip {
    id: root
    delay: 600
    contentItem: Text {
        textFormat: Text.PlainText
        text: root.text
        color: root.palette.toolTipText
        font: root.font
        wrapMode: Text.Wrap
    }
}
