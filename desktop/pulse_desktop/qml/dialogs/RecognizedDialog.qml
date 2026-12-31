import QtQuick
import QtQuick.Controls
import ".."
import "../components"

PulseDialog {
    id: root
    objectName: "dialog.recognized"
    property var result: null
    readonly property bool found: result !== null && result.found === true
    title: "Titre reconnu"

    Row {
        width: parent.width
        spacing: 16

        CoverImage {
            id: cover
            source: root.result ? root.result.art : ""
            size: 96
        }

        Column {
            width: parent.width - cover.width - parent.spacing
            anchors.verticalCenter: parent.verticalCenter
            spacing: 4
            Text {
                textFormat: Text.PlainText
                objectName: "dialog.recognized.title"
                width: parent.width
                text: root.result ? root.result.title : ""
                color: Theme.text
                wrapMode: Text.WordWrap
                maximumLineCount: 2
                elide: Text.ElideRight
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontHeading
                font.weight: Font.Bold
            }
            Text {
                textFormat: Text.PlainText
                objectName: "dialog.recognized.artist"
                width: parent.width
                text: root.result ? root.result.artist : ""
                color: Theme.text
                elide: Text.ElideRight
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontBody
            }
            Text {
                textFormat: Text.PlainText
                objectName: "dialog.recognized.album"
                width: parent.width
                visible: text.length > 0
                text: root.result && root.result.album ? root.result.album + (root.result.year ? " · " + root.result.year : "") : ""
                color: Theme.textSecondary
                elide: Text.ElideRight
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontSmall
            }
        }
    }

    Text {
        textFormat: Text.PlainText
        objectName: "dialog.recognized.detail"
        width: parent.width
        visible: !root.found
        text: pulse.recognition.detail
        color: Theme.textSecondary
        wrapMode: Text.WordWrap
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontSmall
    }

    footer: [
        PulseButton { objectName: "dialog.recognized.close"; text: "Fermer"; onClicked: root.close() },
        PulseButton {
            objectName: "dialog.recognized.like"
            text: "♥ Ajouter aux favoris"
            enabled: root.found
            onClicked: { pulse.recognition.like(); root.close() }
        },
        PulseButton {
            objectName: "dialog.recognized.play"
            text: "▶ Lire"
            primary: true
            enabled: root.found
            onClicked: { pulse.recognition.play(); root.close() }
        }
    ]
}
