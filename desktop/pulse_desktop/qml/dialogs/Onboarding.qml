import QtQuick
import QtQuick.Controls
import ".."
import "../components"

PulseDialog {
    id: root
    objectName: "dialog.onboarding"
    property int page: 0
    readonly property var pages: [
        { "title": "Bienvenue dans Pulse", "icon": "note",
          "text": "Ta musique et YouTube, sans publicité et sans compte.\n\nQuelques réglages rapides, tout reste modifiable ensuite dans ⚙ Réglages." },
        { "title": "Ta musique", "icon": "device",
          "text": "Si tu as des fichiers audio sur ce PC, ajoute leur dossier. Sinon, passe : la recherche YouTube marche sans rien importer." },
        { "title": "PC et téléphone", "icon": "phone",
          "text": "Installe Pulse sur ton téléphone, connecte-le au même Wi-Fi, puis lie-les pour télécommander ce PC et synchroniser favoris, playlists et historique.\n\nCela active un serveur sur ton réseau local. Facultatif." }
    ]
    readonly property bool last: page === pages.length - 1
    width: Math.min(520, parent ? parent.width - 64 : 520)
    closePolicy: Popup.CloseOnEscape
    title: ""

    function go(step) {
        const next = page + step
        if (next >= pages.length) {
            close()
            return
        }
        page = Math.max(0, next)
    }

    function host() {
        return windowProbe.host()
    }

    Item {
        id: windowProbe
        visible: false
        function host() {
            return ApplicationWindow.window ? ApplicationWindow.window.dialogs : null
        }
    }

    onOpened: page = 0
    onClosed: pulse.onboarding.finish()

    Item {
        width: parent.width
        height: Math.max(270, pageColumn.implicitHeight)

        Column {
            id: pageColumn
            width: parent.width
            spacing: 14

            Rectangle {
                width: 56
                height: 56
                radius: 16
                color: Theme.tint(Theme.accent, 0.18)
                Icon {
                    anchors.centerIn: parent
                    name: root.pages[root.page].icon
                    size: 30
                    color: Theme.accent
                }
            }
            Text {
                textFormat: Text.PlainText
                objectName: "dialog.onboarding.title"
                width: parent.width
                text: root.pages[root.page].title
                color: Theme.text
                wrapMode: Text.WordWrap
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontHeading + 2
                font.weight: Font.Bold
            }
            Text {
                textFormat: Text.PlainText
                width: parent.width
                text: root.pages[root.page].text
                color: Theme.textSecondary
                wrapMode: Text.WordWrap
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontBody
                lineHeight: 1.15
            }
            PulseButton {
                objectName: "dialog.onboarding.folder"
                visible: root.page === 1
                text: "＋ Ajouter un dossier de musique…"
                onClicked: pulse.onboarding.addFolder()
            }
            PulseButton {
                objectName: "dialog.onboarding.pair"
                visible: root.page === 2
                text: "☎ Lier un téléphone…"
                onClicked: { const h = root.host(); if (h) h.openPairing() }
            }
        }
    }

    Row {
        anchors.horizontalCenter: parent.horizontalCenter
        spacing: 8
        Repeater {
            model: root.pages.length
            Rectangle {
                required property int index
                width: index === root.page ? 18 : 7
                height: 7
                radius: 3.5
                color: index === root.page ? Theme.text : "#40FFFFFF"
                Behavior on width { NumberAnimation { duration: Theme.durationFast } }
            }
        }
    }

    footer: [
        PulseButton { objectName: "dialog.onboarding.skip"; text: "Passer"; visible: !root.last; onClicked: root.close() },
        PulseButton { objectName: "dialog.onboarding.back"; text: "Retour"; visible: root.page > 0; onClicked: root.go(-1) },
        PulseButton { objectName: "dialog.onboarding.next"; text: root.last ? "Terminer" : "Suivant"; primary: true; onClicked: root.go(1) }
    ]
}
