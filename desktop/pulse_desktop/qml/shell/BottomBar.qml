import QtQuick
import QtQuick.Controls
import QtQuick.Effects
import ".."
import "../components"
import "../menus"

Item {
    id: root
    objectName: "bottombar"
    readonly property int compactBelow: 1100
    property Item blurSource: null
    property var host: null
    property bool effects: true
    readonly property var player: pulse.player
    property int volumeBeforeMute: 80

    implicitHeight: Theme.barHeight

    ShaderEffectSource {
        id: behind
        visible: false
        sourceItem: root.effects ? root.blurSource : null
        sourceRect: Qt.rect(root.x, root.y, root.width, root.height)
        live: true
        recursive: false
    }

    Rectangle {
        id: mask
        anchors.fill: parent
        radius: Theme.radiusBar
        visible: false
        layer.enabled: root.effects
    }

    MultiEffect {
        anchors.fill: parent
        visible: root.effects && root.blurSource !== null
        source: behind
        blurEnabled: true
        blur: 1.0
        blurMax: 48
        saturation: 0.4
        maskEnabled: true
        maskSource: mask
    }

    Rectangle {
        anchors.fill: parent
        radius: Theme.radiusBar
        color: root.effects ? Theme.tint(Theme.bgTop, 0.35) : Qt.rgba(Theme.bgTop.r * 0.5, Theme.bgTop.g * 0.5, Theme.bgTop.b * 0.5, 0.96)
        border.width: 1
        border.color: "#1FFFFFFF"
        Rectangle {
            anchors.fill: parent
            radius: parent.radius
            color: "#59000000"
        }
    }

    property alias moreMenu: moreMenu

    MoreMenu { id: moreMenu; host: root.host }

    Item {
        id: left
        anchors.left: parent.left
        anchors.leftMargin: 12
        anchors.verticalCenter: parent.verticalCenter
        width: Math.min(300, root.width * 0.28)
        height: 52

        CoverImage {
            id: cover
            objectName: "bottombar.cover"
            anchors.verticalCenter: parent.verticalCenter
            source: root.player.art
            size: 52
            opacity: root.player.hasTrack ? 1 : 0.6
            MouseArea {
                anchors.fill: parent
                enabled: root.player.hasTrack
                cursorShape: Qt.PointingHandCursor
                onClicked: pulse.nav.toggleNowPlaying()
            }
            ToolTip.visible: coverHover.hovered && root.player.hasTrack
            ToolTip.delay: 600
            ToolTip.text: "En lecture (plein écran)"
            HoverHandler { id: coverHover }
        }

        Column {
            anchors.left: cover.right
            anchors.leftMargin: 12
            anchors.right: parent.right
            anchors.verticalCenter: parent.verticalCenter
            spacing: 2
            Text {
                textFormat: Text.PlainText
                id: title
                objectName: "bottombar.title"
                width: Math.min(implicitWidth, parent.width)
                text: root.player.hasTrack ? root.player.title : "Rien en lecture"
                color: Theme.text
                elide: Text.ElideRight
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontSmall + 1
                font.weight: Font.DemiBold
                font.underline: titleMouse.containsMouse && root.player.hasTrack
                MouseArea {
                    id: titleMouse
                    objectName: "bottombar.titleArea"
                    anchors.fill: parent
                    hoverEnabled: true
                    enabled: root.player.hasTrack
                    cursorShape: Qt.PointingHandCursor
                    onClicked: root.player.openAlbum()
                }
            }
            Text {
                textFormat: Text.PlainText
                objectName: "bottombar.artist"
                width: Math.min(implicitWidth, parent.width)
                text: root.player.artist
                visible: text.length > 0
                color: artistMouse.containsMouse ? Theme.text : Theme.textSecondary
                elide: Text.ElideRight
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontSmall
                font.underline: artistMouse.containsMouse
                MouseArea {
                    id: artistMouse
                    objectName: "bottombar.artistArea"
                    anchors.fill: parent
                    hoverEnabled: true
                    cursorShape: Qt.PointingHandCursor
                    onClicked: root.player.searchArtist()
                }
            }
        }
    }

    Column {
        id: center
        anchors.horizontalCenter: parent.horizontalCenter
        anchors.verticalCenter: parent.verticalCenter
        width: Math.max(220, Math.min(520, root.width - left.width - right.width - 64))
        spacing: 4

        Row {
            anchors.horizontalCenter: parent.horizontalCenter
            spacing: 14
            IconButton {
                objectName: "bottombar.prev"
                icon: "prev"
                iconSize: 22
                enabled: root.player.hasTrack
                anchors.verticalCenter: parent.verticalCenter
                onClicked: root.player.prev()
            }
            Rectangle {
                id: playButton
                objectName: "bottombar.play"
                width: 40
                height: 40
                radius: 20
                color: playMouse.pressed ? "#DDFFFFFF" : Theme.text
                opacity: root.player.hasTrack ? 1 : 0.5
                anchors.verticalCenter: parent.verticalCenter
                scale: playMouse.pressed ? 0.94 : 1
                Behavior on scale { NumberAnimation { duration: 90 } }
                Icon {
                    anchors.centerIn: parent
                    visible: !root.player.loading
                    name: root.player.playing ? "pause" : "play"
                    size: 22
                    color: "#000000"
                }
                Rectangle {
                    anchors.centerIn: parent
                    visible: root.player.loading
                    width: 16
                    height: 16
                    radius: 8
                    color: "transparent"
                    border.width: 2
                    border.color: "#000000"
                    Rectangle { width: 6; height: 6; radius: 3; color: "#000000"; x: 5; y: -2 }
                    RotationAnimator on rotation { objectName: "bottombar.loadingSpin"; running: root.player.loading && pulse.nav.windowShown; from: 0; to: 360; duration: 900; loops: Animation.Infinite }
                }
                MouseArea {
                    id: playMouse
                    anchors.fill: parent
                    cursorShape: Qt.PointingHandCursor
                    onClicked: root.player.toggle()
                }
            }
            IconButton {
                objectName: "bottombar.next"
                icon: "next"
                iconSize: 22
                enabled: root.player.hasTrack
                anchors.verticalCenter: parent.verticalCenter
                onClicked: root.player.next()
            }
        }

        Row {
            width: parent.width
            spacing: 8
            Text {
                textFormat: Text.PlainText
                objectName: "bottombar.elapsed"
                width: 40
                horizontalAlignment: Text.AlignRight
                anchors.verticalCenter: parent.verticalCenter
                text: root.player.positionText
                color: Theme.textSecondary
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontTiny
                font.features: { "tnum": 1 }
            }
            ScrubBar {
                objectName: "bottombar.scrub"
                width: parent.width - 96
                anchors.verticalCenter: parent.verticalCenter
                enabled: root.player.hasTrack
                trackPosition: root.player.position
                trackDuration: root.player.duration
                onSeekRequested: (fraction) => root.player.seekFraction(fraction)
            }
            Text {
                textFormat: Text.PlainText
                objectName: "bottombar.total"
                width: 40
                anchors.verticalCenter: parent.verticalCenter
                text: root.player.durationText
                color: Theme.textSecondary
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontTiny
                font.features: { "tnum": 1 }
            }
        }
    }

    Row {
        id: right
        anchors.right: parent.right
        anchors.rightMargin: 14
        anchors.verticalCenter: parent.verticalCenter
        spacing: 4

        RecognizeButton {
            objectName: "bottombar.shazam"
            variant: root.width < root.compactBelow ? "icon" : "pill"
            visible: pulse.recognizeAvailable
            anchors.verticalCenter: parent.verticalCenter
        }
        Item { width: 6; height: 1; visible: pulse.recognizeAvailable }
        IconButton {
            objectName: "bottombar.fav"
            icon: root.player.isFav ? "heart" : "heartOutline"
            iconColor: root.player.isFav ? Theme.heart : Theme.text
            tooltip: root.player.isFav ? "Retirer des favoris" : "Ajouter aux favoris"
            enabled: root.player.hasTrack
            anchors.verticalCenter: parent.verticalCenter
            onClicked: root.player.toggleFav()
        }
        IconButton {
            objectName: "bottombar.queue"
            icon: "queue"
            tooltip: "File d'attente"
            checked: pulse.nav.queueOpen
            enabled: root.player.hasTrack
            anchors.verticalCenter: parent.verticalCenter
            onClicked: pulse.nav.queueOpen ? pulse.nav.setQueueOpen(false) : pulse.nav.openNowPlaying(true)
        }
        IconButton {
            id: moreButton
            objectName: "bottombar.more"
            icon: "more"
            tooltip: "Plus d'options"
            anchors.verticalCenter: parent.verticalCenter
            onClicked: moreMenu.popup(moreButton, 0, -moreMenu.implicitHeight - 8)
        }
        IconButton {
            objectName: "bottombar.phone"
            icon: "phone"
            visible: pulse.phonePaired
            tooltip: pulse.phoneTooltip
            anchors.verticalCenter: parent.verticalCenter
            onClicked: if (root.host) root.host.openPairing()
        }
        SpeakersButton {
            objectName: "bottombar.speakers"
            visible: pulse.speakersAvailable
            anchors.verticalCenter: parent.verticalCenter
        }
        IconButton {
            objectName: "bottombar.mute"
            icon: volume.value <= 0 ? "volumeOff" : "volume"
            iconSize: 18
            tooltip: volume.value <= 0 ? "Remettre le son" : "Couper le son"
            anchors.verticalCenter: parent.verticalCenter
            onClicked: {
                if (volume.value > 0) {
                    root.volumeBeforeMute = volume.value
                    volume.value = 0
                } else {
                    volume.value = Math.max(5, root.volumeBeforeMute)
                }
                root.player.setVolume(volume.value)
            }
        }
        Slider {
            id: volume
            objectName: "bottombar.volume"
            width: Math.max(70, Math.min(110, root.width * 0.08))
            anchors.verticalCenter: parent.verticalCenter
            from: 0
            to: 100
            stepSize: 1
            focusPolicy: Qt.NoFocus
            Component.onCompleted: value = root.player.volume
            onMoved: root.player.setVolume(value)
            Connections {
                target: root.player
                function onVolumeChanged() { if (!volume.pressed) volume.value = root.player.volume }
            }
            background: Rectangle {
                x: volume.leftPadding
                y: volume.topPadding + volume.availableHeight / 2 - height / 2
                width: volume.availableWidth
                height: 4
                radius: 2
                color: "#33FFFFFF"
                Rectangle {
                    width: volume.visualPosition * parent.width
                    height: parent.height
                    radius: 2
                    color: volume.hovered || volume.pressed ? Theme.accent : Theme.text
                }
            }
            handle: Rectangle {
                x: volume.leftPadding + volume.visualPosition * (volume.availableWidth - width)
                y: volume.topPadding + volume.availableHeight / 2 - height / 2
                width: 12
                height: 12
                radius: 6
                color: Theme.text
                visible: volume.hovered || volume.pressed
            }
        }
    }
}
