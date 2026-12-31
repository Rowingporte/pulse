import QtQuick
import "../.."

Item {
    id: root
    property string text
    property string detail
    default property alias trailing: slot.data
    property real trailingWidth: slot.childrenRect.width

    width: parent ? parent.width : 400
    implicitHeight: Math.max(54, labels.implicitHeight + 24, slot.childrenRect.height + 20)

    Column {
        id: labels
        anchors.left: parent.left
        anchors.leftMargin: 18
        anchors.right: slot.left
        anchors.rightMargin: 16
        anchors.verticalCenter: parent.verticalCenter
        spacing: 3
        Text {
            textFormat: Text.PlainText
            width: parent.width
            text: root.text
            color: Theme.text
            wrapMode: Text.WordWrap
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontBody - 1
        }
        Text {
            textFormat: Text.PlainText
            width: parent.width
            text: root.detail
            visible: text.length > 0
            color: Theme.textSecondary
            wrapMode: Text.WordWrap
            font.family: Theme.fontFamily
            font.pixelSize: Theme.fontSmall - 1
        }
    }

    Item {
        id: slot
        anchors.right: parent.right
        anchors.rightMargin: 18
        anchors.verticalCenter: parent.verticalCenter
        width: childrenRect.width
        height: childrenRect.height
    }
}
