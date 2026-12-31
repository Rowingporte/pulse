import QtQuick
import QtQuick.Controls
import ".."
import "../menus"

ListView {
    id: root
    property string viewKind: model && model.viewKind !== undefined ? model.viewKind : ""
    property bool quickActions: false
    property bool reorderable: false
    property int dragFrom: -1
    property int dropTarget: -1
    signal menuRequested(int row, real x, real y, bool multi)
    signal moveRequested(int from, int to)
    property int keptRow: -1
    property real keptOffset: 0

    clip: true
    reuseItems: true
    cacheBuffer: Math.max(0, height * 2)
    boundsBehavior: Flickable.StopAtBounds
    activeFocusOnTab: true
    keyNavigationEnabled: true
    currentIndex: -1
    highlightFollowsCurrentItem: false
    ScrollBar.vertical: ScrollBar { policy: ScrollBar.AsNeeded }

    function openMenu(row, x, y) {
        if (!model)
            return
        if (model.selectedCount > 1 && model.isSelected(row)) {
            root.menuRequested(row, x, y, true)
            return
        }
        if (!model.isSelected(row))
            model.select(row, 0)
        trackMenu.openFor(model, row, x, y)
    }

    function warmVisible() {
        if (!model || count === 0)
            return
        const first = Math.max(0, indexAt(10, contentY + 10))
        for (let r = first; r < Math.min(count, first + 12); r++)
            pulse.actions.warm(model, r, 3)
    }

    function rowAt(y) {
        const r = indexAt(10, contentY + y)
        return r < 0 ? count - 1 : r
    }

    function insertionPoint(y) {
        const r = indexAt(10, contentY + y)
        if (r < 0)
            return y < 0 ? 0 : count
        const item = itemAtIndex(r)
        return item && contentY + y - item.y > item.height / 2 ? r + 1 : r
    }

    function finalRow(fromRow, insertAt) {
        if (fromRow < 0 || insertAt < 0 || insertAt === fromRow || insertAt === fromRow + 1)
            return -1
        return insertAt > fromRow ? insertAt - 1 : insertAt
    }

    function dropMarkerAt(insertAt) {
        return dragFrom >= 0 && dropTarget === insertAt && finalRow(dragFrom, insertAt) >= 0
    }

    function rememberPosition() {
        keptRow = count > 0 ? indexAt(10, contentY + 1) : -1
        const first = keptRow >= 0 ? itemAtIndex(keptRow) : null
        keptOffset = first ? contentY - first.y : 0
    }

    function restorePosition() {
        if (keptRow < 0 || count === 0)
            return
        positionViewAtIndex(Math.min(keptRow, count - 1), ListView.Beginning)
        contentY = Math.max(originY, Math.min(contentY + keptOffset, originY + contentHeight - height))
        keptRow = -1
    }

    Connections {
        target: root.model ? root.model : null
        ignoreUnknownSignals: true
        function onModelAboutToBeReset() {
            if (root.model.keepsPosition && root.model.keepsPosition())
                root.rememberPosition()
            else
                root.keptRow = -1
        }
        function onModelReset() {
            if (root.keptRow >= 0)
                Qt.callLater(root.restorePosition)
        }
    }

    onMoveRequested: (from, to) => { if (viewKind === "playlist") pulse.library.move(from, to) }
    onContentYChanged: warmTimer.restart()
    onCountChanged: warmTimer.restart()
    onCurrentIndexChanged: if (currentIndex >= 0 && model) pulse.actions.warm(model, currentIndex, 1)

    Keys.onPressed: (event) => {
        if (event.key === Qt.Key_A && (event.modifiers & Qt.ControlModifier)) {
            model.selectAll()
            event.accepted = true
        } else if ((event.key === Qt.Key_Return || event.key === Qt.Key_Enter) && currentIndex >= 0) {
            pulse.actions.activate(model, currentIndex)
            event.accepted = true
        } else if (event.key === Qt.Key_Menu && currentIndex >= 0) {
            root.openMenu(currentIndex, width / 2, currentItem ? currentItem.y - contentY + 40 : 40)
            event.accepted = true
        }
    }

    Timer {
        id: warmTimer
        interval: 80
        onTriggered: root.warmVisible()
    }

    Timer {
        id: hoverTimer
        property int row: -1
        interval: 250
        onTriggered: if (row >= 0 && root.model) pulse.actions.warm(root.model, row, 2)
    }

    TrackMenu { id: trackMenu }

    delegate: TrackRow {
        id: row
        width: ListView.view.width
        quickActions: root.quickActions
        reorderable: root.reorderable && root.model && root.model.filterText.length === 0
        dropBefore: root.dropMarkerAt(index)
        dropAfter: index === root.count - 1 && root.dropMarkerAt(root.count)
        onHoveredChanged: if (hovered) { hoverTimer.row = index; hoverTimer.restart() }
        onPressed: (modifiers) => {
            root.forceActiveFocus()
            root.currentIndex = index
            root.model.select(index, modifiers)
        }
        onActivated: pulse.actions.activate(root.model, index)
        onContextMenu: (x, y) => { const p = mapToItem(root, x, y); root.openMenu(index, p.x, p.y) }
        onMoreClicked: (x, y) => { const p = mapToItem(root, x, y); root.openMenu(index, p.x, p.y) }
        onArtistClicked: pulse.actions.artistClicked(root.model, index)
        onFavClicked: pulse.actions.toggleFav(root.model, index)
        onNextClicked: pulse.actions.playNext(root.model, index)
        onDragHandleMoved: (y) => {
            root.dragFrom = index
            root.dropTarget = root.insertionPoint(mapToItem(root, 0, y).y)
        }
        onDragHandleReleased: {
            const from = root.dragFrom, to = root.finalRow(root.dragFrom, root.dropTarget)
            root.dragFrom = -1
            root.dropTarget = -1
            if (to >= 0)
                root.moveRequested(from, to)
        }
    }
}
