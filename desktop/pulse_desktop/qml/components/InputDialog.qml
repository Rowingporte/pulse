import QtQuick
import ".."

PulseDialog {
    id: root
    objectName: "dialog.input"
    property string label
    property var onOk: null
    property alias value: field.text

    function ask(titleText, labelText, initial, callback) {
        title = titleText
        label = labelText
        field.text = initial || ""
        onOk = callback
        open()
        field.selectAll()
        field.forceActiveFocus()
    }

    function accept() {
        const callback = onOk
        const text = field.text
        onOk = null
        close()
        if (callback && text.trim().length > 0)
            callback(text)
    }

    Text {
        textFormat: Text.PlainText
        width: parent.width
        text: root.label
        visible: text.length > 0
        color: Theme.textSecondary
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontSmall + 1
    }

    PulseTextField {
        id: field
        objectName: "dialog.input.field"
        width: parent.width
        onAccepted: root.accept()
    }

    footer: [
        PulseButton { objectName: "dialog.input.cancel"; text: "Annuler"; onClicked: root.close() },
        PulseButton { objectName: "dialog.input.ok"; text: "OK"; primary: true; onClicked: root.accept() }
    ]
}
