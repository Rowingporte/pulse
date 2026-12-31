import QtQuick
import QtQuick.Controls
import "../.."
import "../../components"

Column {
    id: root
    property string kind
    property bool reorderable: false
    property Flickable view: null
    property real shownHeight: 0
    readonly property var lib: pulse.library
    readonly property bool deviceView: kind === "downloads" || kind === "library"
    readonly property bool historyView: kind === "history" || kind === "recognized"
    readonly property bool albumView: kind === "album" || kind === "fav_album"
    readonly property bool filterable: kind !== "album"

    function dialogs() {
        return ApplicationWindow.window ? ApplicationWindow.window.dialogs : null
    }

    spacing: 0
    bottomPadding: 6

    onHeightChanged: {
        if (view && view.contentY <= -shownHeight + 1)
            view.contentY = -height
        shownHeight = height
    }

    Item { width: 1; height: 28 }

    Row {
        id: hero
        objectName: "library.hero"
        visible: root.lib.hero
        width: parent.width
        height: visible ? Math.max(cover.height, heroText.implicitHeight) : 0
        spacing: 28

        HeroCover {
            id: cover
            objectName: "library.cover"
            size: root.width > 820 ? 232 : 184
            kind: root.kind
            arts: root.lib.coverArts
        }

        Column {
            id: heroText
            width: hero.width - cover.width - hero.spacing
            anchors.bottom: parent.bottom
            spacing: 4

            Text {
                textFormat: Text.PlainText
                width: parent.width
                text: root.lib.meta
                visible: text.length > 0
                color: Theme.textSecondary
                elide: Text.ElideRight
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontTiny
                font.weight: Font.Bold
                font.letterSpacing: 1.4
            }
            Text {
                textFormat: Text.PlainText
                objectName: "library.heroTitle"
                width: parent.width
                text: root.lib.title
                color: Theme.text
                elide: Text.ElideRight
                maximumLineCount: 2
                wrapMode: Text.WordWrap
                font.family: Theme.fontFamily
                font.pixelSize: root.width > 820 ? 40 : 32
                font.weight: Font.Bold
                font.letterSpacing: -0.8
                lineHeight: 0.95
            }
            Text {
                textFormat: Text.PlainText
                objectName: "library.artist"
                width: Math.min(implicitWidth, parent.width)
                text: root.lib.artist
                visible: text.length > 0
                color: Theme.accent
                elide: Text.ElideRight
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontHeading
                font.weight: Font.Medium
                font.underline: artistMouse.containsMouse
                MouseArea {
                    id: artistMouse
                    anchors.fill: parent
                    hoverEnabled: true
                    cursorShape: Qt.PointingHandCursor
                    onClicked: root.lib.searchArtist()
                }
            }
            Text {
                textFormat: Text.PlainText
                objectName: "library.detail"
                width: parent.width
                text: root.lib.detail
                visible: text.length > 0
                color: Theme.textSecondary
                elide: Text.ElideRight
                font.family: Theme.fontFamily
                font.pixelSize: Theme.fontSmall
            }
            Item { width: 1; height: 14 }
            Loader {
                width: parent.width
                active: root.lib.hero
                sourceComponent: actions
            }
        }
    }

    Column {
        id: plain
        visible: !root.lib.hero
        width: parent.width
        spacing: 6

        Text {
            textFormat: Text.PlainText
            objectName: "library.title"
            width: parent.width
            text: root.lib.title
            color: Theme.text
            elide: Text.ElideRight
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontTitle
            font.weight: Font.Bold
            font.letterSpacing: -0.6
        }

        Row {
            objectName: "library.chips"
            visible: root.deviceView || root.historyView
            spacing: 8
            topPadding: 6
            bottomPadding: 4
            Chip {
                objectName: "library.chip.downloads"
                visible: root.deviceView
                text: "Téléchargés"
                checked: root.kind === "downloads"
                onClicked: if (!checked) pulse.nav.go("downloads")
            }
            Chip {
                objectName: "library.chip.library"
                visible: root.deviceView
                text: "Fichiers"
                checked: root.kind === "library"
                onClicked: if (!checked) pulse.nav.go("library")
            }
            Chip {
                objectName: "library.chip.history"
                visible: root.historyView
                text: "Écoutés"
                checked: root.kind === "history"
                onClicked: if (!checked) pulse.nav.go("history")
            }
            Chip {
                objectName: "library.chip.recognized"
                visible: root.historyView
                text: "Reconnus"
                checked: root.kind === "recognized"
                onClicked: if (!checked) pulse.nav.go("recognized")
            }
        }

        Text {
            textFormat: Text.PlainText
            objectName: "library.subtitle"
            width: parent.width
            text: root.lib.subtitle
            visible: text.length > 0
            color: Theme.textSecondary
            wrapMode: Text.WordWrap
            maximumLineCount: 3
            elide: Text.ElideRight
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontSmall + 1
        }

        Item { width: 1; height: 6 }

        Loader {
            width: parent.width
            active: !root.lib.hero
            sourceComponent: actions
        }
    }

    Item { width: 1; height: 22 }

    Item {
        id: columns
        width: parent.width
        height: 26
        visible: pulse.library.model.count > 0
        Text {
            textFormat: Text.PlainText
            x: (root.reorderable ? 32 : 0) + 56
            anchors.verticalCenter: parent.verticalCenter
            text: "TITRE"
            color: Theme.textTertiary
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontTiny
            font.weight: Font.DemiBold
            font.letterSpacing: 1
        }
        Text {
            textFormat: Text.PlainText
            anchors.right: parent.right
            anchors.rightMargin: 40
            anchors.verticalCenter: parent.verticalCenter
            width: 44
            horizontalAlignment: Text.AlignRight
            text: "DURÉE"
            color: Theme.textTertiary
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontTiny
            font.weight: Font.DemiBold
            font.letterSpacing: 1
        }
        Rectangle {
            anchors.bottom: parent.bottom
            width: parent.width
            height: 1
            color: Theme.separator
        }
    }
    Item { width: 1; height: 6 }

    Component {
        id: actions
        Item {
            id: actionRow
            readonly property bool stacked: root.filterable && width < buttons.width + 24 + 200
            implicitHeight: stacked ? 36 + 10 + 34 : 36
            Row {
                id: buttons
                spacing: 10
                y: 0
                height: 36

                PulseButton {
                    objectName: "library.play"
                    text: "Lire"
                    icon: "play"
                    primary: true
                    enabled: root.lib.canPlay
                    onClicked: root.lib.playAll(false)
                }
                PulseButton {
                    objectName: "library.shuffle"
                    text: "Aléatoire"
                    icon: "shuffle"
                    enabled: root.lib.canPlay
                    onClicked: root.lib.playAll(true)
                }
                PulseButton {
                    objectName: "library.import"
                    visible: root.lib.showImport
                    text: "Importer"
                    icon: "add"
                    onClicked: importMenu.popup(0, height + 4)
                    PulseMenu {
                        id: importMenu
                        objectName: "library.importMenu"
                        PulseMenuItem {
                            objectName: "library.import.folder"
                            text: "Ajouter un dossier…"
                            onTriggered: root.lib.importFolder()
                        }
                        PulseMenuItem {
                            objectName: "library.import.files"
                            text: "Ajouter des fichiers…"
                            onTriggered: root.lib.importFiles()
                        }
                    }
                }
                IconButton {
                    objectName: "library.like"
                    visible: root.lib.showAlbumLike
                    anchors.verticalCenter: parent.verticalCenter
                    icon: root.lib.albumLiked ? "heart" : "heartOutline"
                    iconColor: root.lib.albumLiked ? Theme.heart : Theme.text
                    backgroundColor: "#1FFFFFFF"
                    tooltip: root.lib.albumLiked ? "♥ Album liké" : "♡ Liker l'album"
                    onClicked: root.lib.toggleAlbumLike()
                }
                IconButton {
                    objectName: "library.download"
                    visible: root.lib.hero && pulse.library.model.count > 0
                    anchors.verticalCenter: parent.verticalCenter
                    icon: "download"
                    backgroundColor: "#1FFFFFFF"
                    tooltip: root.albumView ? "⤓ Télécharger l'album" : "⤓ Télécharger toute la liste"
                    onClicked: root.lib.downloadList()
                }
                IconButton {
                    objectName: "library.more"
                    visible: root.albumView || root.kind === "playlist"
                    anchors.verticalCenter: parent.verticalCenter
                    icon: "more"
                    backgroundColor: "#1FFFFFFF"
                    onClicked: moreMenu.popup(0, height + 4)
                    PulseMenu {
                        id: moreMenu
                        objectName: "library.moreMenu"
                        PulseMenuItem {
                            objectName: "library.more.searchArtist"
                            visible: root.albumView && root.lib.artist.length > 0
                            text: "Chercher « " + root.lib.artist + " » (local + YouTube)"
                            iconName: "search"
                            onTriggered: root.lib.searchArtist()
                        }
                        PulseMenuItem {
                            objectName: "library.more.unlike"
                            visible: root.kind === "fav_album"
                            text: "Retirer l'album des favoris"
                            onTriggered: root.lib.toggleAlbumLike()
                        }
                        PulseMenuItem {
                            objectName: "library.more.share"
                            visible: root.kind === "playlist"
                            text: "Partager la playlist…"
                            onTriggered: { const host = root.dialogs(); if (host) host.openShare(pulse.nav.arg) }
                        }
                        PulseMenuItem {
                            objectName: "library.more.rename"
                            visible: root.kind === "playlist"
                            text: "Renommer la playlist…"
                            onTriggered: {
                                const host = root.dialogs(), pid = pulse.nav.arg
                                if (host)
                                    host.askText("Renommer", "Nouveau nom :", pulse.playlists.nameOf(pid), name => pulse.renamePlaylist(pid, name))
                            }
                        }
                        PulseMenuItem {
                            objectName: "library.more.delete"
                            visible: root.kind === "playlist"
                            text: "Supprimer la playlist…"
                            danger: true
                            onTriggered: { const host = root.dialogs(); if (host) host.deletePlaylist(pulse.nav.arg) }
                        }
                    }
                }
            }

            PulseTextField {
                id: filter
                objectName: "library.filter"
                visible: root.filterable
                x: actionRow.stacked ? 0 : parent.width - width
                y: actionRow.stacked ? 46 : 1
                width: actionRow.stacked ? Math.min(240, parent.width) : Math.min(240, parent.width - buttons.width - 24)
                iconName: "search"
                placeholderText: "Filtrer cette liste…"
                text: pulse.library.model.filterText
                onTextChanged: if (text !== pulse.library.model.filterText) pulse.library.setFilter(text)
                Connections {
                    target: pulse.library.model
                    function onFilterChanged() {
                        if (filter.text !== pulse.library.model.filterText)
                            filter.text = pulse.library.model.filterText
                    }
                }
            }
        }
    }
}
