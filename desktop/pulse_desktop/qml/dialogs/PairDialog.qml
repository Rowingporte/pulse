import QtQuick
import QtQuick.Controls
import ".."
import "../components"

PulseDialog {
    id: root
    objectName: "dialog.pair"
    readonly property var pairing: pulse.pairing
    width: Math.min(500, parent ? parent.width - 64 : 500)
    title: "Lier un téléphone"

    Connections {
        target: root.pairing
        function onPaired(name) { root.close() }
    }

    Text {
        textFormat: Text.PlainText
        width: parent.width
        visible: root.pairing.code.length > 0
        text: "Sur le téléphone : Pulse → ⚙ Réglages → « Lier un PC », puis saisis ce code."
        color: Theme.textSecondary
        wrapMode: Text.WordWrap
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontBody
    }

    Rectangle {
        width: parent.width
        height: 84
        radius: Theme.radiusM
        color: "#14FFFFFF"
        visible: root.pairing.code.length > 0
        Text {
            textFormat: Text.PlainText
            objectName: "dialog.pair.code"
            anchors.centerIn: parent
            text: root.pairing.code
            color: Theme.text
            font.family: Theme.fontFamily
            font.pixelSize: 44
            font.weight: Font.Bold
            font.letterSpacing: 6
            font.features: { "tnum": 1 }
        }
    }

    Text {
        objectName: "dialog.pair.fingerprint"
        width: parent.width
        visible: root.pairing.fingerprint.length > 0
        textFormat: Text.StyledText
        text: "Vérifie que l'empreinte affichée sur le téléphone est : <b>" + root.pairing.fingerprint.replace(/-/g, "\u2011") + "</b>"
        color: Theme.text
        wrapMode: Text.WordWrap
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontSmall + 1
    }

    TextEdit {
        textFormat: TextEdit.PlainText
        objectName: "dialog.pair.addresses"
        width: parent.width
        visible: root.pairing.code.length > 0
        readOnly: true
        selectByMouse: true
        text: "Adresse (si la détection automatique échoue) : " + root.pairing.addresses + "\nLe code expire dans 5 minutes et ne sert qu'une fois."
        color: Theme.textSecondary
        selectionColor: Theme.accent
        selectedTextColor: Theme.accentText
        wrapMode: TextEdit.Wrap
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontSmall
    }

    Text {
        textFormat: Text.PlainText
        objectName: "dialog.pair.message"
        width: parent.width
        visible: text.length > 0
        text: root.pairing.message
        color: Theme.danger
        wrapMode: Text.WordWrap
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontSmall + 1
    }

    Text {
        textFormat: Text.PlainText
        text: "Appareils liés :"
        color: Theme.text
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontSmall + 1
        font.weight: Font.DemiBold
    }

    Text {
        textFormat: Text.PlainText
        visible: peerList.count === 0
        text: "Aucun appareil lié pour l'instant."
        color: Theme.textTertiary
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontSmall
    }

    ListView {
        id: peerList
        objectName: "dialog.pair.peers"
        width: parent.width
        height: Math.min(contentHeight, 160)
        visible: count > 0
        clip: true
        interactive: contentHeight > height
        model: root.pairing.peers
        delegate: Item {
            id: peer
            required property string deviceId
            required property string name
            required property int index
            width: ListView.view.width
            height: 40
            Rectangle {
                anchors.fill: parent
                radius: Theme.radiusS
                color: peerHover.hovered ? "#14FFFFFF" : "transparent"
            }
            HoverHandler { id: peerHover }
            Text {
                textFormat: Text.PlainText
                anchors.left: parent.left
                anchors.leftMargin: 10
                anchors.right: remove.left
                anchors.verticalCenter: parent.verticalCenter
                text: "☎ " + peer.name
                color: Theme.text
                elide: Text.ElideRight
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontSmall + 1
            }
            IconButton {
                id: remove
                objectName: "dialog.pair.remove." + peer.index
                anchors.right: parent.right
                anchors.verticalCenter: parent.verticalCenter
                width: 32
                height: 32
                icon: "close"
                iconSize: 16
                tooltip: "Retirer l'appareil"
                onClicked: root.pairing.removePeer(peer.deviceId)
            }
        }
    }

    footer: [
        PulseButton { objectName: "dialog.pair.close"; text: "Fermer"; primary: true; onClicked: root.close() }
    ]
}
