import QtQuick
import QtQuick.Effects
import ".."

Item {
    id: root
    objectName: "nowplaying.backdrop"
    property bool animate: false
    property bool effects: true
    readonly property string art: pulse.player.art
    property bool showingA: true
    readonly property alias driftRunning: drift.running
    readonly property int driftPeriod: 45000
    property real driftPhase: 0
    property real driftStamp: 0
    readonly property real driftLevel: (1 - Math.cos(2 * Math.PI * driftPhase / driftPeriod)) / 2
    readonly property real driftZoom: 1 + 0.08 * driftLevel
    readonly property real driftShiftX: -heroSide * 0.025 * driftLevel
    readonly property real driftShiftY: heroSide * 0.015 * driftLevel
    readonly property real heroSide: height
    readonly property int sharpPixels: Math.max(768, Math.min(2048, Math.ceil(heroSide * Screen.devicePixelRatio / 256) * 256))
    readonly property real sideFade: 0.30
    readonly property real topFade: 0.08
    readonly property real bottomFade: 0.30

    clip: true

    function sharpUrlFor(source) {
        return source.length === 0 ? "" : "image://cover/" + sharpPixels + "sq/" + encodeURIComponent(source)
    }
    function blurUrlFor(source) {
        return source.length === 0 ? "" : "image://pulse/blur/" + encodeURIComponent(source)
    }
    function load(layer, source) {
        layer.art = source
        layer.sharpSource = sharpUrlFor(source)
        layer.blurSource = blurUrlFor(source)
    }

    onArtChanged: {
        load(showingA ? layerB : layerA, art)
        if (art.length === 0)
            showingA = !showingA
    }
    Component.onCompleted: load(layerA, art)

    function promote(layer) {
        if (layer.art === root.art)
            root.showingA = layer === layerA
    }

    Rectangle {
        anchors.fill: parent
        color: Theme.bgBottom
    }

    Item {
        id: horizontalMask
        width: root.heroSide
        height: root.heroSide
        visible: false
        layer.enabled: true
        Rectangle {
            anchors.fill: parent
            gradient: Gradient {
                orientation: Gradient.Horizontal
                GradientStop { position: 0.0; color: "#00000000" }
                GradientStop { position: root.sideFade * 0.45; color: "#59000000" }
                GradientStop { position: root.sideFade; color: "#FF000000" }
                GradientStop { position: 1.0 - root.sideFade; color: "#FF000000" }
                GradientStop { position: 1.0 - root.sideFade * 0.45; color: "#59000000" }
                GradientStop { position: 1.0; color: "#00000000" }
            }
        }
    }

    Item {
        id: verticalMask
        width: root.heroSide
        height: root.heroSide
        visible: false
        layer.enabled: true
        Rectangle {
            anchors.fill: parent
            gradient: Gradient {
                GradientStop { position: 0.0; color: "#00000000" }
                GradientStop { position: root.topFade; color: "#FF000000" }
                GradientStop { position: 1.0 - root.bottomFade; color: "#FF000000" }
                GradientStop { position: 1.0 - root.bottomFade * 0.45; color: "#59000000" }
                GradientStop { position: 1.0; color: "#00000000" }
            }
        }
    }

    component CoverLayer: Item {
        id: coverLayer
        property string art: ""
        property string sharpSource: ""
        property string blurSource: ""
        readonly property bool ready: sharp.status === Image.Ready
        anchors.fill: parent
        Behavior on opacity { enabled: root.visible && pulse.nav.windowShown; NumberAnimation { duration: Theme.colorDuration } }

        Image {
            id: blurredCover
            objectName: "backdrop.blur"
            anchors.fill: parent
            source: coverLayer.blurSource
            asynchronous: true
            fillMode: Image.PreserveAspectCrop
            smooth: true
            sourceSize: Qt.size(96, 96)
            visible: !root.effects
        }
        MultiEffect {
            objectName: "backdrop.blurEffect"
            anchors.fill: parent
            source: blurredCover
            visible: root.effects
            layer.enabled: root.effects
            layer.smooth: true
            layer.textureSize: Qt.size(Math.max(1, Math.ceil(width / 2)), Math.max(1, Math.ceil(height / 2)))
            blurEnabled: true
            blur: 1.0
            blurMax: 64
            saturation: 0.15
        }
        Rectangle {
            anchors.fill: parent
            color: "#66000000"
        }

        Item {
            id: hero
            objectName: "backdrop.hero"
            anchors.horizontalCenter: parent.horizontalCenter
            anchors.top: parent.top
            width: root.heroSide
            height: root.heroSide

            Item {
                id: fadedHorizontally
                anchors.fill: parent
                visible: !root.effects
                Image {
                    id: sharp
                    objectName: "backdrop.sharp"
                    anchors.fill: parent
                    source: coverLayer.sharpSource
                    asynchronous: true
                    fillMode: Image.PreserveAspectCrop
                    smooth: true
                    mipmap: true
                    sourceSize: Qt.size(root.sharpPixels, root.sharpPixels)
                    onStatusChanged: {
                        if (status === Image.Ready)
                            root.promote(coverLayer)
                    }
                    transform: [
                        Scale {
                            origin.x: sharp.width / 2
                            origin.y: sharp.height / 2
                            xScale: root.driftZoom
                            yScale: root.driftZoom
                        },
                        Translate { x: root.driftShiftX; y: root.driftShiftY }
                    ]
                }
            }
            Item {
                id: horizontalPass
                anchors.fill: parent
                visible: false
                layer.enabled: root.effects
                MultiEffect {
                    anchors.fill: parent
                    source: fadedHorizontally
                    maskEnabled: true
                    maskSource: horizontalMask
                    maskThresholdMin: 0.5
                    maskSpreadAtMin: 1.0
                }
            }
            MultiEffect {
                anchors.fill: parent
                visible: root.effects
                source: horizontalPass
                maskEnabled: true
                maskSource: verticalMask
                maskThresholdMin: 0.5
                maskSpreadAtMin: 1.0
            }

            Rectangle {
                visible: !root.effects
                anchors.fill: parent
                gradient: Gradient {
                    orientation: Gradient.Horizontal
                    GradientStop { position: 0.0; color: Theme.bgBottom }
                    GradientStop { position: root.sideFade; color: "#00000000" }
                    GradientStop { position: 1.0 - root.sideFade; color: "#00000000" }
                    GradientStop { position: 1.0; color: Theme.bgBottom }
                }
            }
            Rectangle {
                visible: !root.effects
                anchors.left: parent.left
                anchors.right: parent.right
                anchors.top: parent.top
                height: parent.height * root.topFade
                gradient: Gradient {
                    GradientStop { position: 0.0; color: Theme.bgBottom }
                    GradientStop { position: 1.0; color: "#00000000" }
                }
            }
            Rectangle {
                visible: !root.effects
                anchors.left: parent.left
                anchors.right: parent.right
                anchors.bottom: parent.bottom
                height: parent.height * root.bottomFade
                gradient: Gradient {
                    GradientStop { position: 0.0; color: "#00000000" }
                    GradientStop { position: 1.0; color: Theme.bgBottom }
                }
            }
        }
    }

    CoverLayer {
        id: layerA
        opacity: root.showingA ? 1 : 0
    }
    CoverLayer {
        id: layerB
        opacity: root.showingA ? 0 : 1
    }

    onVisibleChanged: if (!visible) driftPhase = 0

    Timer {
        id: drift
        objectName: "backdrop.drift"
        interval: 80
        repeat: true
        running: root.visible && root.animate
        onRunningChanged: root.driftStamp = Date.now()
        onTriggered: {
            const now = Date.now()
            root.driftPhase = (root.driftPhase + Math.min(now - root.driftStamp, 1000)) % root.driftPeriod
            root.driftStamp = now
        }
    }

    Rectangle {
        anchors.fill: parent
        gradient: Gradient {
            GradientStop { position: 0.0; color: "#00000000" }
            GradientStop { position: 0.55; color: "#00000000" }
            GradientStop { position: 0.8; color: "#66000000" }
            GradientStop { position: 1.0; color: "#CC000000" }
        }
    }
}
