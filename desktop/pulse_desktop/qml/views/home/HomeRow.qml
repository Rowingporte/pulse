import QtQuick
import "../.."
import "../../components"

Column {
    id: root
    property string name
    property string title
    property string subtitle
    property string emptyText
    property string refreshTooltip
    property bool busy: false
    property QtObject model: null
    property real cardSize: 208
    property real sideMargin: 32
    signal menuRequested(QtObject listModel, int row, Item source, real x, real y)

    readonly property int count: list.count
    readonly property real pageStep: Math.max(cardSize + list.spacing, list.width - cardSize)

    function scrollBy(delta) {
        const end = Math.max(0, list.contentWidth - list.width)
        scroll.to = Math.max(0, Math.min(end, list.contentX + delta))
        scroll.restart()
    }

    function warmVisible() {
        if (!root.model || list.count === 0)
            return
        const first = Math.max(0, list.indexAt(list.contentX + 1, 1))
        const last = Math.min(list.count, first + Math.ceil(list.width / (cardSize + list.spacing)) + 1)
        for (let r = first; r < last; r++)
            pulse.actions.warm(root.model, r, 3)
    }

    spacing: 12

    Item {
        width: parent.width
        height: Math.max(heading.implicitHeight, 32)

        Column {
            id: heading
            anchors.left: parent.left
            anchors.leftMargin: root.sideMargin
            anchors.right: tools.left
            anchors.rightMargin: 12
            anchors.verticalCenter: parent.verticalCenter
            spacing: 2
            Row {
                spacing: 8
                Text {
                    textFormat: Text.PlainText
                    text: root.title
                    color: Theme.text
                    font.family: Theme.fontFamily
                    font.pixelSize: Theme.fontHeading
                    font.weight: Font.Bold
                    font.letterSpacing: -0.3
                    anchors.verticalCenter: parent.verticalCenter
                }
                IconButton {
                    id: refresh
                    objectName: "home." + root.name + ".refresh"
                    anchors.verticalCenter: parent.verticalCenter
                    implicitWidth: 28
                    implicitHeight: 28
                    icon: "refresh"
                    iconSize: 16
                    iconColor: Theme.textTertiary
                    tooltip: root.refreshTooltip
                    enabled: !root.busy
                    onClicked: pulse.home.refreshRow(root.name)
                    RotationAnimator on rotation {
                        running: root.busy && refresh.visible && pulse.nav.windowShown
                        from: 0
                        to: 360
                        duration: 1000
                        loops: Animation.Infinite
                    }
                }
                Text {
                    textFormat: Text.PlainText
                    visible: root.busy
                    text: "Recherche…"
                    color: Theme.textTertiary
                    font.family: Theme.fontFamily
                    font.pixelSize: Theme.fontSmall
                    anchors.verticalCenter: parent.verticalCenter
                }
            }
            Text {
                textFormat: Text.PlainText
                width: parent.width
                text: root.subtitle
                visible: text.length > 0
                color: Theme.textSecondary
                elide: Text.ElideRight
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontSmall
            }
        }

        Row {
            id: tools
            anchors.right: parent.right
            anchors.rightMargin: root.sideMargin - 8
            anchors.verticalCenter: parent.verticalCenter
            spacing: 4
            visible: list.contentWidth > list.width
            IconButton {
                objectName: "home." + root.name + ".previous"
                implicitWidth: 30
                implicitHeight: 30
                icon: "chevronRight"
                iconSize: 18
                rotation: 180
                enabled: !list.atXBeginning
                onClicked: root.scrollBy(-root.pageStep)
            }
            IconButton {
                objectName: "home." + root.name + ".next"
                implicitWidth: 30
                implicitHeight: 30
                icon: "chevronRight"
                iconSize: 18
                enabled: !list.atXEnd
                onClicked: root.scrollBy(root.pageStep)
            }
        }
    }

    MouseArea {
        id: wheelArea
        width: parent.width
        height: list.count > 0 ? root.cardSize + 100 : emptyLine.implicitHeight + 8
        acceptedButtons: Qt.NoButton
        onWheel: (wheel) => {
            const dx = wheel.pixelDelta.x !== 0 ? wheel.pixelDelta.x : wheel.angleDelta.x
            const dy = wheel.pixelDelta.y !== 0 ? wheel.pixelDelta.y : wheel.angleDelta.y
            if (Math.abs(dx) > Math.abs(dy)) {
                const end = Math.max(0, list.contentWidth - list.width)
                list.contentX = Math.max(0, Math.min(end, list.contentX - dx))
                wheel.accepted = true
            } else {
                wheel.accepted = false
            }
        }

        ListView {
            id: list
            objectName: "home." + root.name + ".list"
            anchors.fill: parent
            visible: count > 0
            orientation: ListView.Horizontal
            interactive: false
            spacing: 20
            leftMargin: root.sideMargin
            rightMargin: root.sideMargin
            clip: true
            reuseItems: true
            cacheBuffer: Math.max(0, width)
            model: root.model
            onContentXChanged: warmTimer.restart()
            onCountChanged: warmTimer.restart()

            delegate: HomeCard {
                id: card
                rowName: root.name
                size: root.cardSize
                onPlay: pulse.actions.activate(root.model, index)
                onArtistClicked: pulse.actions.artistClicked(root.model, index)
                onMenuRequested: (x, y) => root.menuRequested(root.model, index, card, x, y)
                onHoveredChanged: if (hovered) { hoverTimer.row = index; hoverTimer.restart() }
            }
        }

        Text {
            textFormat: Text.PlainText
            id: emptyLine
            objectName: "home." + root.name + ".empty"
            visible: list.count === 0
            x: root.sideMargin
            width: parent.width - root.sideMargin * 2
            text: root.emptyText
            color: Theme.textTertiary
            wrapMode: Text.WordWrap
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontSmall + 1
        }
    }

    NumberAnimation {
        id: scroll
        target: list
        property: "contentX"
        duration: Theme.durationPanel
        easing.type: Easing.OutCubic
    }

    Timer {
        id: warmTimer
        interval: 120
        onTriggered: root.warmVisible()
    }

    Timer {
        id: hoverTimer
        property int row: -1
        interval: 250
        onTriggered: if (row >= 0 && root.model) pulse.actions.warm(root.model, row, 2)
    }
}
