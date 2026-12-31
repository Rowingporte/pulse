import QtQuick
import QtQuick.Controls
import ".."
import "../components"

PulseDialog {
    id: root
    objectName: "dialog.message"
    property string text

    function show(titleText, bodyText) {
        title = titleText
        text = bodyText
        open()
    }

    Text {
        textFormat: Text.PlainText
        objectName: "dialog.message.text"
        width: parent.width
        text: root.text
        color: Theme.textSecondary
        wrapMode: Text.WordWrap
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontBody
    }

    footer: [
        PulseButton { objectName: "dialog.message.ok"; text: "OK"; primary: true; onClicked: root.close() }
    ]
}
