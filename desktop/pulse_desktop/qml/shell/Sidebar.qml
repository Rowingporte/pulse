import QtQuick
import QtQuick.Controls
import ".."
import "../components"
import "../menus"

Rectangle {
    id: root
    objectName: "sidebar"
    property var host: null
    readonly property string kind: pulse.nav.kind
    readonly property var arg: pulse.nav.arg
    readonly property bool onNowPlaying: pulse.nav.nowPlayingOpen
    property bool syncingSearch: false
    property alias searchItem: search

    function focusSearch() {
        search.forceActiveFocus()
        search.selectAll()
    }

    function runSearch() {
        debounce.stop()
        const text = search.text
        if (text.trim().length > 0) {
            if (pulse.nav.kind !== "search")
                pulse.nav.go("search")
            pulse.search.run(text)
        } else {
            pulse.search.clear()
            if (pulse.nav.kind === "search")
                pulse.nav.back()
        }
    }

    function clearSearch() {
        if (search.text.length > 0) {
            search.text = ""
            runSearch()
        }
    }

    function isActive(kinds) {
        return !onNowPlaying && kinds.indexOf(kind) >= 0
    }

    color: Theme.tint(Theme.black, onNowPlaying ? 0.35 : 0.5)
    Behavior on color { ColorAnimation { duration: Theme.durationPanel } }

    Rectangle {
        anchors.right: parent.right
        width: 1
        height: parent.height
        color: Theme.separator
    }

    Timer {
        id: debounce
        interval: 350
        onTriggered: root.runSearch()
    }

    Connections {
        target: pulse.search
        function onQueryChanged() {
            if (search.text !== pulse.search.query && !search.activeFocus) {
                root.syncingSearch = true
                search.text = pulse.search.query
                root.syncingSearch = false
            }
        }
    }

    SidebarPlaylistMenu { id: playlistMenu; host: root.host }

    Row {
        id: brand
        objectName: "sidebar.brand"
        x: 20
        y: 20
        spacing: 10
        Image {
            source: "image://pulse/logo"
            width: 30
            height: 30
            sourceSize: Qt.size(60, 60)
            smooth: true
            anchors.verticalCenter: parent.verticalCenter
        }
        Text {
            textFormat: Text.PlainText
            text: "Pulse"
            color: Theme.text
            font.family: Theme.fontFamily
            font.pixelSize: 20
            font.weight: Font.ExtraBold
            font.letterSpacing: -0.5
            anchors.verticalCenter: parent.verticalCenter
        }
    }

    PulseTextField {
        id: search
        objectName: "sidebar.search"
        anchors.top: brand.bottom
        anchors.topMargin: 18
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.leftMargin: 10
        anchors.rightMargin: 10
        leftPadding: 32
        rightPadding: 6
        iconName: "search"
        font.pixelSize: Theme.fontSmall
        placeholderText: "Rechercher ou coller un lien"
        onTextEdited: debounce.restart()
        onAccepted: root.runSearch()
        Keys.onEscapePressed: (event) => {
            if (text.length > 0)
                root.clearSearch()
            else
                root.forceActiveFocus()
            event.accepted = true
        }
    }

    Flickable {
        id: scroller
        anchors.top: search.bottom
        anchors.topMargin: 14
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.bottom: footer.top
        anchors.bottomMargin: 6
        contentHeight: entries.implicitHeight
        clip: true
        boundsBehavior: Flickable.StopAtBounds
        ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

        Column {
            id: entries
            width: scroller.width
            leftPadding: 10
            rightPadding: 10
            spacing: 2

            NavEntry {
                objectName: "sidebar.home"
                width: entries.width - 20
                text: "Accueil"
                icon: "home"
                active: root.isActive(["home"])
                onClicked: pulse.nav.go("home")
            }

            Text {
                textFormat: Text.PlainText
                text: "BIBLIOTHÈQUE"
                leftPadding: 12
                topPadding: 16
                bottomPadding: 6
                color: Theme.textTertiary
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontTiny
                font.weight: Font.Bold
                font.letterSpacing: 1
            }
            NavEntry {
                objectName: "sidebar.favorites"
                width: entries.width - 20
                text: "Favoris"
                icon: "heart"
                active: root.isActive(["favorites"])
                onClicked: pulse.nav.go("favorites")
            }
            NavEntry {
                objectName: "sidebar.albums"
                width: entries.width - 20
                text: "Albums"
                icon: "album"
                active: root.isActive(["fav_albums", "fav_album"])
                onClicked: pulse.nav.go("fav_albums")
            }
            NavEntry {
                objectName: "sidebar.device"
                width: entries.width - 20
                text: "Sur cet appareil"
                icon: "device"
                active: root.isActive(["downloads", "library"])
                onClicked: pulse.nav.go("downloads")
            }
            NavEntry {
                objectName: "sidebar.history"
                width: entries.width - 20
                text: "Historique"
                icon: "history"
                active: root.isActive(["history", "recognized"])
                onClicked: pulse.nav.go("history")
            }

            Text {
                textFormat: Text.PlainText
                text: "PLAYLISTS"
                leftPadding: 12
                topPadding: 16
                bottomPadding: 6
                color: Theme.textTertiary
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontTiny
                font.weight: Font.Bold
                font.letterSpacing: 1
            }
            Repeater {
                model: pulse.playlists
                delegate: NavEntry {
                    required property int pid
                    required property string name
                    required property int count
                    required property bool isParty
                    objectName: "sidebar.playlist." + pid
                    width: entries.width - 20
                    text: name
                    icon: isParty ? "party" : "queue"
                    badge: count
                    active: !root.onNowPlaying && root.kind === "playlist" && root.arg === pid
                    onClicked: pulse.nav.go("playlist", pid)
                    onRightClicked: (x, y) => {
                        const p = mapToItem(root, x, y)
                        playlistMenu.openFor(pid, p.x, p.y)
                    }
                }
            }
            NavEntry {
                objectName: "sidebar.newPlaylist"
                width: entries.width - 20
                text: "Nouvelle playlist"
                icon: "add"
                onClicked: if (root.host) root.host.askText("Nouvelle playlist", "Nom :", "", name => pulse.newPlaylist(name))
            }
        }
    }

    Column {
        id: footer
        anchors.left: parent.left
        anchors.right: parent.right
        anchors.bottom: parent.bottom
        anchors.bottomMargin: 12
        leftPadding: 10
        rightPadding: 10
        spacing: 2
        Rectangle {
            width: parent.width - 20
            height: 1
            color: Theme.separator
        }
        Item { width: 1; height: 6 }
        NavEntry {
            objectName: "sidebar.soiree"
            width: footer.width - 20
            text: "Soirée"
            icon: "party"
            active: root.isActive(["soiree"])
            onClicked: pulse.nav.go("soiree")
        }
        NavEntry {
            objectName: "sidebar.settings"
            width: footer.width - 20
            text: "Réglages"
            icon: "settings"
            active: root.isActive(["settings"])
            onClicked: pulse.nav.go("settings")
        }
    }
}
