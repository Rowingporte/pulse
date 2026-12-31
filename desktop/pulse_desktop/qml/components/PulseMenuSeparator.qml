import QtQuick
import QtQuick.Controls
import ".."

MenuSeparator {
    height: visible ? implicitHeight : 0
    padding: 0
    topPadding: 4
    bottomPadding: 4
    contentItem: Rectangle {
        implicitWidth: 200
        implicitHeight: 1
        color: Theme.separator
    }
}
