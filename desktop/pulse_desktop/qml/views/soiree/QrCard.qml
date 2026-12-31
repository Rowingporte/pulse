import QtQuick
import QtQuick.Controls
import "../.."
import "../../components"

Rectangle {
    id: root
    property string source
    property string url

    implicitWidth: 320
    implicitHeight: column.implicitHeight + 40
    radius: Theme.radiusL
    color: "#14FFFFFF"
    border.width: 1
    border.color: "#14FFFFFF"

    Column {
        id: column
        x: 20
        y: 20
        width: parent.width - 40
        spacing: 12

        Text {
            textFormat: Text.PlainText
            width: parent.width
            text: "Scannez pour ajouter vos titres"
            color: Theme.text
            horizontalAlignment: Text.AlignHCenter
            wrapMode: Text.WordWrap
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontHeading - 2
            font.weight: Font.Bold
        }

        Rectangle {
            anchors.horizontalCenter: parent.horizontalCenter
            width: Math.min(parent.width, 240)
            height: width
            radius: Theme.radiusM
            color: "#FFFFFF"
            Image {
                id: qr
                objectName: "soiree.qr"
                anchors.fill: parent
                anchors.margins: 10
                source: root.source
                asynchronous: true
                cache: false
                smooth: false
                fillMode: Image.PreserveAspectFit
            }
        }

        Text {
            textFormat: Text.PlainText
            width: parent.width
            text: "Même Wi-Fi que ce PC"
            color: Theme.textSecondary
            horizontalAlignment: Text.AlignHCenter
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontSmall
        }

        TextEdit {
            textFormat: TextEdit.PlainText
            objectName: "soiree.url"
            width: parent.width
            readOnly: true
            selectByMouse: true
            text: root.url
            color: Theme.text
            selectionColor: Theme.accent
            selectedTextColor: Theme.accentText
            horizontalAlignment: TextEdit.AlignHCenter
            wrapMode: TextEdit.Wrap
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontSmall
        }

        PulseButton {
            objectName: "soiree.copyUrl"
            anchors.horizontalCenter: parent.horizontalCenter
            text: "Copier l'adresse"
            onClicked: pulse.soiree.copyUrl()
        }
    }
}
