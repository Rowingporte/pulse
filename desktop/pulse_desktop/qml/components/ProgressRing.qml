import QtQuick
import QtQuick.Shapes
import ".."

Item {
    id: root
    property real progress: 0
    property real size: 18
    implicitWidth: size
    implicitHeight: size

    Shape {
        anchors.fill: parent
        preferredRendererType: Shape.CurveRenderer
        ShapePath {
            strokeColor: "#33FFFFFF"
            strokeWidth: 2
            fillColor: "transparent"
            PathAngleArc { centerX: root.size / 2; centerY: root.size / 2; radiusX: root.size / 2 - 2; radiusY: root.size / 2 - 2; startAngle: 0; sweepAngle: 360 }
        }
        ShapePath {
            strokeColor: Theme.accent
            strokeWidth: 2
            fillColor: "transparent"
            capStyle: ShapePath.RoundCap
            PathAngleArc {
                centerX: root.size / 2; centerY: root.size / 2; radiusX: root.size / 2 - 2; radiusY: root.size / 2 - 2
                startAngle: -90; sweepAngle: Math.max(8, 360 * Math.min(1, root.progress))
            }
        }
    }
}
