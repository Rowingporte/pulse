import QtQuick
import QtQuick.Controls
import QtQuick.Window
import "components"
import "shell"
import "nowplaying"

ApplicationWindow {
    id: window
    objectName: "main"
    width: 1180
    height: 740
    minimumWidth: 900
    minimumHeight: 600
    visible: startVisible
    title: pulse.player.windowTitle
    color: "#000000"
    font.family: Theme.fontFamily

    property alias dialogs: dialogHost
    property alias toast: toast
    property alias sidebar: sidebar
    property alias nowPlaying: nowPlaying
    property alias moreMenu: bar.moreMenu
    readonly property bool effects: GraphicsInfo.api !== GraphicsInfo.Software
    readonly property bool nowPlayingOpen: pulse.nav.nowPlayingOpen
    readonly property bool shown: visible && visibility !== Window.Minimized && visibility !== Window.Hidden
    readonly property var viewUrls: ({
        "search": "views/SearchView.qml",
        "favorites": "views/TrackListView.qml",
        "library": "views/TrackListView.qml",
        "downloads": "views/TrackListView.qml",
        "history": "views/TrackListView.qml",
        "recognized": "views/TrackListView.qml",
        "playlist": "views/TrackListView.qml",
        "album": "views/TrackListView.qml",
        "fav_album": "views/TrackListView.qml",
        "fav_albums": "views/AlbumsView.qml",
        "settings": "views/SettingsView.qml",
        "soiree": "views/SoireeView.qml"
    })

    Item {
        id: palette
        objectName: "palette"
        visible: false
        property color accent: pulse.theme.accent
        property color accentText: pulse.theme.onAccent
        property color bgTop: pulse.theme.bgTop
        property color bgBottom: pulse.theme.bgBottom
        Behavior on accent { enabled: window.shown; ColorAnimation { duration: Theme.colorDuration } }
        Behavior on accentText { enabled: window.shown; ColorAnimation { duration: Theme.colorDuration } }
        Behavior on bgTop { enabled: window.shown; ColorAnimation { duration: Theme.colorDuration } }
        Behavior on bgBottom { enabled: window.shown; ColorAnimation { duration: Theme.colorDuration } }
    }
    Binding { target: Theme; property: "accent"; value: palette.accent }
    Binding { target: Theme; property: "accentText"; value: palette.accentText }
    Binding { target: Theme; property: "bgTop"; value: palette.bgTop }
    Binding { target: Theme; property: "bgBottom"; value: palette.bgBottom }
    Binding { target: pulse.nav; property: "windowShown"; value: window.shown }

    Component.onCompleted: {
        Theme.source = pulse.theme
        if (pulse.onboarding.needed)
            dialogHost.openOnboarding()
    }

    function textFieldFocused() {
        const item = window.activeFocusItem
        return item !== null && item.cursorPosition !== undefined && item.readOnly !== true
    }

    function handleEscape() {
        const item = window.activeFocusItem
        if (textFieldFocused()) {
            if (item === sidebar.searchItem)
                sidebar.clearSearch()
            else if (item.text && item.text.length > 0)
                item.text = ""
            window.contentItem.forceActiveFocus()
            return
        }
        if (dialogHost.anyOpen) {
            dialogHost.closeAll()
            return
        }
        if (pulse.nav.nowPlayingOpen)
            pulse.nav.closeNowPlaying()
    }

    onActiveFocusItemChanged: pulse.nav.textFocus = textFieldFocused()
    onNowPlayingOpenChanged: if (nowPlayingOpen) Qt.callLater(focusNowPlaying)

    function focusNowPlaying() {
        if (nowPlayingOpen && !dialogHost.anyOpen)
            nowPlaying.focusFlow()
    }

    Connections {
        target: pulse
        function onToastRequested(text, ms) { toast.show(text, ms) }
        function onRaiseRequested() {
            window.show()
            window.raise()
            window.requestActivate()
        }
    }

    Item {
        id: scene
        anchors.fill: parent

        Rectangle {
            anchors.fill: parent
            gradient: Gradient {
                GradientStop { position: 0.0; color: Theme.bgTop }
                GradientStop { position: 0.45; color: Theme.bgBottom }
                GradientStop { position: 1.0; color: "#000000" }
            }
        }

        Backdrop {
            id: backdrop
            anchors.fill: parent
            effects: window.effects
            opacity: window.nowPlayingOpen ? 1 : 0
            visible: opacity > 0
            animate: pulse.player.playing && window.nowPlayingOpen && window.active && window.shown
            Behavior on opacity { NumberAnimation { duration: Theme.durationPanel } }
        }

        Sidebar {
            id: sidebar
            host: dialogHost
            opacity: window.nowPlayingOpen ? 0 : 1
            visible: opacity > 0
            enabled: !window.nowPlayingOpen
            Behavior on opacity { NumberAnimation { duration: Theme.durationView } }
            width: Theme.sidebarWidth
            anchors.left: parent.left
            anchors.top: parent.top
            anchors.bottom: parent.bottom
            anchors.bottomMargin: Theme.barHeight + Theme.barMargin * 2
        }

        Item {
            id: content
            objectName: "content"
            anchors.left: sidebar.right
            anchors.right: parent.right
            anchors.top: parent.top
            anchors.bottom: parent.bottom
            anchors.bottomMargin: Theme.barHeight + Theme.barMargin * 2

            Item {
                id: views
                anchors.fill: parent
                opacity: window.nowPlayingOpen ? 0 : 1
                visible: opacity > 0
                Behavior on opacity { NumberAnimation { duration: Theme.durationView } }

                Loader {
                    id: homeLoader
                    objectName: "view.loader.home"
                    anchors.fill: parent
                    source: "views/HomeView.qml"
                    visible: pulse.nav.kind === "home"
                    onLoaded: { item.kind = "home"; item.arg = null }
                }

                Loader {
                    id: viewLoader
                    objectName: "view.loader"
                    anchors.fill: parent
                    source: window.viewUrls[pulse.nav.kind] || ""
                    visible: pulse.nav.kind !== "home"
                    onLoaded: fade.restart()
                }

                Binding {
                    target: viewLoader.item
                    property: "kind"
                    value: pulse.nav.kind
                    when: viewLoader.item !== null
                }
                Binding {
                    target: viewLoader.item
                    property: "arg"
                    value: pulse.nav.arg
                    when: viewLoader.item !== null
                }

                NumberAnimation {
                    id: fade
                    target: views
                    property: "opacity"
                    from: 0.4
                    to: 1
                    duration: Theme.durationView
                }

                Connections {
                    target: pulse.nav
                    function onChanged() { if (!window.nowPlayingOpen) fade.restart() }
                }
            }
        }

        NowPlaying {
            id: nowPlaying
            anchors.left: parent.left
            anchors.right: parent.right
            anchors.top: parent.top
            anchors.bottom: parent.bottom
            anchors.bottomMargin: Theme.barHeight + Theme.barMargin * 2
            opacity: window.nowPlayingOpen ? 1 : 0
            visible: opacity > 0
            enabled: window.nowPlayingOpen
            Behavior on opacity { NumberAnimation { duration: Theme.durationView } }
        }
    }

    BottomBar {
        id: bar
        host: dialogHost
        blurSource: scene
        effects: window.effects
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.bottom: parent.bottom
        anchors.margins: Theme.barMargin
        height: Theme.barHeight
    }

    UpdateBanner {
        id: updateBanner
        visible: pulse.updates.bannerVisible && !window.nowPlayingOpen
        x: Theme.sidebarWidth + Math.max(0, (parent.width - Theme.sidebarWidth - width) / 2)
        y: 16
        z: 40
    }

    Toast {
        id: toast
        objectName: "toast"
        anchors.horizontalCenter: parent.horizontalCenter
        anchors.bottom: bar.top
        anchors.bottomMargin: 14
        z: 50
    }

    DialogHost {
        id: dialogHost
        z: 100
    }

    Shortcut {
        objectName: "shortcut.toggle"
        sequence: "Space"
        enabled: !pulse.nav.textFocus && !dialogHost.anyOpen
        onActivated: pulse.player.toggle()
    }
    Shortcut {
        objectName: "shortcut.next"
        sequence: "Ctrl+Right"
        enabled: !pulse.nav.textFocus
        onActivated: pulse.player.plainNext()
    }
    Shortcut {
        objectName: "shortcut.prev"
        sequence: "Ctrl+Left"
        enabled: !pulse.nav.textFocus
        onActivated: pulse.player.prev()
    }
    Shortcut {
        sequence: "Ctrl+F"
        onActivated: sidebar.focusSearch()
    }
    Shortcut {
        sequence: "F5"
        onActivated: pulse.refreshDiscoveries()
    }
    Shortcut {
        sequence: "Ctrl+V"
        enabled: !pulse.nav.textFocus && !dialogHost.anyOpen
        onActivated: pulse.pasteLink()
    }
    Shortcut {
        sequence: "Escape"
        onActivated: window.handleEscape()
    }
}
