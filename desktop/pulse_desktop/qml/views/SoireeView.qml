import QtQuick
import QtQuick.Controls
import ".."
import "../components"
import "../shell"
import "soiree"

Item {
    id: root
    objectName: "view.soiree"
    property string kind
    property var arg
    readonly property var soiree: pulse.soiree

    function host() {
        return ApplicationWindow.window ? ApplicationWindow.window.dialogs : null
    }

    Connections {
        target: root.soiree
        function onEnded(title, ids) {
            const h = root.host()
            if (h)
                h.openShareTracks(title, ids)
        }
    }

    ViewHeader {
        id: header
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.top: parent.top
        anchors.margins: 32
        title: root.soiree.running ? root.soiree.title : "Soirée"
        subtitle: root.soiree.running ? "Tes invités ajoutent leurs titres depuis leur téléphone, chacun son tour."
                                      : "Tes invités choisissent la musique depuis leur téléphone."
    }

    Item {
        id: idle
        objectName: "soiree.idle"
        visible: !root.soiree.running
        anchors.top: header.bottom
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.bottom: parent.bottom
        anchors.margins: 32

        Column {
            anchors.centerIn: parent
            width: Math.min(460, parent.width)
            spacing: 18

            Rectangle {
                anchors.horizontalCenter: parent.horizontalCenter
                width: 96
                height: 96
                radius: 28
                color: Theme.tint(Theme.accent, 0.18)
                Icon {
                    anchors.centerIn: parent
                    name: "party"
                    size: 52
                    color: Theme.accent
                }
            }
            Text {
                textFormat: Text.PlainText
                width: parent.width
                text: "Lance la soirée : un QR code apparaît, tes invités le scannent sur le même Wi-Fi et ajoutent leurs titres. "
                      + "Pulse les joue chacun son tour et complète avec des titres proches."
                color: Theme.textSecondary
                horizontalAlignment: Text.AlignHCenter
                wrapMode: Text.WordWrap
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontBody
                lineHeight: 1.2
            }
            PulseButton {
                objectName: "soiree.start"
                anchors.horizontalCenter: parent.horizontalCenter
                text: "Lancer la soirée"
                icon: "party"
                primary: true
                implicitHeight: 42
                onClicked: root.soiree.start()
            }
        }
    }

    Item {
        id: live
        objectName: "soiree.live"
        visible: root.soiree.running
        anchors.top: header.bottom
        anchors.topMargin: 24
        anchors.left: parent.left
        anchors.leftMargin: 32
        anchors.right: parent.right
        anchors.rightMargin: 32
        anchors.bottom: parent.bottom
        anchors.bottomMargin: 24

        QrCard {
            id: qrCard
            anchors.left: parent.left
            anchors.top: parent.top
            width: Math.min(320, Math.max(260, parent.width * 0.38))
            source: root.soiree.qrSource
            url: root.soiree.url
        }

        Item {
            anchors.left: qrCard.right
            anchors.leftMargin: 28
            anchors.right: parent.right
            anchors.top: parent.top
            anchors.bottom: parent.bottom

            Text {
                textFormat: Text.PlainText
                id: requestsTitle
                anchors.left: parent.left
                anchors.top: parent.top
                text: "Demandes"
                color: Theme.text
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontHeading
                font.weight: Font.Bold
            }
            Text {
                textFormat: Text.PlainText
                anchors.left: requestsTitle.right
                anchors.leftMargin: 10
                anchors.baseline: requestsTitle.baseline
                text: requests.count > 0 ? requests.count + " en attente" : ""
                color: Theme.textSecondary
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontSmall + 1
            }

            ListView {
                id: requests
                objectName: "soiree.requests"
                anchors.top: requestsTitle.bottom
                anchors.topMargin: 12
                anchors.left: parent.left
                anchors.right: parent.right
                anchors.bottom: endButton.top
                anchors.bottomMargin: 16
                clip: true
                model: root.soiree.requests
                boundsBehavior: Flickable.StopAtBounds
                ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }
                delegate: RequestRow {}
            }

            EmptyState {
                anchors.centerIn: requests
                width: requests.width - 40
                visible: requests.count === 0
                icon: "queue"
                text: "Aucune demande pour l'instant. Les titres ajoutés par tes invités apparaîtront ici."
            }

            PulseButton {
                id: endButton
                objectName: "soiree.stop"
                anchors.right: parent.right
                anchors.bottom: parent.bottom
                text: "Terminer la soirée"
                danger: true
                onClicked: root.soiree.stop()
            }
        }
    }
}
