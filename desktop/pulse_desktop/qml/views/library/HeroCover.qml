import QtQuick
import "../.."
import "../../components"

Item {
    id: root
    property var arts: []
    property string kind
    property real size: 232
    readonly property real radius: 12

    implicitWidth: size
    implicitHeight: size

    Rectangle {
        anchors.fill: parent
        visible: root.kind === "favorites"
        radius: root.radius
        gradient: Gradient {
            GradientStop { position: 0.0; color: "#FF5E7E" }
            GradientStop { position: 1.0; color: "#B4246B" }
        }
        Icon {
            anchors.centerIn: parent
            name: "heart"
            size: root.size * 0.42
            color: "#FFFFFF"
        }
    }

    CoverImage {
        visible: root.kind !== "favorites" && root.arts.length < 4
        source: root.arts.length > 0 ? root.arts[0] : ""
        size: root.size
    }

    Grid {
        visible: root.kind !== "favorites" && root.arts.length >= 4
        columns: 2
        spacing: 3
        Repeater {
            model: root.arts.length >= 4 ? root.arts.slice(0, 4) : []
            delegate: CoverImage {
                required property string modelData
                source: modelData
                size: (root.size - 3) / 2
            }
        }
    }
}
