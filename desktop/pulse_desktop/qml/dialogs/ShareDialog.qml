import QtQuick
import QtQuick.Controls
import ".."
import "../components"

PulseDialog {
    id: root
    objectName: "dialog.share"
    readonly property var share: pulse.share
    width: Math.min(560, parent ? parent.width - 64 : 560)
    title: "Partager « " + root.share.title + " »"

    Text {
        textFormat: Text.PlainText
        objectName: "dialog.share.count"
        text: root.share.count + " titres"
        color: Theme.textSecondary
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontSmall + 1
    }

    Rectangle {
        width: parent.width
        height: 220
        radius: Theme.radiusM
        color: "#10FFFFFF"
        border.width: 1
        border.color: "#12FFFFFF"
        ListView {
            id: listing
            objectName: "dialog.share.list"
            anchors.fill: parent
            anchors.margins: 6
            clip: true
            model: root.share.lines
            boundsBehavior: Flickable.StopAtBounds
            ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }
            delegate: Text {
                textFormat: Text.PlainText
                required property string modelData
                required property int index
                width: ListView.view.width
                height: 30
                leftPadding: 8
                rightPadding: 8
                verticalAlignment: Text.AlignVCenter
                text: (index + 1) + ".  " + modelData
                color: Theme.text
                elide: Text.ElideRight
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontSmall + 1
            }
        }
    }

    Flow {
        width: parent.width
        spacing: 8
        PulseButton { objectName: "dialog.share.copy"; text: "📋 Copier la liste et les liens"; primary: true; onClicked: root.share.copyText() }
        PulseButton { objectName: "dialog.share.links"; text: "▶ Copier le lien YouTube"; enabled: root.share.hasLinks; onClicked: root.share.copyLinks() }
        PulseButton { objectName: "dialog.share.save"; text: "⤓ Enregistrer en page web…"; onClicked: root.share.savePage() }
    }

    Text {
        textFormat: Text.PlainText
        objectName: "dialog.share.message"
        width: parent.width
        height: Math.max(implicitHeight, 18)
        text: root.share.message
        color: Theme.accent
        wrapMode: Text.WordWrap
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontSmall + 1
    }

    footer: [
        PulseButton { objectName: "dialog.share.close"; text: "Fermer"; onClicked: root.close() }
    ]
}
