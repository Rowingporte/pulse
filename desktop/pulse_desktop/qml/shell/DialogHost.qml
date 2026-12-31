import QtQuick
import QtQuick.Controls
import ".."
import "../components"

Item {
    id: root
    objectName: "dialoghost"
    anchors.fill: parent
    property var created: ({})
    readonly property bool anyOpen: confirmDialog.visible || inputDialog.visible || lazyOpenCount > 0
    property int lazyOpenCount: 0

    function lazy(name) {
        if (created[name])
            return created[name]
        const component = Qt.createComponent("../dialogs/" + name + ".qml")
        if (component.status !== Component.Ready) {
            console.error("dialogue " + name + " : " + component.errorString())
            return null
        }
        const dialog = component.createObject(root)
        dialog.aboutToShow.connect(() => root.lazyOpenCount++)
        dialog.closed.connect(() => root.lazyOpenCount = Math.max(0, root.lazyOpenCount - 1))
        if (name === "PairDialog")
            dialog.closed.connect(() => { pulse.pairing.close(); pulse.refreshPhone() })
        const copy = Object.assign({}, created)
        copy[name] = dialog
        created = copy
        return dialog
    }

    function dialog(name) {
        return created[name] || null
    }

    function confirm(title, text, onYes) {
        confirmDialog.ask(title, text, onYes)
    }

    function askText(title, label, initial, onOk) {
        inputDialog.ask(title, label, initial, onOk)
    }

    function deletePlaylist(pid) {
        if (!pulse.canDeletePlaylist(pid))
            return
        confirm("Supprimer", "Supprimer cette playlist ? (les titres restent dans la bibliothèque)", () => pulse.deletePlaylist(pid))
    }

    function openShare(pid) {
        pulse.share.prepare(pid)
        lazy("ShareDialog").open()
    }

    function openShareTracks(title, ids) {
        pulse.share.prepareTracks(title, ids)
        lazy("ShareDialog").open()
    }

    function openPairing() {
        pulse.pairing.open()
        lazy("PairDialog").open()
    }

    function openRecognized(result) {
        const d = lazy("RecognizedDialog")
        d.result = result
        d.open()
    }

    function openConsent(onYes) {
        const d = lazy("RecognizeConsent")
        d.onYes = onYes
        d.open()
    }

    function openOnboarding() {
        lazy("Onboarding").open()
    }

    function closeAll() {
        confirmDialog.close()
        inputDialog.close()
        for (const name in created)
            created[name].close()
    }

    ConfirmDialog { id: confirmDialog }
    InputDialog { id: inputDialog }
}
