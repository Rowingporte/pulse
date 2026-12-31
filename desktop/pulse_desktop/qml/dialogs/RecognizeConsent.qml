import QtQuick
import QtQuick.Controls
import ".."
import "../components"

PulseDialog {
    id: root
    objectName: "dialog.consent"
    property var onYes: null
    title: "Reconnaître un titre"

    function accept() {
        const callback = onYes
        onYes = null
        close()
        if (callback)
            callback()
    }

    Icon {
        name: "shazam"
        size: 36
        color: Theme.accent
    }

    Text {
        textFormat: Text.PlainText
        objectName: "dialog.consent.text"
        width: parent.width
        text: "Pulse enregistre quelques secondes de son et les envoie à Shazam pour trouver le titre.\n\n"
              + "C'est la seule fonction qui envoie du son hors de ton ordinateur. Elle passe par un accès non officiel à Shazam et peut cesser de marcher.\n\nContinuer ?"
        color: Theme.textSecondary
        wrapMode: Text.WordWrap
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontBody
        lineHeight: 1.15
    }

    footer: [
        PulseButton { objectName: "dialog.consent.no"; text: "Non"; onClicked: root.close() },
        PulseButton { objectName: "dialog.consent.yes"; text: "Oui"; primary: true; onClicked: root.accept() }
    ]
}
