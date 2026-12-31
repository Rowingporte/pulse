import QtQuick
import QtQuick.Shapes
import "icons.js" as Icons

Item {
    id: root
    property string name
    property real size: 20
    property color color: "#FFFFFF"

    implicitWidth: size
    implicitHeight: size

    Shape {
        width: 24
        height: 24
        anchors.centerIn: parent
        scale: root.size / 24
        preferredRendererType: Shape.CurveRenderer
        ShapePath {
            fillColor: root.color
            strokeColor: "transparent"
            strokeWidth: 0
            PathSvg { path: Icons.path(root.name) }
        }
    }
}
