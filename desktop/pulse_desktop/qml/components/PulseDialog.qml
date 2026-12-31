import QtQuick
import QtQuick.Controls
import ".."

Popup {
    id: root
    property string title
    default property alias body: content.data
    property alias footer: footerRow.data

    parent: Overlay.overlay
    modal: true
    focus: true
    anchors.centerIn: parent
    width: Math.min(460, parent ? parent.width - 64 : 460)
    padding: 24
    closePolicy: Popup.CloseOnEscape | Popup.CloseOnPressOutside

    Overlay.modal: Rectangle { color: "#99000000" }

    enter: Transition {
        NumberAnimation { property: "opacity"; from: 0; to: 1; duration: 160 }
        NumberAnimation { property: "scale"; from: 0.96; to: 1; duration: 200; easing.type: Easing.OutCubic }
    }
    exit: Transition { NumberAnimation { property: "opacity"; from: 1; to: 0; duration: 120 } }

    background: Rectangle {
        radius: Theme.radiusL
        color: "#F21C1C1E"
        border.width: 1
        border.color: "#1FFFFFFF"
    }

    contentItem: Column {
        spacing: 16
        Text {
            textFormat: Text.PlainText
            width: parent.width
            text: root.title
            visible: text.length > 0
            color: Theme.text
            wrapMode: Text.WordWrap
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontHeading - 2
            font.weight: Font.Bold
        }
        Column {
            id: content
            width: parent.width
            spacing: 12
        }
        Row {
            id: footerRow
            anchors.right: parent.right
            spacing: 10
        }
    }
}
