import QtQuick
import QtQuick.Controls
import ".."
import "../components"
import "../views/settings"

IconButton {
    id: root
    icon: "output"
    tooltip: pulse.soiree.speakersActive ? "Plusieurs enceintes actives" : "Sortie audio : jouer sur plusieurs enceintes"
    checked: pulse.soiree.speakersActive
    readonly property alias popover: popover
    onClicked: popover.opened ? popover.close() : popover.open()

    Popup {
        id: popover
        objectName: "speakers.popover"
        y: -height - 14
        x: root.width - width + 8
        width: 460
        padding: 18
        onAboutToShow: pulse.soiree.refreshSpeakers()
        closePolicy: Popup.CloseOnEscape | Popup.CloseOnPressOutsideParent

        enter: Transition {
            NumberAnimation { property: "opacity"; from: 0; to: 1; duration: 140 }
            NumberAnimation { property: "scale"; from: 0.97; to: 1; duration: 180; easing.type: Easing.OutCubic }
        }
        exit: Transition { NumberAnimation { property: "opacity"; from: 1; to: 0; duration: 110 } }

        background: Rectangle {
            radius: Theme.radiusL
            color: "#F2232326"
            border.width: 1
            border.color: "#26FFFFFF"
        }

        contentItem: Column {
            spacing: 12

            Row {
                width: parent.width
                spacing: 10
                Icon {
                    name: "output"
                    size: 22
                    color: pulse.soiree.speakersActive ? Theme.accent : Theme.text
                    anchors.verticalCenter: parent.verticalCenter
                }
                Text {
                    textFormat: Text.PlainText
                    text: "Jouer sur plusieurs sorties à la fois"
                    color: Theme.text
                    font.family: Theme.fontFamily
                    font.pixelSize: Theme.fontBody
                    font.weight: Font.Bold
                    anchors.verticalCenter: parent.verticalCenter
                }
            }

            Text {
                textFormat: Text.PlainText
                width: parent.width
                text: "Coche les sorties, règle chaque volume. Si l'une joue en avance sur les autres, augmente son retard."
                color: Theme.textSecondary
                wrapMode: Text.WordWrap
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontSmall
            }

            Row {
                width: parent.width
                visible: list.count > 0
                Text { textFormat: Text.PlainText; width: 200; text: "Sortie"; color: Theme.textTertiary; font.family: Theme.fontFamily; font.pixelSize: Theme.fontTiny; font.weight: Font.DemiBold }
                Text { textFormat: Text.PlainText; width: 120; text: "Volume"; color: Theme.textTertiary; font.family: Theme.fontFamily; font.pixelSize: Theme.fontTiny; font.weight: Font.DemiBold }
                Text { textFormat: Text.PlainText; text: "Retard"; color: Theme.textTertiary; font.family: Theme.fontFamily; font.pixelSize: Theme.fontTiny; font.weight: Font.DemiBold }
            }

            ListView {
                id: list
                objectName: "speakers.list"
                width: parent.width
                height: Math.min(contentHeight, 4 * 48)
                interactive: contentHeight > height
                clip: true
                model: pulse.soiree.speakers
                delegate: Item {
                    id: speaker
                    required property int index
                    required property string name
                    required property string label
                    required property bool on
                    required property int volume
                    required property int delay
                    width: ListView.view.width
                    height: 48

                    function push() {
                        pulse.soiree.setSpeaker(speaker.name, toggle.checked, slider.value, spin.value)
                    }

                    Toggle {
                        id: toggle
                        objectName: "speakers.on." + speaker.index
                        anchors.left: parent.left
                        anchors.verticalCenter: parent.verticalCenter
                        checked: speaker.on
                        onToggled: (value) => { checked = value; speaker.push() }
                    }
                    Text {
                        textFormat: Text.PlainText
                        anchors.left: toggle.right
                        anchors.leftMargin: 10
                        anchors.verticalCenter: parent.verticalCenter
                        width: 200 - toggle.width - 16
                        text: speaker.label
                        color: toggle.checked ? Theme.text : Theme.textSecondary
                        elide: Text.ElideRight
                        font.family: Theme.fontFamily
                        font.pixelSize: Theme.fontSmall + 1
                    }
                    Slider {
                        id: slider
                        objectName: "speakers.volume." + speaker.index
                        x: 200
                        width: 110
                        anchors.verticalCenter: parent.verticalCenter
                        from: 0
                        to: 100
                        stepSize: 1
                        value: speaker.volume
                        focusPolicy: Qt.NoFocus
                        onMoved: speaker.push()
                        background: Rectangle {
                            x: slider.leftPadding
                            y: slider.topPadding + slider.availableHeight / 2 - height / 2
                            width: slider.availableWidth
                            height: 4
                            radius: 2
                            color: "#33FFFFFF"
                            Rectangle {
                                width: slider.visualPosition * parent.width
                                height: parent.height
                                radius: 2
                                color: toggle.checked ? Theme.accent : Theme.textSecondary
                            }
                        }
                        handle: Rectangle {
                            x: slider.leftPadding + slider.visualPosition * (slider.availableWidth - width)
                            y: slider.topPadding + slider.availableHeight / 2 - height / 2
                            width: 14
                            height: 14
                            radius: 7
                            color: Theme.text
                        }
                    }
                    SpinBox {
                        id: spin
                        objectName: "speakers.delay." + speaker.index
                        anchors.right: parent.right
                        anchors.verticalCenter: parent.verticalCenter
                        width: 112
                        height: 32
                        from: 0
                        to: pulse.soiree.maxDelay
                        stepSize: 10
                        editable: true
                        value: speaker.delay
                        onValueModified: speaker.push()
                        textFromValue: (value, locale) => value + " ms"
                        valueFromText: (text, locale) => parseInt(text) || 0
                        font.family: Theme.fontFamily
                        font.pixelSize: Theme.fontSmall
                        background: Rectangle { radius: Theme.radiusS; color: "#1AFFFFFF" }
                        contentItem: TextInput {
                            text: spin.displayText
                            color: Theme.text
                            font: spin.font
                            horizontalAlignment: Qt.AlignHCenter
                            verticalAlignment: Qt.AlignVCenter
                            readOnly: !spin.editable
                            validator: spin.validator
                            inputMethodHints: Qt.ImhFormattedNumbersOnly
                            selectByMouse: true
                        }
                        up.indicator: Item {
                            x: spin.width - width
                            width: 28
                            height: spin.height
                            Text { textFormat: Text.PlainText; anchors.centerIn: parent; text: "+"; color: spin.up.pressed ? Theme.accent : Theme.text; font.pixelSize: 16 }
                        }
                        down.indicator: Item {
                            width: 28
                            height: spin.height
                            Text { textFormat: Text.PlainText; anchors.centerIn: parent; text: "−"; color: spin.down.pressed ? Theme.accent : Theme.text; font.pixelSize: 16 }
                        }
                    }
                }
            }

            Text {
                textFormat: Text.PlainText
                objectName: "speakers.message"
                width: parent.width
                visible: text.length > 0
                text: pulse.soiree.speakersMessage
                color: Theme.danger
                wrapMode: Text.WordWrap
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontSmall
            }

            Item {
                width: parent.width
                height: 36
                PulseButton {
                    objectName: "speakers.refresh"
                    anchors.left: parent.left
                    text: "⟳ Actualiser"
                    onClicked: pulse.soiree.refreshSpeakers()
                }
                PulseButton {
                    objectName: "speakers.toggle"
                    anchors.right: parent.right
                    primary: !pulse.soiree.speakersActive
                    text: pulse.soiree.speakersActive ? "Arrêter (sortie normale)" : "Activer"
                    onClicked: pulse.soiree.toggleSpeakers()
                }
            }
        }
    }
}
