import QtQuick
import ".."
import "../components"

Rectangle {
    id: root
    objectName: "update.banner"
    readonly property var updates: pulse.updates
    readonly property string state_: updates.state
    readonly property bool busy: state_ === "downloading" || state_ === "installing"
    readonly property string message: {
        if (state_ === "downloading")
            return "Téléchargement de la version " + updates.latestVersion + "… " + Math.round(updates.progress * 100) + " %"
        if (state_ === "installing")
            return "Installation de la version " + updates.latestVersion + "…"
        if (state_ === "ready")
            return "Version " + updates.latestVersion + " installée"
        if (state_ === "error")
            return "Mise à jour impossible : " + updates.error
        return "Nouvelle version " + updates.latestVersion + " disponible"
    }

    visible: updates.bannerVisible
    width: Math.min(row.implicitWidth + 36, parent ? parent.width - 40 : 640)
    height: 52
    radius: height / 2
    color: "#F21C1C1E"
    border.width: 1
    border.color: "#24FFFFFF"

    Row {
        id: row
        anchors.left: parent.left
        anchors.leftMargin: 20
        anchors.right: parent.right
        anchors.rightMargin: 8
        anchors.verticalCenter: parent.verticalCenter
        spacing: 12

        ProgressRing {
            objectName: "update.progress"
            visible: root.busy
            size: 20
            progress: root.updates.progress
            anchors.verticalCenter: parent.verticalCenter
        }

        Text {
            objectName: "update.text"
            textFormat: Text.PlainText
            text: root.message
            color: Theme.text
            elide: Text.ElideRight
            width: Math.min(implicitWidth, 440)
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontSmall + 1
            anchors.verticalCenter: parent.verticalCenter
        }

        PulseButton {
            objectName: "update.download"
            visible: root.state_ === "available" || root.state_ === "error"
            primary: true
            text: root.state_ === "error" ? "Réessayer" : "Télécharger"
            anchors.verticalCenter: parent.verticalCenter
            onClicked: root.updates.download()
        }

        PulseButton {
            objectName: "update.restart"
            visible: root.state_ === "ready"
            primary: true
            text: "Redémarrer Pulse"
            anchors.verticalCenter: parent.verticalCenter
            onClicked: root.updates.restart()
        }

        IconButton {
            objectName: "update.dismiss"
            visible: !root.busy
            icon: "close"
            iconSize: 18
            tooltip: "Masquer"
            anchors.verticalCenter: parent.verticalCenter
            onClicked: root.updates.dismiss()
        }
    }
}
