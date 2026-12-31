import QtQuick
import ".."

PulseDialog {
    id: root
    objectName: "dialog.confirm"
    property string text
    property string yesText: "Oui"
    property string noText: "Annuler"
    property var onYes: null

    function ask(titleText, bodyText, callback) {
        title = titleText
        text = bodyText
        onYes = callback
        open()
    }

    function accept() {
        const callback = onYes
        onYes = null
        close()
        if (callback)
            callback()
    }

    Text {
        textFormat: Text.PlainText
        width: parent.width
        text: root.text
        color: Theme.textSecondary
        wrapMode: Text.WordWrap
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontBody
    }

    footer: [
        PulseButton { objectName: "dialog.confirm.no"; text: root.noText; onClicked: root.close() },
        PulseButton { objectName: "dialog.confirm.yes"; text: root.yesText; primary: true; onClicked: root.accept() }
    ]
}
