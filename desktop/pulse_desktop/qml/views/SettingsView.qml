import QtQuick
import QtQuick.Controls
import ".."
import "../components"
import "../shell"
import "settings"

Item {
    id: root
    objectName: "view.settings"
    property string kind
    property var arg
    property bool advancedOpen: false
    readonly property var settings: pulse.settings
    readonly property bool linux: !pulse.isWindows
    readonly property var fadeChoices: [["0", "Aucun"], ["2", "2 s"], ["3", "3 s"], ["5", "5 s"], ["8", "8 s"]]

    function host() {
        return ApplicationWindow.window ? ApplicationWindow.window.dialogs : null
    }

    Connections {
        target: root.settings
        function onAlert(title, text) {
            const h = root.host()
            if (!h)
                return
            const d = h.lazy("MessageDialog")
            d.show(title, text)
        }
        function onConfirmRestore(title, text) {
            const h = root.host()
            if (h)
                h.confirm(title, text, () => root.settings.confirmPendingRestore())
        }
    }

    Flickable {
        id: flick
        objectName: "settings.flick"
        anchors.fill: parent
        contentWidth: width
        contentHeight: page.implicitHeight + 64
        clip: true
        boundsBehavior: Flickable.StopAtBounds
        ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

        Column {
            id: page
            x: 32
            y: 32
            width: Math.min(720, flick.width - 64)
            spacing: 22

            ViewHeader {
                width: parent.width
                title: "Réglages"
                subtitle: "Tout s'applique tout de suite."
            }

            SettingsCard {
                title: "Lecture"
                SettingRow {
                    text: "Normaliser le volume entre les titres (-14 LUFS)"
                    Toggle { objectName: "settings.norm"; checked: root.settings.norm; onToggled: (on) => root.settings.setFlag("norm", on) }
                }
                Separator {}
                SettingRow {
                    text: "Préférer ma version locale d'un titre YouTube"
                    Toggle { objectName: "settings.prefer_local"; checked: root.settings.preferLocal; onToggled: (on) => root.settings.setFlag("prefer_local", on) }
                }
            }

            SettingsCard {
                objectName: "settings.autoPause"
                title: "Pause automatique"
                visible: root.linux
                SettingRow {
                    text: "Pause auto quand une autre appli joue du son (vidéo YouTube, film…)"
                    Toggle { objectName: "settings.focus_pause"; checked: root.settings.focusPause; onToggled: (on) => root.settings.setFlag("focus_pause", on) }
                }
                Separator {}
                SettingRow {
                    text: "Baisser le volume pendant les appels / messages vocaux (Discord, Zoom…)"
                    Toggle { objectName: "settings.focus_duck"; checked: root.settings.focusDuck; onToggled: (on) => root.settings.setFlag("focus_duck", on) }
                }
                Separator {}
                SettingRow {
                    text: "Pause au verrouillage de la session, reprise au déverrouillage"
                    Toggle { objectName: "settings.lock_pause"; checked: root.settings.lockPause; onToggled: (on) => root.settings.setFlag("lock_pause", on) }
                }
                Separator {}
                SettingRow {
                    text: "Pause si le casque / Bluetooth se déconnecte, reprise au retour"
                    Toggle { objectName: "settings.device_pause"; checked: root.settings.devicePause; onToggled: (on) => root.settings.setFlag("device_pause", on) }
                }
            }

            SettingsCard {
                objectName: "settings.updates"
                title: "Mises à jour"
                SettingRow {
                    text: "Vérifier les mises à jour"
                    detail: "Au plus une fois par jour, au démarrage · version installée " + pulse.updates.version
                    Toggle { objectName: "settings.update_check"; checked: pulse.updates.enabled; onToggled: (on) => pulse.updates.setEnabled(on) }
                }
                Separator {}
                SettingRow {
                    objectName: "settings.updateRow"
                    text: "Version " + pulse.updates.version
                    detail: pulse.updates.status
                    PulseButton {
                        objectName: "settings.check_update"
                        text: pulse.updates.checking ? "Recherche…" : "Rechercher une mise à jour"
                        enabled: !pulse.updates.checking && pulse.updates.state !== "downloading" && pulse.updates.state !== "installing"
                        onClicked: pulse.updates.checkNow()
                    }
                }
            }

            Rectangle {
                id: advancedToggle
                objectName: "settings.advanced"
                width: parent.width
                height: 48
                radius: Theme.radiusM
                color: advancedMouse.containsMouse ? "#1AFFFFFF" : "#0FFFFFFF"
                Text {
                    textFormat: Text.PlainText
                    anchors.left: parent.left
                    anchors.leftMargin: 18
                    anchors.verticalCenter: parent.verticalCenter
                    text: "Avancé"
                    color: Theme.text
                    font.family: Theme.fontFamily
                    font.pixelSize: Theme.fontBody
                    font.weight: Font.DemiBold
                }
                Icon {
                    anchors.right: parent.right
                    anchors.rightMargin: 16
                    anchors.verticalCenter: parent.verticalCenter
                    name: root.advancedOpen ? "chevronDown" : "chevronRight"
                    size: 20
                    color: Theme.textSecondary
                }
                MouseArea {
                    id: advancedMouse
                    anchors.fill: parent
                    hoverEnabled: true
                    cursorShape: Qt.PointingHandCursor
                    onClicked: root.advancedOpen = !root.advancedOpen
                }
            }

            Column {
                id: advanced
                objectName: "settings.advancedSection"
                width: parent.width
                spacing: 22
                visible: root.advancedOpen

                SettingsCard {
                    title: root.linux ? "Fondu et pause auto" : "Fondu"
                    SettingRow {
                        id: fadeRow
                        text: "Fondu entre les titres"
                        Row {
                            spacing: 6
                            Repeater {
                                model: root.fadeChoices
                                Chip {
                                    required property var modelData
                                    objectName: "settings.fade." + modelData[0]
                                    text: modelData[1]
                                    checked: root.settings.fade === modelData[0]
                                    onClicked: root.settings.setValue("fade", modelData[0])
                                }
                            }
                        }
                    }
                    Separator { visible: root.linux }
                    SettingRow {
                        objectName: "settings.ignoreRow"
                        visible: root.linux
                        height: visible ? implicitHeight : 0
                        text: "Applis ignorées par la pause auto"
                        detail: "Elles peuvent jouer du son sans mettre Pulse en pause."
                        PulseTextField {
                            id: ignoreField
                            objectName: "settings.ignore_apps"
                            width: 330
                            placeholderText: "ex. Spotify, mpv (séparés par des virgules)"
                            Component.onCompleted: text = root.settings.ignoreApps
                            onEditingFinished: if (text !== root.settings.ignoreApps) root.settings.setValue("ignore_apps", text)
                            Connections {
                                target: root.settings
                                function onChanged() {
                                    if (!ignoreField.activeFocus && ignoreField.text !== root.settings.ignoreApps)
                                        ignoreField.text = root.settings.ignoreApps
                                }
                            }
                        }
                    }
                }

                SettingsCard {
                    title: "Téléphone"
                    SettingRow {
                        text: "Liaison avec le téléphone sur le réseau local (télécommande + synchro)"
                        detail: root.settings.lanRunning ? "Active · port " + root.settings.lanPort : "Désactivée"
                        Toggle { objectName: "settings.lan_enabled"; checked: root.settings.lanEnabled; onToggled: (on) => root.settings.setFlag("lan_enabled", on) }
                    }
                    Separator {}
                    SettingRow {
                        text: "Téléphone"
                        detail: pulse.phoneTooltip
                        PulseButton {
                            objectName: "settings.pair"
                            text: "☎ Lier un téléphone…"
                            onClicked: { const h = root.host(); if (h) h.openPairing() }
                        }
                    }
                }

                SettingsCard {
                    title: "Sauvegarde"
                    SettingRow {
                        text: "Favoris, playlists, avis, historique et réglages"
                        detail: "La restauration fusionne : rien n'est supprimé."
                        Row {
                            spacing: 8
                            PulseButton {
                                objectName: "settings.backup"
                                text: "⤓ Sauvegarder…"
                                onClicked: root.settings.backup()
                                ToolTip.visible: backupHover.hovered
                                ToolTip.delay: 600
                                ToolTip.text: "Exporte favoris, playlists, avis, historique et réglages dans un fichier JSON"
                                HoverHandler { id: backupHover }
                            }
                            PulseButton {
                                objectName: "settings.restore"
                                text: "♻ Restaurer…"
                                onClicked: root.settings.restore()
                                ToolTip.visible: restoreHover.hovered
                                ToolTip.delay: 600
                                ToolTip.text: "Réimporte une sauvegarde (fusion : rien n'est supprimé)"
                                HoverHandler { id: restoreHover }
                            }
                        }
                    }
                }
            }
        }
    }
}
