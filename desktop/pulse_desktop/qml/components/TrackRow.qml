import QtQuick
import QtQuick.Controls
import ".."

Item {
    id: root
    required property int index
    required property string trackId
    required property string title
    required property string artist
    required property string album
    required property string sourceLabel
    required property string durationText
    required property string art
    required property string reason
    required property bool isFav
    required property bool isCurrent
    required property bool downloaded
    required property bool downloading
    required property real progress
    required property string kind
    required property bool selected

    property bool quickActions: false
    property bool reorderable: false
    property bool dropBefore: false
    property bool dropAfter: false
    readonly property bool hovered: mouse.containsMouse
    readonly property bool wide: width > 760

    signal pressed(int modifiers)
    signal activated()
    signal contextMenu(real x, real y)
    signal artistClicked()
    signal favClicked()
    signal nextClicked()
    signal moreClicked(real x, real y)
    signal dragHandleMoved(real y)
    signal dragHandleReleased()

    height: Theme.rowHeight
    objectName: "trackrow." + index

    Rectangle {
        anchors.fill: parent
        anchors.leftMargin: -8
        anchors.rightMargin: -8
        radius: Theme.radiusS
        color: root.selected ? Theme.selection : (root.hovered ? Theme.hover : "transparent")
    }

    Rectangle {
        visible: root.dropBefore
        width: parent.width
        height: 2
        color: Theme.accent
        y: -1
    }
    Rectangle {
        visible: root.dropAfter
        width: parent.width
        height: 2
        color: Theme.accent
        y: parent.height - 1
    }

    MouseArea {
        id: mouse
        anchors.fill: parent
        hoverEnabled: true
        acceptedButtons: Qt.LeftButton | Qt.RightButton
        onPressed: (event) => {
            if (event.button === Qt.LeftButton)
                root.pressed(event.modifiers)
        }
        onClicked: (event) => {
            if (event.button === Qt.RightButton)
                root.contextMenu(event.x, event.y)
        }
        onDoubleClicked: (event) => {
            if (event.button === Qt.LeftButton)
                root.activated()
        }
    }

    Row {
        id: lead
        anchors.left: parent.left
        anchors.verticalCenter: parent.verticalCenter
        spacing: 12

        Item {
            visible: root.reorderable
            width: 20
            height: 44
            Icon {
                anchors.centerIn: parent
                name: "drag"
                size: 18
                color: handle.containsMouse || handle.pressed ? Theme.text : Theme.textTertiary
            }
            MouseArea {
                id: handle
                objectName: "trackrow.handle." + root.index
                anchors.fill: parent
                hoverEnabled: true
                cursorShape: pressed ? Qt.ClosedHandCursor : Qt.OpenHandCursor
                preventStealing: true
                onPositionChanged: (event) => { if (pressed) root.dragHandleMoved(mapToItem(root, event.x, event.y).y) }
                onReleased: root.dragHandleReleased()
            }
        }

        CoverImage {
            source: root.art
            size: 44
            Rectangle {
                anchors.fill: parent
                visible: root.isCurrent
                radius: parent.cornerRadius
                color: "#66000000"
                Icon {
                    anchors.centerIn: parent
                    name: "equalizer"
                    size: 18
                    color: Theme.accent
                }
            }
        }
    }

    Column {
        id: main
        anchors.left: lead.right
        anchors.leftMargin: 12
        anchors.right: albumText.visible ? albumText.left : trail.left
        anchors.rightMargin: 16
        anchors.verticalCenter: parent.verticalCenter
        spacing: 2

        Row {
            width: parent.width
            spacing: 6
            Icon {
                visible: root.isFav
                name: "heart"
                size: 12
                color: Theme.heart
                anchors.verticalCenter: parent.verticalCenter
            }
            Text {
                textFormat: Text.PlainText
                width: parent.width - (root.isFav ? 18 : 0)
                text: root.title
                color: root.isCurrent ? Theme.accent : Theme.text
                elide: Text.ElideRight
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontBody
                font.weight: root.isCurrent ? Font.Bold : Font.Medium
            }
        }
        Text {
            textFormat: Text.PlainText
            width: Math.min(implicitWidth, parent.width)
            text: root.artist
            color: artistMouse.containsMouse ? Theme.text : Theme.textSecondary
            font.underline: artistMouse.containsMouse
            elide: Text.ElideRight
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontSmall
            MouseArea {
                id: artistMouse
                anchors.fill: parent
                enabled: root.artist.length > 0 && root.kind === "track"
                hoverEnabled: true
                cursorShape: Qt.PointingHandCursor
                onClicked: root.artistClicked()
            }
        }
        Text {
            textFormat: Text.PlainText
            width: parent.width
            visible: root.reason.length > 0 && !root.wide
            text: root.reason
            color: Theme.textTertiary
            elide: Text.ElideRight
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontTiny
        }
    }

    Text {
        textFormat: Text.PlainText
        id: albumText
        visible: root.wide
        width: root.width * 0.24
        anchors.right: trail.left
        anchors.rightMargin: 16
        anchors.verticalCenter: parent.verticalCenter
        text: root.reason.length > 0 ? root.reason : root.album
        color: root.reason.length > 0 ? Theme.textSecondary : Theme.textTertiary
        elide: Text.ElideRight
        maximumLineCount: 2
        wrapMode: root.reason.length > 0 ? Text.WordWrap : Text.NoWrap
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontSmall
    }

    Row {
        id: trail
        anchors.right: parent.right
        anchors.verticalCenter: parent.verticalCenter
        spacing: 10

        Rectangle {
            visible: root.sourceLabel.length > 0 && root.width > 560
            anchors.verticalCenter: parent.verticalCenter
            width: sourceText.implicitWidth + 14
            height: 20
            radius: 10
            color: "#14FFFFFF"
            Text {
                textFormat: Text.PlainText
                id: sourceText
                anchors.centerIn: parent
                text: root.sourceLabel
                color: Theme.textSecondary
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontTiny
            }
        }

        Item {
            width: 20
            height: 20
            anchors.verticalCenter: parent.verticalCenter
            ProgressRing {
                anchors.centerIn: parent
                visible: root.downloading
                progress: root.progress
                size: 16
            }
            Icon {
                anchors.centerIn: parent
                visible: root.downloaded && !root.downloading
                name: "download"
                size: 15
                color: Theme.textTertiary
            }
        }

        Text {
            textFormat: Text.PlainText
            width: 44
            anchors.verticalCenter: parent.verticalCenter
            horizontalAlignment: Text.AlignRight
            text: root.durationText
            color: Theme.textTertiary
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontSmall
            font.features: { "tnum": 1 }
        }

        IconButton {
            visible: root.quickActions && root.kind === "track"
            objectName: "trackrow.fav." + root.index
            anchors.verticalCenter: parent.verticalCenter
            width: 30
            height: 30
            icon: root.isFav ? "heart" : "heartOutline"
            iconColor: root.isFav ? Theme.heart : Theme.textSecondary
            iconSize: 17
            tooltip: "Aimer sans lancer"
            onClicked: root.favClicked()
        }

        IconButton {
            visible: root.quickActions && root.kind === "track"
            objectName: "trackrow.next." + root.index
            anchors.verticalCenter: parent.verticalCenter
            width: 30
            height: 30
            icon: "next"
            iconColor: Theme.textSecondary
            iconSize: 17
            tooltip: "Jouer après"
            onClicked: root.nextClicked()
        }

        IconButton {
            objectName: "trackrow.more." + root.index
            anchors.verticalCenter: parent.verticalCenter
            width: 30
            height: 30
            opacity: root.hovered || root.selected || activeFocus ? 1 : 0
            icon: "more"
            iconSize: 18
            iconColor: Theme.textSecondary
            onClicked: root.moreClicked(x + width / 2, y + height)
        }
    }
}
