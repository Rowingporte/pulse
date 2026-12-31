import QtQuick
import "../.."

Item {
    width: parent ? parent.width : 400
    height: 1
    Rectangle {
        anchors.left: parent.left
        anchors.leftMargin: 18
        anchors.right: parent.right
        height: 1
        color: Theme.separator
    }
}
