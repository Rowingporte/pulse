import QtQuick
import QtQuick.Window
import ".."

Item {
    id: root
    property string source
    property real size: 44
    property bool roundCorners: true
    readonly property int pixelSize: Math.max(16, Math.round(size * Screen.devicePixelRatio))
    readonly property bool ready: image.status === Image.Ready
    readonly property real cornerRadius: Math.max(3, Math.min(22, Math.round(size * 0.06)))

    implicitWidth: size
    implicitHeight: size

    Rectangle {
        anchors.fill: parent
        radius: root.roundCorners ? root.cornerRadius : 0
        color: "#2C2C2E"
        visible: !root.ready
        Icon {
            anchors.centerIn: parent
            name: "note"
            size: Math.max(12, root.size * 0.38)
            color: "#55FFFFFF"
        }
    }

    Image {
        id: image
        anchors.fill: parent
        asynchronous: true
        cache: true
        smooth: true
        fillMode: Image.PreserveAspectCrop
        sourceSize: Qt.size(root.pixelSize, root.pixelSize)
        source: root.source.length > 0
                ? "image://cover/" + root.pixelSize + (root.roundCorners ? "" : "sq") + "/" + encodeURIComponent(root.source) : ""
        opacity: root.ready ? 1 : 0
        Behavior on opacity { NumberAnimation { duration: 160 } }
    }
}
