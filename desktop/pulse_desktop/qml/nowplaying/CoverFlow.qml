import QtQuick
import ".."
import "../components"

FocusScope {
    id: root
    objectName: "nowplaying.flowScope"
    property alias view: list
    clip: true
    readonly property real itemSize: Math.max(72, Math.min(150, height - 46))
    readonly property string caption: list.currentItem ? list.currentItem.caption : ""

    function follow() {
        if (pulse.flow.currentRow >= 0)
            list.currentIndex = pulse.flow.currentRow
    }

    function playCurrent() {
        if (list.currentIndex >= 0)
            pulse.player.jump(pulse.flow.indexAt(list.currentIndex))
    }

    Connections {
        target: pulse.flow
        function onCurrentRowChanged() { root.follow() }
        function onCountChanged() { root.follow() }
    }
    Component.onCompleted: follow()

    ListView {
        id: list
        objectName: "nowplaying.flow"
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.top: parent.top
        height: root.itemSize + 12
        orientation: ListView.Horizontal
        model: pulse.flow
        focus: true
        spacing: -root.itemSize * 0.28
        clip: false
        cacheBuffer: root.itemSize * 8
        highlightRangeMode: ListView.StrictlyEnforceRange
        preferredHighlightBegin: width / 2 - root.itemSize / 2
        preferredHighlightEnd: width / 2 + root.itemSize / 2
        highlightMoveDuration: 320
        boundsBehavior: Flickable.StopAtBounds

        Keys.onLeftPressed: decrementCurrentIndex()
        Keys.onRightPressed: incrementCurrentIndex()
        Keys.onReturnPressed: root.playCurrent()
        Keys.onEnterPressed: root.playCurrent()

        WheelHandler {
            acceptedDevices: PointerDevice.Mouse | PointerDevice.TouchPad
            onWheel: (event) => {
                const delta = event.angleDelta.y !== 0 ? event.angleDelta.y : -event.angleDelta.x
                if (delta < 0)
                    list.incrementCurrentIndex()
                else if (delta > 0)
                    list.decrementCurrentIndex()
            }
        }

        delegate: Item {
            id: card
            required property int index
            required property string title
            required property string artist
            required property string art
            required property bool isCurrent
            readonly property string caption: title + (artist.length > 0 ? " · " + artist : "")
            readonly property real offset: (x + width / 2 - list.contentX - list.width / 2) / root.itemSize
            readonly property real distance: Math.min(Math.abs(offset), 7.5)

            objectName: "flow.item." + index
            width: root.itemSize
            height: root.itemSize
            y: 6
            z: 100 - distance * 10
            scale: 1 - Math.min(distance, 3) * 0.08
            opacity: distance > 7 ? Math.max(0, 7.5 - distance) * 2 : 1
            transform: Rotation {
                origin.x: card.width / 2
                origin.y: card.height / 2
                axis { x: 0; y: 1; z: 0 }
                angle: Math.max(-55, Math.min(55, -card.offset * 40))
            }

            CoverImage {
                anchors.fill: parent
                size: root.itemSize
                source: card.art
            }
            Rectangle {
                anchors.fill: parent
                anchors.margins: -3
                radius: 8
                color: "transparent"
                border.width: 2
                border.color: Theme.accent
                visible: card.isCurrent
            }
            Rectangle {
                anchors.fill: parent
                radius: 6
                color: "#000000"
                opacity: Math.min(0.55, card.distance * 0.12)
            }
            MouseArea {
                anchors.fill: parent
                cursorShape: Qt.PointingHandCursor
                onClicked: {
                    list.forceActiveFocus()
                    if (card.index === list.currentIndex)
                        root.playCurrent()
                    else
                        list.currentIndex = card.index
                }
            }
        }
    }

    Text {
        textFormat: Text.PlainText
        objectName: "nowplaying.flowCaption"
        anchors.top: list.bottom
        anchors.topMargin: 10
        anchors.horizontalCenter: parent.horizontalCenter
        width: Math.min(parent.width - 40, 520)
        horizontalAlignment: Text.AlignHCenter
        text: root.caption
        color: Theme.textSecondary
        elide: Text.ElideRight
        font.family: Theme.fontFamily
        font.pixelSize: Theme.fontSmall
    }
}
