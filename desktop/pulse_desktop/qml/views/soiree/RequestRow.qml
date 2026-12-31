import QtQuick
import "../.."
import "../../components"

Item {
    id: root
    required property int index
    required property string trackId
    required property string title
    required property string artist
    required property string guest

    width: ListView.view ? ListView.view.width : 400
    height: 58

    Rectangle {
        anchors.fill: parent
        radius: Theme.radiusS
        color: hover.hovered ? "#14FFFFFF" : "transparent"
    }
    HoverHandler { id: hover }

    Text {
        textFormat: Text.PlainText
        id: number
        anchors.left: parent.left
        anchors.leftMargin: 12
        anchors.verticalCenter: parent.verticalCenter
        width: 22
        text: root.index + 1
        color: Theme.textTertiary
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontSmall
        font.features: { "tnum": 1 }
    }

    Column {
        anchors.left: number.right
        anchors.leftMargin: 8
        anchors.right: veto.left
        anchors.rightMargin: 8
        anchors.verticalCenter: parent.verticalCenter
        spacing: 2
        Text {
            textFormat: Text.PlainText
            width: parent.width
            text: root.title + " — " + root.artist
            color: Theme.text
            elide: Text.ElideRight
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontBody - 1
        }
        Text {
            textFormat: Text.PlainText
            width: parent.width
            text: "Demandé par " + root.guest
            color: Theme.textSecondary
            elide: Text.ElideRight
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontSmall - 1
        }
    }

    IconButton {
        id: veto
        objectName: "soiree.veto." + root.index
        anchors.right: parent.right
        anchors.rightMargin: 6
        anchors.verticalCenter: parent.verticalCenter
        icon: "close"
        iconSize: 18
        tooltip: "Retirer le titre choisi"
        onClicked: pulse.soiree.veto(root.trackId)
    }
}
