import QtQuick
import QtQuick.Controls
import ".."
import "../components"

Item {
    id: root
    property string variant: "pill"
    readonly property bool labelled: variant === "labelled"
    readonly property bool iconOnly: variant === "icon"
    readonly property bool listening: pulse.recognition.state === "listening"
    readonly property alias sourceMenu: sourceMenu

    implicitHeight: labelled ? 38 : 30
    implicitWidth: iconOnly ? implicitHeight : row.implicitWidth + (labelled ? 34 : 22)

    function host() {
        return ApplicationWindow.window ? ApplicationWindow.window.dialogs : null
    }

    readonly property real menuHeight: 2 * 34 + sourceMenu.topPadding + sourceMenu.bottomPadding

    function chooseSource() {
        if (labelled)
            sourceMenu.popup(root, root.width - sourceMenu.width, root.height + 8)
        else
            sourceMenu.popup(root, (root.width - sourceMenu.width) / 2, -root.menuHeight - 18)
    }

    function activate() {
        if (listening) {
            pulse.recognition.stop()
            return
        }
        if (pulse.recognition.consented) {
            chooseSource()
            return
        }
        const h = host()
        if (h)
            h.openConsent(() => { pulse.recognition.consent(); root.chooseSource() })
    }

    Rectangle {
        id: ring
        anchors.centerIn: parent
        width: parent.width
        height: parent.height
        radius: height / 2
        color: "transparent"
        border.width: 2
        border.color: Theme.accent
        visible: root.listening
        opacity: 0
        SequentialAnimation {
            running: root.listening && ring.visible && pulse.nav.windowShown
            loops: Animation.Infinite
            ParallelAnimation {
                NumberAnimation { target: ring; property: "opacity"; from: 0.9; to: 0; duration: 1200; easing.type: Easing.OutCubic }
                NumberAnimation { target: ring; property: "scale"; from: 1; to: 1.35; duration: 1200; easing.type: Easing.OutCubic }
            }
        }
    }

    Rectangle {
        id: body
        anchors.fill: parent
        radius: height / 2
        color: root.listening ? Theme.accent : (mouse.pressed ? Theme.pressed : (mouse.containsMouse ? "#2EFFFFFF" : "#1FFFFFFF"))
        border.width: root.listening ? 0 : 1
        border.color: "#1AFFFFFF"
        Behavior on color { ColorAnimation { duration: Theme.durationFast } }
    }

    Row {
        id: row
        anchors.centerIn: parent
        spacing: 6
        Icon {
            name: root.listening ? "close" : "shazam"
            size: root.labelled ? 18 : 16
            color: root.listening ? Theme.accentText : Theme.text
            anchors.verticalCenter: parent.verticalCenter
        }
        Text {
            textFormat: Text.PlainText
            objectName: root.objectName.length > 0 ? root.objectName + ".label" : ""
            text: root.listening ? "Arrêter" : "Shazam"
            visible: !root.iconOnly
            color: root.listening ? Theme.accentText : Theme.text
            font.family: Theme.fontFamily
            font.pixelSize: root.labelled ? Theme.fontSmall + 1 : Theme.fontSmall
            font.weight: Font.DemiBold
            anchors.verticalCenter: parent.verticalCenter
        }
    }

    MouseArea {
        id: mouse
        anchors.fill: parent
        hoverEnabled: true
        cursorShape: Qt.PointingHandCursor
        onClicked: root.activate()
    }

    Keys.onReturnPressed: root.activate()
    Keys.onSpacePressed: root.activate()
    activeFocusOnTab: true

    ToolTip.visible: mouse.containsMouse && !sourceMenu.opened
    ToolTip.delay: 600
    ToolTip.text: root.listening ? "Arrêter l'écoute" : "Écoute le son de l'ordinateur (ou le micro) et trouve le titre"

    PulseMenu {
        id: sourceMenu
        width: 320
        objectName: root.objectName.length > 0 ? root.objectName + ".menu" : ""
        PulseMenuItem {
            objectName: root.objectName.length > 0 ? root.objectName + ".output" : ""
            text: "Son de l'ordinateur (vidéo, autre lecteur…)"
            iconName: "volume"
            onTriggered: pulse.recognition.start("output")
        }
        PulseMenuItem {
            objectName: root.objectName.length > 0 ? root.objectName + ".mic" : ""
            text: "Micro (musique dans la pièce)"
            iconName: "shazam"
            onTriggered: pulse.recognition.start("mic")
        }
    }

    Connections {
        target: pulse.recognition
        enabled: !root.labelled
        function onRecognized(title, artist, album, year, art, found) {
            const h = root.host()
            if (h)
                h.openRecognized({ "title": title, "artist": artist, "album": album, "year": year, "art": art, "found": found })
        }
    }
}
